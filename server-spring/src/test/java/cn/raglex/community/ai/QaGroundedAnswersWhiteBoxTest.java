package cn.raglex.community.ai;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static cn.raglex.community.ai.QuestionLanguage.Intent;
import static org.junit.jupiter.api.Assertions.*;

/** White-box checks of how a verified answer is built from the official paragraphs and rules. */
class QaGroundedAnswersWhiteBoxTest {
    private static final String WHEN = "体检时间为2026年12月8日（星期二）上午8:30至11:00，最晚请在上午10:30到场登记。";
    private static final String WHERE = "体检地点在青禾里社区服务中心一楼大厅，请从东门进入，在入口左侧登记台报到。";
    private static final String BRING = "请携带本人身份证原件和社区发放的体检登记表，身份证复印件不能代替原件。";
    private static final String BOTH = "3号楼和4号楼居民办理时须携带本人身份证原件。";
    private static final String DAY = "2026-12-08";

    private static Map<String,Object> paragraph(int number, String text) {
        return Map.of("number", number, "text", text);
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

    private static Map<String,Object> document(long id, List<Map<String,Object>> paragraphs,
                                               List<Map<String,Object>> rules, Long parent) {
        var document = new LinkedHashMap<String,Object>();
        document.put("id", id);
        document.put("version", 1);
        document.put("title", "通知" + id);
        document.put("paragraphs", paragraphs);
        document.put("rules", rules);
        if (parent != null) document.put("parent_notice_id", parent);
        return document;
    }

    private static Map<String,Object> base(List<Map<String,Object>> rules) {
        return document(6, List.of(paragraph(1, WHEN), paragraph(2, WHERE), paragraph(3, BRING)), rules, null);
    }

    private static Map<String,Object> correction(String text, List<Map<String,Object>> rules) {
        return document(7, List.of(paragraph(1, text)), rules, 6L);
    }

    private static List<Intent> intents(Intent... values) {
        return List.of(values);
    }

    private static String cited(GroundedAnswers.Answer answer) {
        return answer.citations().stream().map(c -> c.get("notice_id") + ":" + c.get("paragraph")).toList().toString();
    }

    @Test void nothingIsAnsweredWithoutATopic() {
        var answer = GroundedAnswers.explicit(List.of(base(List.of())), intents(), "", DAY, "通知说了什么？");
        assertEquals("", answer.followup());
        assertEquals("", answer.answer());
        assertTrue(answer.citations().isEmpty());
    }

    @Test void aPlainNoticeIsAnsweredWithTheWholeMatchingParagraph() {
        var plain = List.of(base(List.of()));
        var where = GroundedAnswers.explicit(plain, intents(Intent.PLACE), "", DAY, "在哪里体检？");
        var when = GroundedAnswers.explicit(plain, intents(Intent.TIME), "", DAY, "最迟几点要到场登记？");
        var bring = GroundedAnswers.explicit(plain, intents(Intent.MATERIALS), "", DAY, "要带什么？");
        for (var answer : List.of(where, when, bring)) {
            assertEquals("", answer.followup());
            assertEquals(1, answer.citations().size());
        }
        assertEquals(WHERE, where.citations().get(0).get("text"));
        assertEquals(WHEN, when.citations().get(0).get("text"));
        assertEquals(BRING, bring.citations().get(0).get("text"));
        assertTrue(where.answer().contains("东门"));
        assertTrue(when.answer().contains("10:30"));
        assertTrue(bring.answer().contains("身份证") && bring.answer().contains("不能"));
    }

    @Test void noParagraphMeansNoAnswer() {
        var answer = GroundedAnswers.explicit(List.of(base(List.of())), intents(Intent.FEE), "", DAY, "要多少钱？");
        assertEquals("", answer.answer());
        assertTrue(answer.citations().isEmpty());
    }

    @Test void structuredRulesGiveTheApprovedValueAndItsParagraph() {
        var rules = List.of(rule("3号楼", "place", "A厅", 1, ""));
        var notice = List.of(document(6, List.of(paragraph(1, "3号楼居民到A厅办理。")), rules, null));
        var answer = GroundedAnswers.explicit(notice, intents(Intent.PLACE), "3号楼", DAY, "去哪里办理？");
        assertEquals("", answer.followup());
        assertEquals("3号楼的地点为A厅。", answer.answer());
        assertEquals("[6:1]", cited(answer));
    }

    @Test void aChoiceIsRequestedWhenSeveralBuildingsApplyAndUnknownBuildingsGetNothing() {
        var rules = List.of(rule("3号楼", "place", "A厅", 1, ""), rule("4号楼", "place", "B厅", 2, ""));
        var notice = List.of(document(6, List.of(paragraph(1, "3号楼居民到A厅办理。"), paragraph(2, "4号楼居民到B厅办理。")), rules, null));
        assertEquals("select_building", GroundedAnswers.explicit(notice, intents(Intent.PLACE), "", DAY, "去哪里办理？").followup());
        var unknown = GroundedAnswers.explicit(notice, intents(Intent.PLACE), "9号楼", DAY, "去哪里办理？");
        assertEquals("", unknown.answer());
        assertTrue(unknown.citations().isEmpty());
    }

    @Test void aCorrectionThatAddsARuleIsUsedOnceItTakesEffect() {
        var documents = List.of(base(List.of()),
            correction("自2026年12月8日起，3号楼居民改由北门进入。", List.of(rule("3号楼", "place", "北门", 1, "2026-12-08"))));
        var answered = GroundedAnswers.explicit(documents, intents(Intent.PLACE), "3号楼", "2026-12-08", "在哪里体检？");
        assertEquals("", answered.followup());
        assertEquals("3号楼的地点为北门。", answered.answer());
        assertEquals("[7:1]", cited(answered));
    }

    @Test void aCorrectionWithFreeTextOnlyDefersToReview() {
        var documents = List.of(base(List.of()), correction("请以现场指引为准。", List.of()));
        var answer = GroundedAnswers.explicit(documents, intents(Intent.PLACE), "3号楼", DAY, "在哪里体检？");
        assertEquals("correction_review", answer.followup());
        assertTrue(answer.citations().isEmpty());
    }

    @Test void aParagraphAboutSeveralBuildingsIsNotOfferedToOneBuilding() {
        var notice = List.of(document(6, List.of(paragraph(1, BOTH)), List.of(), null));
        var answer = GroundedAnswers.explicit(notice, intents(Intent.MATERIALS), "3号楼", DAY, "要带什么？");
        assertEquals("mixed_paragraph", answer.followup());
        assertTrue(answer.citations().isEmpty());
    }
}
