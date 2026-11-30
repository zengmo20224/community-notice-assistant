package cn.raglex.community.notice;

import cn.raglex.community.shared.*;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.transaction.managed.ManagedTransactionFactory;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.sqlite.SQLiteDataSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.web.MockMultipartFile;
import static cn.raglex.community.notice.NoticeRules.*;
import static org.junit.jupiter.api.Assertions.*;

class NoticeWorkflowTest {
    @Test
    void publishesVersionedCorrectionsAndPreservesPreviousPublicDraft() throws Exception {
        var sqlite = new SQLiteDataSource();
        sqlite.setUrl("jdbc:sqlite::memory:");
        try (var connection = new SingleConnectionDataSource(sqlite.getConnection(), true)) {
            new ResourceDatabasePopulator(new ClassPathResource("db/schema.sql")).execute(connection);
            var db = new JdbcTemplate(connection);
            db.update("insert into users(id,username,email,password_hash,is_active,role) values(1,'admin','a@b','x',1,'admin')");
            var json = new ObjectMapper();
            var publicSources = new PublicSources(db, json);
            var published = new java.util.ArrayList<Object>();
            var configuration = new MybatisConfiguration();
            configuration.setMapUnderscoreToCamelCase(true);
            configuration.setEnvironment(new Environment("test", new ManagedTransactionFactory(), connection));
            configuration.addMapper(NoticeMapper.class);
            try (var session = new MybatisSqlSessionFactoryBuilder().build(configuration).openSession(true)) {
                var service = new NoticeService(db, session.getMapper(NoticeMapper.class), json, publicSources, new Tokens(json), published::add);

                var upload = new MockMultipartFile("file","../养老通知.txt","text/plain",
                    "\uFEFF3号楼请到A厅。\r\n\r\n4号楼请到B厅。".getBytes(StandardCharsets.UTF_8));
                var source = service.importFile(upload, 1);
                assertEquals("养老通知.txt", source.get("filename"));
                assertEquals(2, rows(source, "paragraphs").size());
                var baseForm = fields("title", "社区办理公告", "category", "社区服务", "audience", "居民", "topic", "报名",
                    "body", source.get("body"), "source_file_id", number(source, "id"),
                    "rules", List.of(rule("3号楼", "A厅", 1, ""), rule("4号楼", "B厅", 2, "")));
                assertEquals(403, assertThrows(ApiError.class, () -> service.create(baseForm, 2)).status());
                var saved = service.create(baseForm, 1);
                int base = number(saved, "id");
                assertThrows(ApiError.class, () -> publicSources.notice(base));
                var released = service.publish(base, Map.of("expected_revision", 1), 1);
                assertEquals(released, service.publish(base, Map.of("expected_revision", 1), 1));
                assertEquals(List.of(new Published(base, 1)), published);
                assertEquals("报名", publicSources.list().get(0).get("topic"));

                var correctionForm = fields("title", "更正", "category", "社区服务", "parent_notice_id", base, "parent_version", 1,
                    "body", "3号楼从2026-11-23改到C厅。", "rules", List.of(rule("3号楼", "C厅", 1, "2026-11-23")));
                int correction = number(service.create(correctionForm, 1), "id");
                var expectedRevision = Map.<String, Object>of("expected_revision", 1);
                assertThrows(ApiError.class, () -> service.publish(correction, expectedRevision, 1));
                var preview = service.impact(correction, 1, "2026-11-22");
                assertTrue(((java.util.Collection<?>) preview.get("affected_buildings")).contains("3号楼"));
                assertEquals(4, rows(preview, "scenarios").size());
                var stale = fields("expected_revision", 1, "impact_preview_token", preview.get("token"));
                correctionForm.put("expected_revision", 1);
                service.update(correction, correctionForm, 1);
                assertThrows(ApiError.class, () -> service.publish(correction, stale, 1));
                var fresh = service.impact(correction, 2, "2026-11-22");
                service.publish(correction, fields("expected_revision", 2, "impact_preview_token", fresh.get("token")), 1);

                var documents = publicSources.documents(base);
                assertEquals("A厅", rows(resolve(documents, "3号楼", "2026-11-22"), "rows").get(0).get("value"));
                var guide = NoticeGuide.build(documents, "place", "3号楼", "2026-11-23", "");
                assertEquals("C厅", rows(guide, "rows").get(0).get("value"));
                assertEquals(1, rows(guide, "changes").size());
                assertEquals("B厅", rows(resolve(documents, "4号楼", "2026-11-23"), "rows").get(0).get("value"));

                String priorSignature = publicSources.signature(base);
                service.withdraw(correction, 3);
                assertNotEquals(priorSignature, publicSources.signature(base));
                assertThrows(ApiError.class, () -> publicSources.notice(correction));
                int revision = number(released, "revision");
                baseForm.put("expected_revision", revision);
                baseForm.put("title", "新标题");
                var edit = service.update(base, baseForm, 1);
                assertEquals(2, edit.get("version"));
                assertEquals("社区办理公告", publicSources.notice(base).get("title"));
                service.publish(base, Map.of("expected_revision", revision + 1), 1);
                assertEquals("新标题", publicSources.notice(base).get("title"));
            }
        }
    }

