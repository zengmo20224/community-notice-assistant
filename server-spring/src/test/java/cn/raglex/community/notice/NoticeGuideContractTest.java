package cn.raglex.community.notice;

import cn.raglex.community.shared.ApiError;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static cn.raglex.community.notice.NoticeRules.*;
import static org.junit.jupiter.api.Assertions.*;

class NoticeGuideContractTest {
    private static final String DAY = "2026-11-23";

    @Test
    void sharesEquivalentMaterialsAcrossBuildingsWithoutAssumingTheirVenuesAreTheSame() {
        var document = document("3号楼到甲厅。\n4号楼到乙厅。\n3号楼请携带表格。\n4号楼请携带表格。",
            List.of(rule("3号楼", "place", "甲厅", 1), rule("4号楼", "place", "乙厅", 2),
                rule("3号楼", "materials", "表格", 3), rule("4号楼", "materials", "表格", 4)));

        var material = NoticeGuide.build(List.of(document), "materials", "", DAY, "");
        assertEquals("matched", material.get("status"));
        assertEquals("required", rows(material, "materials").get(0).get("mode"));
        assertTrue(material.get("speech_text").toString().contains("3号楼、4号楼"));

        var overview = NoticeGuide.build(List.of(document), "overview", "", DAY, "");
        assertEquals("select_building", overview.get("status"));
        assertEquals(List.of("materials"), rows(overview, "rows").stream().map(row -> row.get("field")).toList());
        assertEquals("unknown", NoticeGuide.build(List.of(document), "place", "99号楼", DAY, "").get("status"));
    }

    @Test
    void conflictingEligibilityWordingIsKeptAsEvidenceAndWithholdsGeneralizedInstructions() {
        var document = document("3号楼仅限本人办理申领。\n3号楼可代办申领。\n4号楼请办理申领。\n"
                + "3号楼请携带表格。\n4号楼请携带表格。",
            List.of(rule("3号楼", "action", "申领", 1), rule("3号楼", "action", "申领", 2),
                rule("4号楼", "action", "申领", 3), rule("3号楼", "materials", "表格", 4),
                rule("4号楼", "materials", "表格", 5)));
        var selected = NoticeGuide.build(List.of(document), "overview", "3号楼", DAY, "");
        assertEquals("partial", selected.get("status"));
        var conflict = rows(selected, "conflicts").get(0);
        assertEquals("action", conflict.get("field"));
        assertEquals(List.of("3号楼仅限本人办理申领。", "3号楼可代办申领。"),
            rows(conflict, "alternatives").stream().map(row -> citation(row).get("text")).toList());
        assertTrue(selected.get("speech_text").toString().contains("有不同说法"));

        var shared = NoticeGuide.build(List.of(document), "overview", "", DAY, "");
        assertEquals("select_building", shared.get("status"));
        assertTrue(rows(shared, "rows").isEmpty());
    }

    @Test
    void permitsAnApprovedOverviewUntilATextOnlyCorrectionObsoletesItsArrangements() {
        var textOnly = document("3号楼去甲厅。", List.of());
        String explanation = "请查看登记点。";
        var approved = NoticeGuide.build(List.of(textOnly), "overview", "", DAY, explanation);
        assertEquals("no_rules", approved.get("status"));
        assertEquals(explanation, approved.get("approved_overview"));

        var base = document("3号楼去甲厅。", List.of(rule("3号楼", "place", "甲厅", 1)));
        var correction = fields("id", 2, "version", 1, "title", "更正", "rules", List.of(),
            "paragraphs", paragraphs("暂停办理。"));
        var schedule = resolve(List.of(base, correction), "3号楼", DAY);
        assertEquals(true, schedule.get("correction_review_required"));
        assertTrue(rows(schedule, "rows").isEmpty());
    }

    @Test
    void rejectsCalendarAndSourceErrorsAtTheRuleBoundary() {
        assertThrows(ApiError.class, () -> targetDate("2026-02-30", 8));
        assertThrows(ApiError.class, () -> targetDate("0000-01-01", 8));
        assertThrows(ApiError.class, () -> text(Map.of("topic", "过长主题"), "topic", 2, "主题", false));
        assertThrows(ApiError.class, () -> validate(List.of(rule("3号楼", "place", "甲厅", 2)),
            paragraphs("3号楼去甲厅。"), false));

        var source = document("3号楼去甲厅。", List.of(rule("3号楼", "place", "甲厅", 1)));
        assertEquals("unknown", resolve(List.of(source), "4号楼", DAY).get("status"));
    }


