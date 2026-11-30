package cn.raglex.community.ai;

import cn.raglex.community.clarify.Clarifications;
import cn.raglex.community.shared.Limits;
import cn.raglex.community.shared.PublicSources;
import cn.raglex.community.shared.Tokens;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * White-box checks of the home-page question flow ("问社区"), which does not name a notice.
 * The model is scripted and counted, so every outcome below is decided by the server-side routing alone.
 */
class QaHomeQuestionsWhiteBoxTest {
    private static final String NOT_STATED = "现有通知未说明这个问题，请查阅原文或向工作人员核实。";
    private static final List<String> HEALTH = List.of(
        "本次免费体检面向青禾里社区年满65周岁的常住居民。",
        "体检时间为2026年12月8日（星期二）上午8:30至11:00，最晚请在上午10:30到场登记。工作人员将按现场登记顺序引导居民前往相应区域。",
        "体检地点在青禾里社区服务中心一楼大厅，请从东门进入，在入口左侧登记台报到。",
        "请携带本人身份证原件和社区发放的体检登记表，身份证复印件不能代替原件。");

    private final ObjectMapper json = new ObjectMapper();
    private final PublicSources sources = mock(PublicSources.class);
    private final DeepSeek model = mock(DeepSeek.class);
    private final Clarifications clarifications = mock(Clarifications.class);
    private final StatusQuestions serviceStatus = mock(StatusQuestions.class);
    private final HomeQuestions home = new HomeQuestions(sources, new Tokens(json),
        new SpeechEvidence(new Tokens(json), sources, null, clarifications), clarifications, model, new Limits(), serviceStatus, 8);
    private Map<String,Object> health;
    private Map<String,Object> other;

    @BeforeEach void twoPublishedNotices() {
        health = notice(6, "【演示】青禾里社区长者免费体检通知", "健康体检");
        other = notice(7, "【联调对照】另一场体检", "健康体检");
        publish(List.of(health, other));
        when(model.configured()).thenReturn(true);
        when(serviceStatus.stamp(anyLong())).thenReturn("");
        // A Mockito mock hands back an empty map for a Map-returning method; "no override" and "no approved
        // clarification" must be null, otherwise the flow answers with that empty map.
        when(serviceStatus.override(anyLong(), any(), any(), any(), any())).thenReturn(null);
        when(clarifications.match(anyLong(), anyMap(), anyString())).thenReturn(null);
    }

    private static Map<String,Object> notice(long id, String title, String topic) {
        var doc = new LinkedHashMap<String,Object>();
        doc.put("id", id);
        doc.put("version", 2);
        doc.put("title", title);
        doc.put("category", "健康服务");
        doc.put("audience", "长者");
        doc.put("topic", topic);
        doc.put("parent_notice_id", null);
        doc.put("rules", List.of());
        doc.put("sources_signature", "sig" + id);
        var paragraphs = new ArrayList<Map<String,Object>>();
        for (int index = 0; index < HEALTH.size(); index++) paragraphs.add(Map.of("number", index + 1, "text", HEALTH.get(index)));
        doc.put("paragraphs", paragraphs);
        doc.put("body", String.join("\n", HEALTH));
        return doc;
    }

    private void publish(List<Map<String,Object>> bases) {
        when(sources.list()).thenReturn(bases);
        for (var doc : bases) {
            long id = (Long) doc.get("id");
            when(sources.notice(id)).thenReturn(doc);
            when(sources.documents(id)).thenReturn(List.of(doc));
            when(sources.signature(id)).thenReturn(String.valueOf(doc.get("sources_signature")));
        }
    }

    private Map<String,Object> ask(Object... fields) throws Exception {
        var form = new LinkedHashMap<String,Object>();
        for (int index = 0; index + 1 < fields.length; index += 2) form.put(String.valueOf(fields[index]), fields[index + 1]);
        return home.answer(json.valueToTree(form));
    }

    private static String shown(Map<String,Object> response) {
        return response.get("status") + "｜" + response.get("message") + "｜" + response.get("answer");
    }

    @Test void aListingIsAnsweredUnlessTheResidentSays现在() throws Exception {
        var plain = ask("question", "有哪些通知？");
        assertEquals("answered", plain.get("status"), String.valueOf(plain));
        assertTrue(String.valueOf(plain.get("answer")).contains("长者免费体检通知"), String.valueOf(plain.get("answer")));
        var now = ask("question", "现在有哪些通知？");
        assertEquals("unanswered", now.get("status"), shown(now));
        assertEquals(NOT_STATED, now.get("message"));
        verify(model, never()).callQuestion(anyString(), anyMap());
    }

    @Test void aQuestionThatFitsTwoNoticesIsDroppedInsteadOfAskingWhichOne() throws Exception {
        var response = ask("question", "体检几点开始？");
        assertEquals("unanswered", response.get("status"), shown(response));
        assertEquals(NOT_STATED, response.get("message"),
            "both notices state the time; the resident is told that the notices do not answer the question");
        verify(model, never()).callQuestion(anyString(), anyMap());
        publish(List.of(health));
        var single = ask("question", "体检几点开始？");
        assertEquals("answered", single.get("status"), "with a single notice the same question is routed: " + shown(single));
        assertTrue(String.valueOf(single.get("citations")).contains("8:30"), String.valueOf(single.get("citations")));
    }

    @Test void wordsOutsideTheTitleStopTheQuestionFromReachingTheNotice() throws Exception {
        // The time and the documents to bring are stated in the notice; none of these wordings reaches it.
        for (String question : List.of("体检最晚几点到场登记？", "体检要带什么材料？", "通知里有没有上门接送？")) {
            var response = ask("question", question);
            assertEquals("unanswered", response.get("status"), question + " → " + shown(response));
        }
        verify(model, never()).callQuestion(anyString(), anyMap());
    }

    @Test void afterAListingTheResidentCanReferToTheFirstNotice() throws Exception {
        var listing = ask("question", "有哪些通知？");
        var followUp = ask("question", "第一个通知讲了什么？", "context_token", listing.get("context_token"));
        assertEquals("answered", followUp.get("status"), shown(followUp));
    }
}