    @Test
    void guideMaintainsConditionalEvidenceAndFailsClosedAfterTextCorrection() {
        String body = "3号楼如果代办，请携带身份证原件。";
        var rule = fields("building", "3号楼", "field", "materials", "value", "身份证原件",
            "paragraph", 1, "effective_from", "");
        var base = fields("id", 1, "version", 1, "title", "公告", "paragraphs", paragraphs(body), "rules", List.of(rule));
        var guide = NoticeGuide.build(List.of(base), "materials", "3号楼", "2026-11-22", "");
        assertEquals("conditional", rows(guide, "materials").get(0).get("mode"));
        assertTrue(guide.get("speech_text").toString().contains(body.stripTrailing().replaceFirst("。$", "")));
        var correction = fields("id", 2, "version", 1, "title", "更正", "rules", List.of());
        var fallback = NoticeGuide.build(List.of(base, correction), "materials", "", "2026-11-22", body);
        assertEquals(true, fallback.get("correction_review_required"));
        assertTrue(rows(fallback, "rows").isEmpty());
        assertFalse(fallback.get("speech_text").toString().contains("身份证"));
        assertThrows(ApiError.class, () -> validate(List.of(rule("4号楼", "身份证原件", 1, "")), paragraphs(body), false));
    }

    private static int number(Map<String, Object> map, String key) {
        return ((Number) map.get(key)).intValue();
    }

    @Test
    void correctedChecklistKeepsScopeAndEvidenceAcrossDates() {
        var place = rule("3号楼", "A厅", 1, "");
        var materials = fields("building", "3号楼", "field", "materials", "value", "身份证原件",
            "paragraph", 2, "effective_from", "");
        var base = fields("id", 1, "version", 1, "title", "公告", "paragraphs",
            paragraphs("3号楼到A厅。\n3号楼如需代办，请携带身份证原件。"), "rules", List.of(place, materials));
        var fix = fields("id", 2, "version", 1, "title", "更正", "paragraphs", paragraphs("3号楼改到C厅。"),
            "rules", List.of(rule("3号楼", "C厅", 1, "2026-11-23")));
        var docs = List.of(base, fix);
        var before = NoticeGuide.build(docs, "overview", "3号楼", "2026-11-22", "");
        assertEquals("confirmed", NoticeImpact.fieldRow(before, "check_points", "place").get("status"));
        var after = NoticeGuide.build(docs, "overview", "3号楼", "2026-11-23", "");
        var changed = NoticeImpact.fieldRow(after, "check_points", "place");
        assertEquals("changed", changed.get("status"));
        assertEquals("A厅", ((Map<?, ?>) changed.get("previous")).get("value"));
        assertEquals("C厅", ((Map<?, ?>) changed.get("current")).get("value"));
        assertEquals("confirmed", NoticeImpact.fieldRow(after, "check_points", "materials").get("status"));
        assertEquals("pending", NoticeImpact.fieldRow(after, "check_points", "time").get("status"));
        assertFalse(after.get("speech_text").toString().contains("A厅"));
        assertTrue(after.get("speech_text").toString().contains("如需代办"));
        var unknown = NoticeGuide.build(docs, "overview", "9号楼", "2026-11-23", "");
        assertTrue(rows(unknown, "check_points").stream().allMatch(point -> "pending".equals(point.get("status"))));
    }