    @Test
    void listeningMergesEffectiveSuccessiveCorrectionsAndWithholdsGenuineConflicts() {
        var base = document("请从东门进入。\n请携带身份证。", List.of(
            rule("3号楼", "place", "东门", 1), rule("3号楼", "materials", "身份证", 2)));
        var earlier = correction(2, "2026-11-20T01:00:00Z", "请从南门进入。\n10:30开始。",
            List.of(rule("3号楼", "place", "南门", 1), rule("3号楼", "time", "10:30", 2)));
        var updated = correction(3, "2026-11-22T01:00:00Z", "请从北门进入。",
            List.of(rule("3号楼", "place", "北门", 1)));
        var schedule = NoticeGuide.build(playbackDocuments(List.of(base, earlier, updated), Set.of(2L, 3L), DAY),
            "overview", "3号楼", DAY, "");
        var text = schedule.get("speech_text").toString();
        assertTrue(text.contains("北门") && text.contains("10:30") && text.contains("身份证"));
        assertFalse(text.contains("东门") || text.contains("南门"));

        var restored = NoticeGuide.build(playbackDocuments(List.of(base, earlier, updated), Set.of(2L), DAY),
            "overview", "3号楼", DAY, "");
        assertTrue(restored.get("speech_text").toString().contains("南门"));
        assertFalse(restored.get("speech_text").toString().contains("北门"));

        var conflicting = correction(4, "2026-11-22T01:00:00Z", "请从西门进入。",
            List.of(rule("3号楼", "place", "西门", 1)));
        var conflict = NoticeGuide.build(playbackDocuments(List.of(base, earlier, updated, conflicting), Set.of(2L, 3L, 4L), DAY),
            "overview", "3号楼", DAY, "");
        assertTrue(conflict.get("speech_text").toString().contains("地点有不同说法"));
    }

    private static Map<String, Object> correction(long id, String published, String text, List<Map<String, Object>> rules) {
        return fields("id", id, "version", 1, "published_at", published, "title", "公告更正",
            "paragraphs", paragraphs(text), "rules", rules);
    }
    @Test
    void listeningEnrichmentKeepsVerifiedEligibilitySeparateFromPersonalAttendance() {
        String audience = "本次免费体检面向青禾里社区年满65周岁的常住居民。";
        String attendance = "行动不便的居民可由家属陪同到场，体检须由居民本人参加。";
        String audienceParagraph = audience + "社区网格员将在居民楼公告栏同步张贴本通知，方便平时较少使用手机的居民了解安排。";
        var base = document(audienceParagraph + "\n" + attendance, List.of());
        var adjustment = correction(2, "2026-11-20T01:00:00Z", "请从北门进入。",
            List.of(rule("3号楼", "place", "北门", 1)));
        var quotes = List.of(Map.<String,Object>of("quote", audience, "text", "这次免费体检面向65岁以上常住居民。", "citations",
                List.of(Map.of("notice_id", 1, "version", 1, "paragraph", 1, "text", audienceParagraph))),
            Map.<String,Object>of("quote", attendance, "citations",
                List.of(Map.of("notice_id", 1, "version", 1, "paragraph", 2, "text", attendance))));
        var docs = ApprovedGuideRules.enrich(List.of(base, adjustment), quotes, List.of("3号楼"));
        var guide = NoticeGuide.build(playbackDocuments(docs, Set.of(2L), DAY), "overview", "3号楼", DAY, "");
        assertEquals("matched", guide.get("status"));
        assertTrue(guide.get("speech_text").toString().contains("65周岁"));
        assertTrue(guide.get("speech_text").toString().contains("本人参加"));
        assertEquals("这次免费体检面向65岁以上常住居民", rows(guide, "rows").stream()
            .filter(row -> "action".equals(row.get("field"))).findFirst().orElseThrow().get("playback_value"));
        String restrictedAudience = "本次免费体检仅面向4号楼年满65周岁的常住居民。";
        var restricted = document(restrictedAudience, List.of());
        var restrictedQuote = Map.<String,Object>of("quote", restrictedAudience, "text", restrictedAudience,
            "citations", List.of(Map.of("notice_id", 1, "version", 1, "paragraph", 1, "text", restrictedAudience)));
        var restrictedDocs = ApprovedGuideRules.enrich(List.of(restricted, adjustment), List.of(restrictedQuote), List.of("3号楼"));
        var wrongScope = NoticeGuide.build(restrictedDocs, "overview", "3号楼", DAY, "");
        assertFalse(wrongScope.get("speech_text").toString().contains("65周岁"));
    }
    private static Map<String, Object> document(String text, List<Map<String, Object>> rules) {
        return fields("id", 1, "version", 1, "title", "办理公告", "paragraphs", paragraphs(text), "rules", rules);
    }

    private static Map<String, Object> rule(String building, String field, String value, int paragraph) {
        return fields("building", building, "field", field, "value", value, "paragraph", paragraph, "effective_from", "");
    }
}






