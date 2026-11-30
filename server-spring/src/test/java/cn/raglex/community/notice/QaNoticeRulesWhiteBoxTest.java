package cn.raglex.community.notice;

import cn.raglex.community.shared.ApiError;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** White-box checks of the building-rule engine: paragraph splitting, dates, validation and resolution. */
class QaNoticeRulesWhiteBoxTest {
    private static final String PLACE_3 = "3号楼居民请于周一上午9点至11点到A厅办理便民卡，携带本人身份证原件。";
    private static final String PLACE_4 = "4号楼居民请于周二上午9点至11点到B厅办理便民卡，携带本人身份证原件。";
    private static final List<Map<String,Object>> PARAGRAPHS = List.of(
        Map.of("number", 1, "text", "各位居民：便民卡分批办理安排如下。"),
        Map.of("number", 2, "text", PLACE_3),
        Map.of("number", 3, "text", PLACE_4));
    private static final List<Map<String,Object>> BASE_RULES = List.of(
        rule("3号楼", "place", "A厅", 2, ""),
        rule("4号楼", "place", "B厅", 3, ""),
        rule("3号楼", "time", "周一上午9点至11点", 2, ""));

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
        return document(6, PARAGRAPHS, rules, null);
    }

    private static Map<String,Object> correction(long id, String text, List<Map<String,Object>> rules) {
        return document(id, List.of(paragraph(1, text)), rules, 6L);
    }

    private static String value(Map<String,Object> resolved, String field) {
        return NoticeRules.rows(resolved, "rows").stream().filter(row -> field.equals(row.get("field")))
            .map(row -> (String) row.get("value")).findFirst().orElse(null);
    }

    private static long citationNotice(Map<String,Object> resolved, String field) {
        return ((Number) NoticeRules.citation(NoticeRules.rows(resolved, "rows").stream()
            .filter(row -> field.equals(row.get("field"))).findFirst().orElseThrow()).get("notice_id")).longValue();
    }

    @Test void paragraphsNumberTheNonEmptyLinesAndIgnoreEveryKindOfLineBreak() {
        var parts = NoticeRules.paragraphs(" 第一段 \r\n\r\n第二段\t\n第三段\u2028第四段\u001c\u001d  \n\u3000");
        assertEquals(List.of("第一段", "第二段", "第三段", "第四段"),
            parts.stream().map(part -> part.get("text")).toList());
        assertEquals(List.of(1, 2, 3, 4), parts.stream().map(part -> part.get("number")).toList());
        assertTrue(NoticeRules.paragraphs(" \r\n\t ").isEmpty());
        assertTrue(NoticeRules.paragraphs("").isEmpty());
    }

    @Test void targetDateDefaultsToTodayInTheCommunityTimeZoneAndValidatesInput() {
        assertEquals(LocalDate.now(ZoneOffset.ofHours(8)).toString(), NoticeRules.targetDate("", 8));
        assertEquals("2026-12-08", NoticeRules.targetDate("2026-12-08", 8));
        assertTrue(NoticeRules.targetDate("", -5).matches("\\d{4}-\\d{2}-\\d{2}"));
        for (String bad : List.of("2026-13-01", "2026-02-30", "0000-01-01", "2026-1-1", "2026/12/08", " 2026-12-08", "2026-12-08 ")) {
            ApiError error = assertThrows(ApiError.class, () -> NoticeRules.targetDate(bad, 8), bad);
            assertEquals(400, error.status(), bad);
        }
    }

    @Test void resolveReportsNoRulesWhenNothingIsStructured() {
        var result = NoticeRules.resolve(List.of(base(List.of())), "3号楼", "2026-12-05");
        assertEquals("no_rules", result.get("status"));
        assertTrue(NoticeRules.rows(result, "rows").isEmpty());
    }

    @Test void resolveAnswersFromTheRulesAndCitesTheExactParagraph() {
        var result = NoticeRules.resolve(List.of(base(BASE_RULES)), "3号楼", "2026-12-05");
        assertEquals("matched", result.get("status"));
        assertEquals(List.of("time", "place"), NoticeRules.rows(result, "rows").stream().map(row -> row.get("field")).toList());
        assertEquals("A厅", value(result, "place"));
        assertEquals("周一上午9点至11点", value(result, "time"));
        var citation = NoticeRules.citation(NoticeRules.rows(result, "rows").get(1));
        assertEquals(6L, ((Number) citation.get("notice_id")).longValue());
        assertEquals(2, citation.get("paragraph"));
        assertEquals(PLACE_3, citation.get("text"));
        assertEquals(List.of("3号楼", "4号楼"), result.get("buildings"));
    }

    @Test void resolveAppliesACorrectionOnlyFromItsEffectiveDateAndOnlyToItsBuilding() {
        var fix = correction(7, "自2026年12月5日起，3号楼改到C厅办理。", List.of(rule("3号楼", "place", "C厅", 1, "2026-12-05")));
        var documents = List.of(base(BASE_RULES), fix);
        var before = NoticeRules.resolve(documents, "3号楼", "2026-12-04");
        var onDate = NoticeRules.resolve(documents, "3号楼", "2026-12-05");
        assertEquals("A厅", value(before, "place"));
        assertEquals(6L, citationNotice(before, "place"));
        assertEquals("C厅", value(onDate, "place"));
        assertEquals(7L, citationNotice(onDate, "place"), "the citation must point at the correction");
        assertEquals("周一上午9点至11点", value(onDate, "time"), "an untouched field keeps the base rule");
        assertEquals("B厅", value(NoticeRules.resolve(documents, "4号楼", "2026-12-05"), "place"));
    }

    @Test void resolveReportsConflictingCorrectionsInsteadOfGuessing() {
        var first = correction(7, "3号楼改到C厅办理。", List.of(rule("3号楼", "place", "C厅", 1, "2026-12-05")));
        var second = correction(8, "3号楼改到D厅办理。", List.of(rule("3号楼", "place", "D厅", 1, "2026-12-05")));
        var result = NoticeRules.resolve(List.of(base(BASE_RULES), first, second), "3号楼", "2026-12-05");
        assertEquals("conflict", result.get("status"));
        assertEquals(1, NoticeRules.rows(result, "conflicts").size());
        assertEquals("周一上午9点至11点", value(result, "time"), "fields without a conflict are still answered");
    }

    @Test void resolveWantsReviewWhenAFreeTextCorrectionExists() {
        var freeText = correction(7, "请以现场指引为准。", List.of());
        var result = NoticeRules.resolve(List.of(base(BASE_RULES), freeText), "3号楼", "2026-12-05");
        assertEquals(true, result.get("correction_review_required"));
        assertEquals(NoticeRules.REVIEW_MESSAGE, result.get("message"));
        assertTrue(NoticeRules.rows(result, "rows").isEmpty());
    }

    @Test void resolveAsksForABuildingOrReportsABuildingWithoutArrangement() {
        var documents = List.of(base(BASE_RULES));
        assertEquals("select_building", NoticeRules.resolve(documents, "", "2026-12-05").get("status"));
        assertEquals("unknown", NoticeRules.resolve(documents, "9号楼", "2026-12-05").get("status"));
        var single = List.of(base(List.of(rule("3号楼", "place", "A厅", 2, ""))));
        assertEquals("A厅", value(NoticeRules.resolve(single, "", "2026-12-05"), "place"), "one building needs no choice");
        assertEquals(400, assertThrows(ApiError.class, () -> NoticeRules.resolve(documents, "3号楼", "2026-13-01")).status());
    }

    @Test void playbackKeepsOnlyTheLatestEffectiveCorrectionPerBuildingAndField() {
        var first = correction(7, "3号楼改到C厅办理。", List.of(rule("3号楼", "place", "C厅", 1, "2026-12-05")));
        var second = correction(8, "3号楼改到D厅办理。", List.of(rule("3号楼", "place", "D厅", 1, "2026-12-10")));
        var documents = List.of(base(BASE_RULES), first, second);
        assertEquals(List.of(6L, 7L), NoticeRules.playbackDocuments(documents, Set.of(7L, 8L), "2026-12-09").stream()
            .map(doc -> ((Number) doc.get("id")).longValue()).toList());
        assertEquals(List.of(6L, 8L), NoticeRules.playbackDocuments(documents, Set.of(7L, 8L), "2026-12-10").stream()
            .map(doc -> ((Number) doc.get("id")).longValue()).toList());
        assertEquals(List.of(6L), NoticeRules.playbackDocuments(documents, Set.of(), "2026-12-10").stream()
            .map(doc -> ((Number) doc.get("id")).longValue()).toList());
    }

    @Test void validateRequiresTheBuildingAndTheValueToAppearInTheCitedParagraph() {
        Map<String,Object> valid = rule("3号楼", "place", "A厅", 2, "");
        List<Map<String,Object>> normalized = NoticeRules.validate(List.of(valid), PARAGRAPHS, false);
        assertEquals("3号楼", normalized.get(0).get("building"));
        assertEquals("", normalized.get(0).get("effective_from"));
        var rejected = new ArrayList<Map<String,Object>>();
        rejected.add(rule("9号楼", "place", "A厅", 2, ""));
        rejected.add(rule("3号楼", "place", "Z厅", 2, ""));
        rejected.add(rule("3号楼", "place", "A厅", 9, ""));
        rejected.add(rule("3号楼", "place", "A厅", 0, ""));
        rejected.add(rule("3号楼", "color", "红色", 2, ""));
        rejected.add(rule("3栋", "place", "A厅", 2, ""));
        rejected.add(rule("3号楼", "place", "   ", 2, ""));
        for (var bad : rejected) {
            ApiError error = assertThrows(ApiError.class, () -> NoticeRules.validate(List.of(bad), PARAGRAPHS, false), String.valueOf(bad));
            assertEquals(400, error.status(), String.valueOf(bad));
        }
    }

    @Test void validateRequiresADateOnCorrectionsAndToleratesMalformedInput() {
        var paragraphs = List.of(paragraph(1, "3号楼自2026年12月5日起改到C厅办理。"));
        assertDoesNotThrow(() -> NoticeRules.validate(List.of(rule("3号楼", "place", "C厅", 1, "2026-12-05")), paragraphs, true));
        assertEquals(400, assertThrows(ApiError.class,
            () -> NoticeRules.validate(List.of(rule("3号楼", "place", "C厅", 1, "")), paragraphs, true)).status());
        assertDoesNotThrow(() -> NoticeRules.validate(List.of(rule("3号楼", "place", "C厅", 1, "")), paragraphs, false));
        for (Object bad : List.of("not-a-list", List.of("x"), List.of(Map.of("building", "3号楼")))) {
            assertEquals(400, assertThrows(ApiError.class, () -> NoticeRules.validate(bad, paragraphs, false)).status());
        }
    }

    @Test void buildingNamesAcceptSpacedFormsAndRejectAnythingElse() {
        assertEquals("3号楼", NoticeRules.buildingName("3号楼"));
        assertEquals("3号楼", NoticeRules.buildingName(" 3 号楼 "));
        assertEquals("", NoticeRules.buildingName("3栋"));
        assertEquals("", NoticeRules.buildingName("3号楼A单元"));
        assertEquals("", NoticeRules.buildingName(3));
        assertEquals("", NoticeRules.buildingName(null));
        // A leading zero is kept as typed here; ResidentContacts and question parsing normalise it to 3号楼.
        assertEquals("03号楼", NoticeRules.buildingName("03号楼"));
        assertEquals(List.of("2号楼", "3号楼", "10号楼"), NoticeRules.orderedBuildings(List.of(
            base(List.of(rule("10号楼", "place", "A厅", 2, ""), rule("2号楼", "place", "A厅", 2, ""), rule("3号楼", "place", "A厅", 2, ""))))));
    }
}