    @Test
    void correctedChecklistUsesApprovedOriginalParagraphsWhenOriginalHasNoRules() {
        var source = paragraphs("3号楼请从东门进入。\n4号楼请从东门进入。\n请携带身份证原件和体检登记表。");
        var base = fields("id", 1, "version", 2, "title", "体检公告", "paragraphs", source, "rules", List.of());
        var fix = fields("id", 2, "version", 1, "title", "更正", "paragraphs", paragraphs("3号楼从北门办理。"),
            "rules", List.of(rule("3号楼", "北门", 1, "2026-11-23")));
        var approved = source.stream().map(part -> fields("quote", part.get("text"), "citations",
            List.of(fields("notice_id", 1L, "version", 2L, "paragraph", part.get("number"), "text", part.get("text"))))).toList();
        var docs = ApprovedGuideRules.enrich(List.of(base, fix), approved);
        var third = NoticeGuide.build(docs, "overview", "3号楼", "2026-11-23", "");
        var fourth = NoticeGuide.build(docs, "overview", "4号楼", "2026-11-23", "");
        assertTrue(third.get("speech_text").toString().contains("北门"));
        assertFalse(third.get("speech_text").toString().contains("东门"));
        assertTrue(fourth.get("speech_text").toString().contains("东门"));
        assertFalse(fourth.get("speech_text").toString().contains("北门"));
        for (var result : List.of(third, fourth)) {
            var material = NoticeImpact.fieldRow(result, "check_points", "materials");
            assertEquals("confirmed", material.get("status"));
            assertEquals("请携带身份证原件和体检登记表。", ((Map<?, ?>) material.get("current")).get("value"));
        }
        var unapproved = ApprovedGuideRules.enrich(List.of(base, fix), List.of());
        var noMaterial = NoticeGuide.build(unapproved, "overview", "3号楼", "2026-11-23", "");
        assertEquals("pending", NoticeImpact.fieldRow(noMaterial, "check_points", "materials").get("status"));
    }

    @Test
    void approvedBriefNeverGeneralizesAnUnclearBuildingScope() {
        for (String reference : List.of("二号楼", "２号楼", "十一栋", "西区楼栋", "2至4号楼", "二、四号楼", "2号楼及其他楼栋")) {
            var body = reference + "请到南门办理。";
            var base = fields("id", 1, "version", 1, "title", "公告", "paragraphs", paragraphs(body), "rules", List.of());
            var fix = fields("id", 2, "version", 1, "title", "更正", "paragraphs", paragraphs("3号楼改到北门办理。"),
                "rules", List.of(rule("3号楼", "北门", 1, "2026-11-23")));
            var approved = List.of(fields("quote", body, "citations",
                List.of(fields("notice_id", 1, "version", 1, "paragraph", 1, "text", body))));
            var docs = ApprovedGuideRules.enrich(List.of(base, fix), approved);
            var third = NoticeGuide.build(docs, "overview", "3号楼", "2026-11-22", "");
            assertEquals("pending", NoticeImpact.fieldRow(third, "check_points", "place").get("status"), reference);
            assertFalse(third.get("speech_text").toString().contains("南门"), reference);
            if (List.of("二号楼", "２号楼", "十一栋").contains(reference)) {
                String building = reference.equals("十一栋") ? "11号楼" : "2号楼";
                var scoped = NoticeGuide.build(docs, "overview", building, "2026-11-23", "");
                assertEquals("confirmed", NoticeImpact.fieldRow(scoped, "check_points", "place").get("status"), reference);
                assertTrue(scoped.get("speech_text").toString().contains("南门"), reference);
            }
        }
    }

    private static Map<String, Object> rule(String building, String place, int paragraph, String start) {
        return fields("building", building, "field", "place", "value", place, "paragraph", paragraph, "effective_from", start);
    }

    @Test
    void buildingExcludedInAnotherParagraphCannotInheritMaterials() {
        String material = "请携带身份证原件。";
        var base = fields("id", 1, "version", 1, "paragraphs", paragraphs("本次适用范围不含3号楼。\n" + material),
            "rules", List.of());
        var docs = ApprovedGuideRules.enrich(List.of(base), List.of(approvedPoint(2, material)), List.of("3号楼"));
        assertTrue(rows(docs.get(0), "rules").isEmpty());
    }

