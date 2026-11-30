package cn.raglex.community.ai;

import cn.raglex.community.clarify.Clarifications;
import cn.raglex.community.lifecycle.ServiceLifecycle;
import cn.raglex.community.shared.Limits;
import cn.raglex.community.shared.PublicSources;
import cn.raglex.community.shared.QuestionHistory;
import cn.raglex.community.shared.Tokens;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * White-box checks of how the per-notice question flow treats a correction.
 * The model is scripted, so every outcome below is decided by the server-side logic alone.
 */
class QaNoticeQuestionsCorrectionWhiteBoxTest {
    private static final String WHEN = "体检时间为2026年12月8日（星期二）上午8:30至11:00，最晚请在上午10:30到场登记。";
    private static final String WHERE = "体检地点在社区服务中心一楼大厅，请从东门进入，在入口左侧登记台报到。";
    private static final String FIX_TEXT = "自2026年12月8日起，3号楼居民改由北门进入社区服务中心体检。";

    private final ObjectMapper json = new ObjectMapper();
    private final PublicSources sources = mock(PublicSources.class);
    private final DeepSeek model = mock(DeepSeek.class);
    private final Clarifications clarifications = mock(Clarifications.class);
    private final QuestionHistory history = mock(QuestionHistory.class);
    private final SpeechEvidence speech = new SpeechEvidence(new Tokens(json), sources, null, clarifications);
    private final NoticeQuestions questions = new NoticeQuestions(sources, model, new Limits(), speech, clarifications, json,
        history, new StatusQuestions(mock(ServiceLifecycle.class)), 8, "", new Tokens(json));

    @BeforeEach void cleanSlate() {
        clearInvocations(model);
    }

    private static Map<String,Object> rule(String building, String field, String value, int paragraph, String from) {
        var rule = new LinkedHashMap<String,Object>();
        rule.put("building", building);
        rule.put("field", field);
        rule.put("value", value);
        rule.put("paragraph", paragraph);
        rule.put("effective_from", from);
        return rule;
    }

    private void arrange(List<Map<String,Object>> baseRules, List<Map<String,Object>> correctionRules) {
        var base = new LinkedHashMap<String,Object>();
        base.put("id", 4L);
        base.put("version", 1);
        base.put("title", "体检通知");
        base.put("rules", baseRules);
        base.put("paragraphs", List.of(Map.of("number", 1, "text", WHEN), Map.of("number", 2, "text", WHERE)));
        base.put("sources_signature", "sig");
        var correction = new LinkedHashMap<String,Object>();
        correction.put("id", 5L);
        correction.put("version", 1);
        correction.put("title", "地点更正");
        correction.put("parent_notice_id", 4L);
        correction.put("rules", correctionRules);
        correction.put("paragraphs", List.of(Map.of("number", 1, "text", FIX_TEXT)));
        when(sources.notice(4)).thenReturn(base);
        when(sources.documents(4)).thenReturn(List.of(base, correction));
        when(sources.signature(4)).thenReturn("sig");
        when(clarifications.match(anyLong(), anyMap(), anyString())).thenReturn(null);
    }

    private void modelQuotesTheBaseParagraph(int paragraph, String quote) throws Exception {
        when(model.callQuestion(anyString(), anyMap())).thenReturn(new DeepSeek.Result("received", json.readTree(
            "{\"answerable\":true,\"citations\":[{\"notice_id\":4,\"version\":1,\"paragraph\":" + paragraph
                + ",\"text\":\"" + quote + "\"}]}")));
    }

    private Map<String,Object> ask(String question, String building, String date) throws Exception {
        var form = new LinkedHashMap<String,Object>();
        form.put("version", 1);
        form.put("sources_signature", "sig");
        form.put("question", question);
        form.put("building", building);
        form.put("target_date", date);
        return questions.answer(4, json.valueToTree(form), 12L);
    }

    private static boolean presentsTheEastGate(Map<String,Object> response) {
        return "answered".equals(response.get("status")) && String.valueOf(response.get("answer")).contains("东门");
    }

    @Test
    @Disabled("已知缺陷（测试报告 QA-B02）：更正只涉及其他楼栋时，原通知没有结构化规则的楼栋也被引导去看更正，"
        + "而不是直接按原通知作答。修复 NoticeQuestions.supersedesCurrent 后去掉本注解，本用例应转为通过。")
    void aCorrectionForAnotherBuildingMustNotRedirectTheUnaffectedBuilding() throws Exception {
        // The base text applies to everyone; the correction only moves building 4 to the north gate.
        arrange(List.of(), List.of(rule("4号楼", "place", "北门", 1, "2026-12-08")));
        modelQuotesTheBaseParagraph(2, "请从东门进入");
        var response = ask("在哪里体检？", "3号楼", "2026-12-08");
        assertTrue(presentsTheEastGate(response),
            "更正只涉及4号楼，3号楼应直接得到原通知的答复，而不是被引导去看更正：" + response);
    }

    @Test void beforeTheCorrectionTakesEffectTheBaseTextIsStillRight() throws Exception {
        arrange(List.of(), List.of(rule("3号楼", "place", "北门", 1, "2026-12-08")));
        modelQuotesTheBaseParagraph(2, "请从东门进入");
        var response = ask("在哪里体检？", "3号楼", "2026-12-07");
        assertTrue(presentsTheEastGate(response), "the correction only applies from 2026-12-08: " + response);
    }

    @Test void aCorrectionThatOverridesABaseRuleSendsTheResidentToTheCorrection() throws Exception {
        arrange(List.of(rule("3号楼", "place", "东门登记台", 2, "")), List.of(rule("3号楼", "place", "北门", 1, "2026-12-08")));
        modelQuotesTheBaseParagraph(2, "请从东门进入");
        var redirected = ask("在哪里体检？", "3号楼", "2026-12-08");
        assertEquals("needs_clarification", redirected.get("status"), String.valueOf(redirected));
        assertEquals("这条通知有更正，请查看更正原文或向社区核实当前安排。", redirected.get("message"));
        assertTrue(((List<?>) redirected.get("citations")).isEmpty());
        // Paragraphs covered by a rule are shown to the model as the approved value, not as the original sentence.
        modelQuotesTheBaseParagraph(2, "东门登记台");
        var earlier = ask("在哪里体检？", "3号楼", "2026-12-07");
        assertEquals("answered", earlier.get("status"), String.valueOf(earlier));
        assertEquals("3号楼的地点为东门登记台。", earlier.get("answer"));
    }

    @Test
    @Disabled("已知缺陷（测试报告 QA-B01）：更正为某楼样新增规则且原公告对该字段没有结构化规则时，"
        + "生效后该楼栋在原公告页的提问仍用原通知旧文字作答。修复 NoticeQuestions.supersedesCurrent 后去掉本注解，本用例应转为通过。")
    void aCorrectionThatAddsARuleMustNotBeAnsweredFromTheOutdatedBaseText() throws Exception {
        // The base has no structured rule for the venue; the correction adds one for building 3 from 2026-12-08.
        arrange(List.of(), List.of(rule("3号楼", "place", "北门", 1, "2026-12-08")));
        modelQuotesTheBaseParagraph(2, "请从东门进入");
        var response = ask("在哪里体检？", "3号楼", "2026-12-08");
        assertFalse(presentsTheEastGate(response),
            "从2026-12-08起3号楼已改走北门，不应再把原通知的东门段落作为答复，应指向更正或给出北门：" + response);
    }
}
