package cn.raglex.community.ai;

import cn.raglex.community.clarify.Clarifications;
import cn.raglex.community.lifecycle.ServiceLifecycle;
import cn.raglex.community.shared.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ClarificationFollowupTest {
    private static final String QUESTION="家属能不能代领登记表";
    private static final String OFFICIAL="家属带上居民本人的体检通知单和代领家属本人的身份证原件，才能代领登记表。体检当天仍须居民本人到场。";
    private final ObjectMapper json=new ObjectMapper();
    private final Tokens tokens=new Tokens(json);
    private final PublicSources sources=mock(PublicSources.class);
    private final DeepSeek model=mock(DeepSeek.class);
    private final Clarifications clarifications=mock(Clarifications.class);
    private final SpeechEvidence speech=new SpeechEvidence(tokens,sources,null,clarifications);
    private final NoticeQuestions questions=new NoticeQuestions(sources,model,new Limits(),speech,clarifications,json,
        mock(QuestionHistory.class),new StatusQuestions(mock(ServiceLifecycle.class)),8,"",tokens);

    @BeforeEach void seed() {
        var notice=Map.<String,Object>of("id",9,"version",3,"sources_signature","current","title","体检","paragraphs",List.of(),"rules",List.of());
        when(sources.notice(9)).thenReturn(notice);
        when(sources.documents(9)).thenReturn(List.of(notice));
        when(sources.signature(9)).thenReturn("current");
        when(clarifications.match(anyLong(),anyMap(),anyString())).thenReturn(null);
        official(OFFICIAL);
    }

    @Test void answersEachTurnAndVerifiesSpeechAgainstOriginal() {
        var start=ask(QUESTION,"",42L);
        var first=ask("我女儿能帮我领吗？",token(start),42L);
        assertAll(
            () -> assertTrue(text(first).startsWith("可以")),
            () -> assertTrue(text(first).contains("您的体检通知单")),
            () -> assertTrue(text(first).contains("您女儿自己的身份证原件")));
        var second=ask("她要带谁的身份证？",token(first),42L);
        assertTrue(text(second).startsWith("要带您女儿自己的身份证原件"));
        assertTrue(text(second).contains("您的体检通知单"));
        var last=ask("那我体检当天还要去吗？",token(second),42L);
        assertTrue(text(last).contains("您本人"));
        assertTrue(text(last).contains("登记表可以请家属代领"));
        for(var turn:List.of(first,second,last)) {
            assertEquals("answered",turn.get("status"));
            assertEquals(OFFICIAL,((Map<?,?>)turn.get("clarification")).get("answer"));
            assertEquals(text(turn),speech.validate(9,(String)turn.get("speech_token")));
        }
        verifyNoInteractions(model);
    }

    @Test void recognizesRephrasingAndRejectsOtherTopicsOrExtraConditions() {
        String context=token(ask(QUESTION,"",42L));
        var son=ask("我儿子可以替我拿表吗",context,42L);
        assertEquals("answered",son.get("status"));
        assertEquals("needs_clarification",ask("她要带谁的身份证？",token(son),42L).get("status"));
        assertEquals("answered",ask("代领要带哪位的身份证",context,42L).get("status"));
        assertEquals("answered",ask("体检那天我还得亲自到场吗",context,42L).get("status"));
        for(String question:List.of("她能替我体检吗","她要带我的银行卡吗","她已报名了吗","她要带身份证复印件吗",
                "听说隔壁社区也可以吗","她要带谁的身份证？还要缴费吗")) {
            assertEquals("unanswered",ask(question,context,42L).get("status"),question);
        }
    }

    @Test void refusesWrongAccountOrNoticeAndInvalidatesWithdrawnOrReplacedSource() {
        var first=ask("我女儿能帮我领吗？",token(ask(QUESTION,"",42L)),42L);
        String context=token(first);
        assertEquals(409,assertThrows(ApiError.class,() -> ask("她要带谁的身份证？",context,43L)).status());
        var another=Map.<String,Object>of("id",10,"version",3,"sources_signature","current");
        when(sources.notice(10)).thenReturn(another);
        when(sources.documents(10)).thenReturn(List.of(another));
        when(sources.signature(10)).thenReturn("current");
        assertEquals(409,assertThrows(ApiError.class,() -> questions.answer(10,
            json.valueToTree(Map.of("version",3,"question","她要带谁的身份证？","followup_token",context)),42L)).status());
        when(clarifications.published(9,18)).thenThrow(new ApiError(404,"说明已失效"));
        assertEquals(409,assertThrows(ApiError.class,() -> ask("她要带谁的身份证？",context,42L)).status());
        assertEquals(409,assertThrows(ApiError.class,() -> speech.validate(9,(String)first.get("speech_token"))).status());
        official(OFFICIAL.replace("体检通知单","户口簿"));
        assertEquals(409,assertThrows(ApiError.class,() -> ask("她要带谁的身份证？",context,42L)).status());
    }

    @Test void explicitChangeOfHelperReplacesPreviousRelationship() {
        var daughter=ask("我女儿能帮我领吗？",token(ask(QUESTION,"",42L)),42L);
        var spouse=ask("那，我老伴能帮我领吗？",token(daughter),42L);
        assertTrue(text(spouse).contains("您老伴自己的身份证原件"));
        assertTrue(text(ask("他要带谁的身份证？",token(spouse),42L)).contains("您老伴自己的身份证原件"));
        var family=ask("请问，家属能帮我领吗？",token(daughter),42L);
        assertTrue(text(family).contains("代领人自己的身份证原件"));
    }

    @Test void doesNotEnableChainForAnonymousOrUnsupportedPolicies() {
        assertFalse(ask(QUESTION,"",null).containsKey("followup_token"));
        for(String answer:List.of("家属不能代领登记表。体检当天仍须居民本人到场。",
            OFFICIAL+"未成年人除外。")) {
            official(answer);
            assertFalse(ask(QUESTION,"",42L).containsKey("followup_token"));
        }
    }

    @Test void derivesChangedMaterialsFromTheCurrentFormalSource() {
        assertEquals("needs_clarification",ask("她要带谁的身份证？","",42L).get("status"));
        assertEquals("needs_clarification",ask("那要带谁的身份证？","",42L).get("status"));
        official(OFFICIAL.replace("体检通知单","户口簿").replace("带上","须携带").replace("当天仍须","当日必须"));
        var first=ask("我女儿能帮我领吗？",token(ask(QUESTION,"",42L)),42L);
        var turn=ask("她要带谁的身份证？",token(first),42L);
        assertEquals("要带您女儿自己的身份证原件，还要带您的户口簿。",text(turn));
    }

    @Test void dependentQuestionDoesNotUseAnUnrelatedPublishedAlias() {
        String dependentQuestion="她要带谁的身份证？";
        var approved=clarifications.match(9,Map.of(),QUESTION);
        when(clarifications.match(eq(9L),anyMap(),eq(dependentQuestion))).thenReturn(approved);
        assertEquals("needs_clarification",ask(dependentQuestion,"",42L).get("status"));
        var first=ask("我女儿能帮我领吗？",token(ask(QUESTION,"",42L)),42L);
        assertTrue(text(ask(dependentQuestion,token(first),42L)).contains("您女儿自己的身份证原件"));
    }

    @Test void independentLocationQuestionUsesNormalQuestionFlow() {
        when(model.callQuestion(anyString(),anyMap())).thenReturn(new DeepSeek.Result("model_unavailable",null));
        var result=ask("体检在哪里做？",token(ask(QUESTION,"",42L)),42L);
        assertEquals("model_unavailable",result.get("status"));
        assertFalse(result.containsKey("followup_token"));
        verify(model).callQuestion(anyString(),anyMap());
    }

    private void official(String text) {
        var refs=List.of(Map.of("notice_id",9,"version",3,"paragraph",5,"text","正式通知原文"));
        var item=Map.<String,Object>of("id",18,"version",3,"notice_id",9,"citations",refs,"answer",text,
            "title","新说明","standard_question",QUESTION,"href","/notices/9?version=3&clarification=18",
            "building","","target_date","");
        when(clarifications.match(eq(9L),anyMap(),eq(QUESTION))).thenReturn(Map.of("status","answered",
            "basis","staff_clarification","answer",text,"citations",refs,"clarification_id",18,"clarification",item));
        doReturn(item).when(clarifications).published(9,18);
    }

    private Map<String,Object> ask(String question,String token,Long user) {
        return questions.answer(9,json.valueToTree(Map.of("version",3,"question",question,"followup_token",token)),user);
    }

    private static String token(Map<String,Object> result) {
        return assertInstanceOf(String.class,result.get("followup_token"));
    }

    private static String text(Map<String,Object> result) { return Evidence.string(result,"answer"); }
}