    @Test
    void approvedBriefRespectsNegativeAndWholeNoticeBuildingScope() {
        var base = fields("id", 1, "version", 1, "title", "公告", "paragraphs", paragraphs(
            "本次体检仅面向3号楼居民。\n体检时间为上午8:30。\n除3号楼外，其他居民请携带身份证原件。"), "rules", List.of());
        var fix = fields("id", 2, "version", 1, "title", "更正", "paragraphs", paragraphs("3号楼改到北门办理。"),
            "rules", List.of(rule("3号楼", "北门", 1, "2026-11-23")));
        var docs = ApprovedGuideRules.enrich(List.of(base, fix), List.of(
            approvedPoint(2, "体检时间为上午8:30。"), approvedPoint(3, "除3号楼外，其他居民请携带身份证原件。")), List.of("4号楼"));
        var third = NoticeGuide.build(docs, "overview", "3号楼", "2026-11-23", "");
        var fourth = NoticeGuide.build(docs, "overview", "4号楼", "2026-11-23", "");
        assertEquals("pending", NoticeImpact.fieldRow(third, "check_points", "materials").get("status"));
        assertEquals("pending", NoticeImpact.fieldRow(fourth, "check_points", "time").get("status"));
        assertFalse(third.get("speech_text").toString().contains("携带身份证"));
        assertFalse(fourth.get("speech_text").toString().contains("8:30"));
        var singleAudience = fields("id", 1, "version", 1, "title", "公告", "paragraphs",
            paragraphs("本次体检仅面向3号楼居民。\n体检时间为上午8:30。"), "rules", List.of());
        var limited = ApprovedGuideRules.enrich(List.of(singleAudience, fix),
            List.of(approvedPoint(2, "体检时间为上午8:30。")), List.of("4号楼"));
        var eligible = NoticeGuide.build(limited, "overview", "3号楼", "2026-11-23", "");
        var other = NoticeGuide.build(limited, "overview", "4号楼", "2026-11-23", "");
        assertEquals("confirmed", NoticeImpact.fieldRow(eligible, "check_points", "time").get("status"));
        assertEquals("pending", NoticeImpact.fieldRow(other, "check_points", "time").get("status"));
    }

    private static Map<String, Object> approvedPoint(int paragraph, String text) {
        return fields("quote", text, "citations", List.of(fields("notice_id", 1, "version", 1, "paragraph", paragraph, "text", text)));
    }

    @Test
    void sevenParagraphHealthNoticeKeepsCommunityWideApprovedEvidence() throws Exception {
        var mapper = new ObjectMapper();
        var demo = mapper.readTree(new ClassPathResource("demo/health.json").getContentAsByteArray());
        var points = mapper.convertValue(demo.path("points"),
            new com.fasterxml.jackson.core.type.TypeReference<List<Map<String, Object>>>() {});
        var base = fields("id", 6, "version", 2, "title", demo.path("title").asText(),
            "paragraphs", paragraphs(demo.path("body").asText()), "rules", List.of());
        assertEquals(7, rows(base, "paragraphs").size());
        var fix = fields("id", 7, "version", 1, "title", "更正", "paragraphs", paragraphs("3号楼改到北门办理。"),
            "rules", List.of(rule("3号楼", "北门", 1, "2026-12-08")));
        var docs = ApprovedGuideRules.enrich(List.of(base, fix), points, List.of("4号楼"));
        var third = NoticeGuide.build(docs, "overview", "3号楼", "2026-12-08", "");
        var fourth = NoticeGuide.build(docs, "overview", "4号楼", "2026-12-08", "");
        assertEquals("北门", ((Map<?, ?>) NoticeImpact.fieldRow(third, "check_points", "place").get("current")).get("value"));
        assertFalse(third.get("speech_text").toString().contains("东门"));
        assertTrue(fourth.get("speech_text").toString().contains("东门"));
        assertTrue(fourth.get("speech_text").toString().contains("身份证原件"));
        assertTrue(fourth.get("speech_text").toString().contains("体检登记表"));
        assertTrue(fourth.get("speech_text").toString().contains("10:30"));
    }
}
