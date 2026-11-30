package cn.raglex.community.ai;

import cn.raglex.community.clarify.Clarifications;
import cn.raglex.community.shared.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class QuestionFlowTest {
    private final ObjectMapper json=new ObjectMapper();
    private final PublicSources sources=mock(PublicSources.class);
    private final DeepSeek deepSeek=mock(DeepSeek.class);
    private final Clarifications clarifications=mock(Clarifications.class);
    private final SeniorBriefs briefs=mock(SeniorBriefs.class);
    private final Tokens tokens=new Tokens(json);
    private final SpeechEvidence speech=new SpeechEvidence(tokens,sources,briefs,clarifications);
    private final HomeQuestions questions=new HomeQuestions(sources,tokens,speech,clarifications,deepSeek,new Limits(),new StatusQuestions(mock(cn.raglex.community.lifecycle.ServiceLifecycle.class)),8);

    @org.junit.jupiter.api.BeforeEach void noClarification() {
        when(clarifications.match(anyLong(),anyMap(),anyString())).thenReturn(null);
    }

    @Test void connectsListOrdinalFollowupOriginalAndSpeech() {
        var health=notice(1,"长者免费体检通知","体检在青禾里社区服务中心一楼大厅进行。",
            "请携带本人身份证原件。");
        var library=notice(2,"图书交换通知","图书交换在社区活动室举行。");
        when(sources.list()).thenReturn(List.of(health,library));
        var list=ask("社区有哪些活动？","");
        assertEquals("answered",list.get("status"));
        var first=ask("第一个要带什么？",(String)list.get("context_token"));
        assertEquals("请携带本人身份证原件。",first.get("answer"));
        assertEquals(2L,Evidence.maps(first.get("citations")).get(0).get("paragraph"));
        var follow=ask("那去哪里？",(String)first.get("context_token"));
        assertEquals("体检在青禾里社区服务中心一楼大厅进行。",follow.get("answer"));
        assertEquals(follow.get("answer"),speech.validate(1,(String)follow.get("speech_token")));
        var changed=ask("图书交换在哪？",(String)follow.get("context_token"));
        assertEquals("图书交换在社区活动室举行。",changed.get("answer"));
        when(sources.signature(1)).thenReturn("replacement");
        assertThrows(ApiError.class,() -> ask("那去哪里？",(String)first.get("context_token")));
    }

    @Test void venueMatchingAvoidsIncidentalDirections() {
        String venue="请于上午到甲医院参加义诊。";
        var health=notice(1,"社区义诊通知",venue,"家属可陪同老人到活动室。",
            "如需更改地址，请提前联系工作人员。","义诊拟在12月8号举行。");
        when(sources.list()).thenReturn(List.of(health));
        var result=ask("义诊在哪里？","");
        assertEquals(venue,result.get("answer"));
        assertEquals(1,Evidence.maps(result.get("citations")).size());
    }

    @Test void buildingAndDateCarryForwardWithoutTreatingOtherBuildingAsEvidence() {
        String place="3号楼办理地点为A厅，4号楼办理地点为B厅。";
        String time="3号楼13:30办理。";
        var card=new LinkedHashMap<>(notice(1,"便民卡通知",place,time));
        card.put("rules",List.of(
            Map.of("building","3号楼","field","place","value","A厅","paragraph",1,"effective_from",""),
            Map.of("building","4号楼","field","place","value","B厅","paragraph",1,"effective_from",""),
            Map.of("building","3号楼","field","time","value","13:30","paragraph",2,"effective_from","2026-12-08")));
        when(sources.list()).thenReturn(List.of(card));
        when(sources.notice(1)).thenReturn(card);
        when(sources.documents(1)).thenReturn(List.of(card));
        assertEquals("needs_clarification",ask("便民卡在哪办？","").get("status"));
        var result=ask("2026-12-08三号楼便民卡在哪办？","");
        assertEquals("3号楼的地点为A厅。",result.get("answer"),result::toString);
        assertEquals("3号楼的时间为13:30。",ask("几点办？",(String)result.get("context_token")).get("answer"));
    }

    private Map<String,Object> ask(String text,String context) {
        return questions.answer(json.valueToTree(Map.of("question",text,"context_token",context)));
    }

    private Map<String,Object> notice(long id,String title,String... text) {
        var paragraphs=new ArrayList<Map<String,Object>>();
        for(int i=0;i<text.length;i++) paragraphs.add(Map.of("number",i+1,"text",text[i]));
        var document=Map.<String,Object>of("id",id,"version",1,"title",title,"rules",List.of(),
            "paragraphs",paragraphs,"body",String.join("\n",text),"sources_signature","signature"+id);
        when(sources.notice(id)).thenReturn(document);
        when(sources.documents(id)).thenReturn(List.of(document));
        when(sources.signature(id)).thenReturn("signature"+id);
        return document;
    }
}
