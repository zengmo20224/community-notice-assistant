package cn.raglex.community.ai;

import cn.raglex.community.clarify.Clarifications;
import cn.raglex.community.notice.NoticeRules;
import cn.raglex.community.shared.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class NoticeQuestionTest {
    private final ObjectMapper json=new ObjectMapper();
    private final PublicSources sources=mock(PublicSources.class);
    private final DeepSeek model=mock(DeepSeek.class);
    private final Clarifications clarifications=mock(Clarifications.class);
    private final QuestionHistory history=mock(QuestionHistory.class);
    private final SpeechEvidence speech=new SpeechEvidence(new Tokens(json),sources,null,clarifications);
    private final NoticeQuestions questions=new NoticeQuestions(sources,model,new Limits(),speech,clarifications,json,history,new StatusQuestions(mock(cn.raglex.community.lifecycle.ServiceLifecycle.class)),8,"",new Tokens(json));
    private final Map<String,Object> document=Map.of("id",4L,"version",2,"title","露营规定","rules",List.of(),
        "body","活动区域不可以过夜。详情请拨打咨询电话020-12345678。",
        "paragraphs",List.of(Map.of("number",1,"text","活动区域不可以过夜。详情请拨打咨询电话020-12345678。")),
        "sources_signature","current");

    @BeforeEach void notice() {
        when(sources.notice(4)).thenReturn(document);
        when(sources.documents(4)).thenReturn(List.of(document));
        when(sources.signature(4)).thenReturn("current");
        when(clarifications.match(anyLong(),anyMap(),anyString())).thenReturn(null);
    }

    @Test void materialsAnswerAndSpeechAreShortWhileOriginalAndRestrictionsRemain() throws Exception {
        var doc=new LinkedHashMap<>(document);
        String required="请携带本人身份证原件和社区发放的体检登记表，身份证复印件不能代替原件。";
        String paragraph=required+"体检登记表遗失的居民可在现场登记台免费补领。"
            +"工作人员核对证件后当面交还，请居民收好随身物品。";
        doc.put("body",paragraph);
        doc.put("paragraphs",List.of(Map.of("number",5,"text",paragraph)));
        when(sources.notice(4)).thenReturn(doc);
        when(sources.documents(4)).thenReturn(List.of(doc));
        var result=json.readTree("""
            {"answerable":true,"citations":[{"notice_id":4,"version":2,"paragraph":5,"text":"请携带本人身份证原件"}]}
            """);
        when(model.callQuestion(anyString(),anyMap())).thenReturn(new DeepSeek.Result("received",result));
        var response=ask("需要携带的材料是什么？");
        String concise="请带本人身份证原件和社区发放的体检登记表，身份证复印件不能当原件用。";
        assertEquals(concise,response.get("answer"));
        assertEquals(paragraph,Evidence.maps(response.get("citations")).getFirst().get("text"));
        assertEquals(concise,speech.validate(4,(String)response.get("speech_token")));
        when(history.cached(eq(4L),eq(2),eq("current"),anyString(),anyString(),anyString())).thenReturn(
            Map.of("status","answered","answer",paragraph,"citations",response.get("citations")));
        var cached=ask("需要携带的材料是什么？");
        assertEquals(concise,cached.get("answer"));
        verify(model,times(1)).callQuestion(anyString(),anyMap());
    }

    @Test void materialsKeepsSeparateMandatoryRestrictionsAndAmbiguousExceptions() {
        String paragraph="请携带本人身份证原件和申请表。复印件不能代替原件。未满十八周岁须由家属陪同。"
            +"没有申请表的居民请先联系工作人员，不得直接入场。";
        var doc=new LinkedHashMap<>(document);
        doc.put("paragraphs",List.of(Map.of("number",1,"text",paragraph)));
        var exact=GroundedAnswers.explicit(List.of(doc),List.of(QuestionLanguage.Intent.MATERIALS),"","2026-12-01","带什么？");
        assertTrue(exact.answer().contains("复印件不能代替原件"));
        assertTrue(exact.answer().contains("未满十八周岁须由家属陪同"));
        assertTrue(exact.answer().contains("不能直接入场") || exact.answer().contains("不得直接入场"));
        assertEquals(paragraph,exact.citations().getFirst().get("text"));
    }
    @Test void replacementKeepsLinkedMandatoryConditions() {
        String main="体检登记表遗失的居民可在现场登记台免费补领。";
        String linked="补领时须出示本人身份证原件。";
        String next="但仅限上午办理。";
        String quantity="每人限领一张。";
        String schedule="每周二开放。";
        String presence="本人到场办理。";
        String courtesy="工作人员核对证件后当面交还，请居民收好随身物品。";
        String separate="申请表遗失可到二楼办公室补领。";
        var doc=new LinkedHashMap<>(document);
        doc.put("paragraphs",List.of(Map.of("number",5,"text",main+linked+next+quantity+schedule+courtesy+presence+separate)));
        var exact=GroundedAnswers.explicit(List.of(doc),List.of(QuestionLanguage.Intent.REISSUE),"","2026-12-01","体检登记表丢了怎么办？");
        assertTrue(exact.answer().contains("本人身份证原件"));
        assertTrue(exact.answer().contains("只能") || exact.answer().contains("仅限上午办理"));
        assertFalse(exact.answer().contains("二楼办公室"));
        assertTrue(exact.answer().contains(quantity));
        assertTrue(exact.answer().contains(schedule));
        assertTrue(exact.answer().contains(presence));
        assertFalse(exact.answer().contains(courtesy));
        assertEquals(List.of(main,linked,next,quantity,schedule,presence),Evidence.maps(exact.citations()).stream().map(c -> c.get("text")).toList());
    }
    @Test void deepSeekCitationCannotTurnNegativeIntoPermission() throws Exception {
        var output=json.readTree("""
           {"answerable":true,"answer":"可以过夜","citations":[{"notice_id":4,"version":2,"paragraph":1,"text":"可以过夜"}]}
           """);
        when(model.callQuestion(anyString(),anyMap())).thenReturn(new DeepSeek.Result("received",output));
        var response=ask("能留宿吗？");
        assertEquals("活动区域不可以过夜。详情请拨打咨询电话020-12345678。",response.get("answer"));
        verify(model).callQuestion(anyString(),argThat(payload -> Evidence.maps(((Map<?,?>)payload).get("documents")).stream()
            .allMatch(doc -> Evidence.number(doc,"id")==4L)));
    }

    @Test void wrongNoticeIsRejectedEvenWhenQuoteExistsInCurrentText() throws Exception {
        var output=json.readTree("""
           {"answerable":true,"citations":[{"notice_id":5,"version":2,"paragraph":1,"text":"可以过夜"}]}
           """);
        when(model.callQuestion(anyString(),anyMap())).thenReturn(new DeepSeek.Result("received",output));
        assertEquals("invalid_evidence",ask("能留宿吗？").get("status"));
    }

    @Test void unansweredUsesPublicConsultationNumberAndRedactionPrecedesProvider() throws Exception {
        var output=json.readTree("{\"answerable\":false}");
        when(model.callQuestion(anyString(),anyMap())).thenReturn(new DeepSeek.Result("received",output));
        assertEquals("020-12345678",ask("这里有公交车吗？").get("contact_phone"));
        assertEquals("redaction_required",ask("我的手机号是13812345678，可以进去吗？").get("status"));
        verify(model,times(1)).callQuestion(anyString(),anyMap());
    }

    @Test void cachedAnswerGetsFreshSpeechAndNeverUsesProvider() {
        var cached=Map.<String,Object>of("status","answered","answer","活动区域不可以过夜。",
            "citations",List.of(Map.of("notice_id",4,"version",2,"paragraph",1,"text","活动区域不可以过夜。")));
        when(history.cached(eq(4L),eq(2),eq("current"),anyString(),anyString(),anyString())).thenReturn(cached);
        var response=ask("能留宿吗？");
        assertEquals(cached.get("answer"),speech.validate(4,(String)response.get("speech_token")));
        verify(model,never()).callQuestion(anyString(),anyMap());
        verify(history).record(eq(11L),eq(4L),eq(2),eq("current"),anyString(),anyString(),anyString(),anyMap());
    }

    @Test void familyAccompanimentAndReplacementLocationDoNotAuthorizeAProxy() {
        var doc=new LinkedHashMap<>(document);
        String accompaniment="行动不便的老人可由家属陪同体检。";
        String replacement="体检登记表遗失可到现场登记台补领。";
        doc.put("body",accompaniment+replacement);
        doc.put("paragraphs",List.of(Map.of("number",1,"text",accompaniment),Map.of("number",2,"text",replacement)));
        when(sources.notice(4)).thenReturn(doc);
        String entrance="3号楼请从社区服务中心北门进入，在大厅登记。";
        var correction=Map.<String,Object>of("id",5,"version",1,"parent_notice_id",4,"title","入口调整",
            "paragraphs",List.of(Map.of("number",1,"text",entrance)),
            "rules",List.of(Map.of("field","place","value",entrance,"paragraph",1,
                "building","3号楼","effective_from","2026-01-01")));
        when(sources.documents(4)).thenReturn(List.of(doc,correction));
        when(history.cached(eq(4L),eq(2),eq("current"),anyString(),anyString(),anyString())).thenReturn(
            Map.of("status","answered","answer",accompaniment,"citations",
                List.of(Map.of("notice_id",4,"version",2,"paragraph",1,"text",accompaniment))));
        for (String question : List.of("家属能代领体检登记表吗？","体检登记表丢了，可以让女儿替我补领吗？")) {
            var response=ask(question);
            assertEquals("unanswered",response.get("status"),question);
            assertEquals(List.of(),response.get("citations"));
        }
        verify(model,never()).callQuestion(anyString(),anyMap());
    }
    @Test void detailRefusesClarificationCitingAnotherNotice() {
        when(clarifications.match(anyLong(),anyMap(),anyString())).thenReturn(Map.of(
            "status","answered","clarification_id",8,"answer","请去其他社区。",
            "citations",List.of(Map.of("notice_id",5,"version",2,"paragraph",1,"text","其他社区"))));
        var response=ask("能留宿吗？");
        assertEquals("needs_clarification",response.get("status"));
        assertFalse(response.containsKey("answer"));
        assertFalse(response.containsKey("speech_token"));
    }

    @Test void withdrawnProxyFormAnswerCannotBeReusedForTheSameDetailQuestion() {
        String question = "家属能代领体检登记表吗？";
        String officialAnswer = "家属可以代领体检登记表。";
        String background = "行动不便的老人可由家属陪同体检。";
        var doc = new LinkedHashMap<>(document);
        doc.put("body", background);
        doc.put("paragraphs", List.of(Map.of("number", 1, "text", background)));
        when(sources.notice(4)).thenReturn(doc);
        when(sources.documents(4)).thenReturn(List.of(doc));
        var citation = Map.of("notice_id", 4, "version", 2, "paragraph", 1, "text", background);
        var reply = Map.<String,Object>of("status", "answered", "basis", "staff_clarification",
            "clarification_id", 8, "answer", officialAnswer, "citations", List.of(citation));
        when(clarifications.match(eq(4L), anyMap(), eq(question))).thenReturn(reply).thenReturn(null);
        when(clarifications.published(4L, 8L)).thenReturn(Map.of("answer", officialAnswer))
            .thenThrow(new ApiError(404, "澄清不存在或已失效"));
        var old = ask(question);
        String oldSpeech = (String) old.get("speech_token");
        assertEquals(officialAnswer, speech.validate(4, oldSpeech));

        var current = questions.answer(4, json.valueToTree(Map.of("version", 2, "question", question)), 12L);
        assertEquals("unanswered", current.get("status"));
        assertFalse(current.containsKey("clarification_id"));
        assertFalse(current.containsKey("answer"));
        assertEquals(List.of(), current.get("citations"));
        assertTrue(speech.validate(4, (String) current.get("speech_token")).contains("没有写明"));
        assertEquals(409, assertThrows(ApiError.class, () -> speech.validate(4, oldSpeech)).status());
        verifyNoInteractions(model);
        verify(history, never()).cached(anyLong(), anyInt(), anyString(), anyString(), anyString(), anyString());
    }

    @Test void replacementLocationUsesReplacementParagraphInsteadOfEventVenue() throws Exception {
        var doc=new LinkedHashMap<>(document);
        String venue="体检地点在社区服务中心大厅。";
        String replacement="体检登记表遗失的居民可在现场登记台免费补领。";
        String paragraph="请携带本人身份证原件。"+replacement
            +"申请表丢失可到二楼办公室补领，补领须出示身份证。工作人员核对证件后当面交还。";
        doc.put("paragraphs",List.of(Map.of("number",4,"text",venue),Map.of("number",5,"text",paragraph)));
        doc.put("body",venue+"\n"+paragraph);
        when(sources.notice(4)).thenReturn(doc);
        when(sources.documents(4)).thenReturn(List.of(doc));
        var output=json.readTree("""
            {"answerable":true,"citations":[{"notice_id":4,"version":2,"paragraph":5,"text":"现场登记台免费补领"}]}
            """);
        when(model.callQuestion(anyString(),anyMap())).thenReturn(new DeepSeek.Result("received",output));
        var answer=ask("体检登记表丢了可以在哪里补领？");
        assertEquals("answered",answer.get("status"));
        assertEquals("体检登记表丢了，可以在现场登记台免费补领。",answer.get("answer"));
        assertEquals(5L,Evidence.maps(answer.get("citations")).get(0).get("paragraph"));
        assertEquals(replacement,Evidence.maps(answer.get("citations")).get(0).get("text"));
        assertEquals(answer.get("answer"),speech.validate(4,(String)answer.get("speech_token")));

        for(String question:List.of("我报名成功了吗？","报名成功了吗？","我家老人报上名了吗？",
            "能帮我查一下预约有没有成功吗？","我符合参加资格吗？")) {
            var individual=ask(question);
            assertEquals("unanswered",individual.get("status"),question);
            assertEquals(List.of(),individual.get("citations"));
            assertFalse(individual.containsKey("answer"));
            assertTrue(individual.get("message").toString().contains("无法核实"));
            assertEquals(individual.get("message"),speech.validate(4,(String)individual.get("speech_token")));
        }
        verify(model,times(1)).callQuestion(anyString(),anyMap());
        verify(clarifications,times(1)).match(anyLong(),anyMap(),anyString());
        assertEquals("这份通知无法核实您的个人报名结果。您可以找常用联系人帮忙，也可以请社区工作人员核实。",
            ask("我报名成功了吗？").get("message"));

        var unrelated=json.readTree("""
            {"answerable":true,"citations":[{"notice_id":4,"version":2,"paragraph":5,"text":"工作人员核对证件后当面交还"}]}
            """);
        when(model.callQuestion(anyString(),anyMap())).thenReturn(new DeepSeek.Result("received",unrelated));
        assertEquals("invalid_evidence",ask("体检登记表丢了怎么办？").get("status"));
        assertEquals("unanswered",ask("身份证丢了怎么办？").get("status"));
        assertEquals("needs_clarification",ask("丢了可以在哪里补领？").get("status"));
    }

    @Test void publicRegistrationQuestionsStillUseModel() throws Exception {
        when(model.callQuestion(anyString(),anyMap())).thenReturn(new DeepSeek.Result("received",json.readTree("{\"answerable\":false}")));
        ask("怎么报名？");
        ask("居民怎样确认报名成功？");
        verify(model,times(2)).callQuestion(anyString(),anyMap());
    }

    @Test void onlyRelevantCorrectionsBlockReplacementQuoteFromHealthNotice() throws Exception {
        var fixture=json.readTree(getClass().getResourceAsStream("/demo/health.json"));
        String body=fixture.path("body").asText();
        var health=new LinkedHashMap<>(document);
        health.put("body",body);
        health.put("paragraphs",NoticeRules.paragraphs(body));
        when(sources.notice(4)).thenReturn(health);
        String replacement="体检登记表遗失的居民可在现场登记台免费补领。";
        var result=json.readTree("""
            {"answerable":true,"citations":[{"notice_id":4,"version":2,"paragraph":5,"text":"现场登记台免费补领"}]}
            """);
        when(model.callQuestion(anyString(),anyMap())).thenReturn(new DeepSeek.Result("received",result));
        when(sources.documents(4)).thenReturn(List.of(health, correction("place","3号楼改从北门进入。","北门")));

        var answer=ask("登记表丢了怎么办？");
        assertEquals("answered",answer.get("status"));
        assertEquals("体检登记表丢了，可以在现场登记台免费补领。",answer.get("answer"));
        assertEquals(5L,Evidence.maps(answer.get("citations")).get(0).get("paragraph"));

        when(sources.documents(4)).thenReturn(List.of(health, correction("materials","3号楼的登记表不再现场补领。","不再现场补领")));
        var revised=ask("登记表丢了怎么办？");
        assertEquals("needs_clarification",revised.get("status"));
        assertTrue(revised.get("message").toString().contains("更正"));
        assertEquals(List.of(),revised.get("citations"));
        verify(model,times(1)).callQuestion(anyString(),anyMap());
    }

    private Map<String,Object> correction(String field,String text,String value) {
        return Map.of("id",5L,"version",1,"title","更正通知","parent_notice_id",4L,
            "paragraphs",NoticeRules.paragraphs(text),"rules",List.of(Map.of(
                "field",field,"building","3号楼","value",value,"paragraph",1,"effective_from","2020-01-01")));
    }

    private Map<String,Object> ask(String question) {
        return questions.answer(4L,json.createObjectNode().put("version",2).put("sources_signature","current")
            .put("question",question),11L);
    }
}
