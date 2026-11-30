package cn.raglex.community.clarify;

import cn.raglex.community.shared.ApiError;
import cn.raglex.community.shared.PublicSources;
import cn.raglex.community.shared.QuestionHistory;
import cn.raglex.community.shared.HistoryRoutes;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.sqlite.SQLiteDataSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import static org.assertj.core.api.Assertions.*;

class ClarificationsTest {
    @Test
    void detectsPersonalDetailsAfterUnicodeNormalization() {
        assertThat(Clarifications.hasPrivateText("手机号：１３８００１３８０００")).isTrue();
        assertThat(Clarifications.hasPrivateText("姓名：【已隐藏】，图书交换能带几本？")).isFalse();
    }

    @Test
    void onlyPublishesReviewedEvidenceAndMakesMergedAliasesUnavailableAfterWithdrawal() throws Exception {
        var sqlite = new SQLiteDataSource();
        sqlite.setUrl("jdbc:sqlite::memory:");
        try (var ds = new SingleConnectionDataSource(sqlite.getConnection(), true)) {
            new ResourceDatabasePopulator(new ClassPathResource("db/schema.sql")).execute(ds);
            var db = new JdbcTemplate(ds);
            db.update("INSERT INTO users(id,username,email,password_hash,role,is_active,created_at) VALUES(1,'admin','a@b','x','admin',1,'now')");
            db.update("INSERT INTO community_notices(id,owner_id,revision,draft_version,published_version,withdrawn) VALUES(1,1,1,1,1,0)");
            db.update("""
                    INSERT INTO community_notice_versions(notice_id,version,title,category,body,summary,explanation,rules,published_at)
                    VALUES(1,1,'图书交换','活动','活动现场接收完好的书籍。','','','[]','2026-11-01')
                    """);
            var json = new ObjectMapper();
            var sources = new PublicSources(db, json);
            var service = new Clarifications(db, sources, json, 8);
            String signature = sources.signature(1);
            var first = submission(signature, "可以带几本书？");
            long id = ((Number) service.submit(1, first).get("id")).longValue();
            assertThat(service.submit(1, first)).containsEntry("id", (int) id);
            long alternate = ((Number) service.submit(1, submission(signature, "带书本数有限制吗？")).get("id")).longValue();
            assertThat(service.published(1)).isEmpty();

            var merged = service.merge(id, Map.of("source_id", alternate, "expected_revision", 1,
                    "source_expected_revision", 1));
            assertThat(((Number) merged.get("merged_count")).longValue()).isEqualTo(1);
            assertThatThrownBy(() -> service.publish(id, 1, Map.of("expected_revision", 2)))
                    .isInstanceOf(ApiError.class);
            assertThatThrownBy(() -> service.draft(id, draft("没有对应的原文")))
                    .isInstanceOf(ApiError.class);
            service.draft(id, draft("接收完好的书籍"));
            assertThat(service.published(1)).isEmpty();
            service.publish(id, 1, Map.of("expected_revision", 3));
            assertThat(service.published(1, id)).doesNotContainKeys("question", "request_id", "approved_by");
            assertThat(service.match(1, Map.of(), "带书本数有限制吗")).containsEntry("basis", "staff_clarification");
            assertThat(service.match(1, Map.of("building", "1号楼"), "带书本数有限制吗")).isNull();
            var history = new QuestionHistory(db, json, service);
            var historyRoutes = new HistoryRoutes(history);
            var reply = service.match(1, Map.of(), "带书本数有限制吗");
            history.record(1L, 1, 1, signature, "带书本数有限制吗", "", "", reply);
            var snapshot = history.mine(1).getFirst();
            assertThat(snapshot).containsEntry("clarification_status", "active");
            long recordId = ((Number) snapshot.get("id")).longValue();

            service.withdraw(id, Map.of("expected_revision", 4));
            assertThat(service.match(1, Map.of(), "带书本数有限制吗")).isNull();
            assertThatThrownBy(() -> service.published(1, id)).isInstanceOf(ApiError.class);
            assertThat(history.mine(1).getFirst()).containsEntry("clarification_status", "withdrawn");
            assertThat(historyRoutes.detail(1L, recordId).getBody()).containsEntry("data", history.mine(1).getFirst());
            assertThat(history.mine(1).getFirst()).containsEntry("clarification", snapshot.get("clarification"))
                    .containsEntry("answer", "每人最多带三本完好的书籍。").doesNotContainKey("speech_token");
            assertThatThrownBy(() -> historyRoutes.detail(2L, recordId))
                    .isInstanceOfSatisfying(ApiError.class, error -> assertThat(error.status()).isEqualTo(404));
            var reissue = Map.<String, Object>of("expected_revision", 5);
            assertThatThrownBy(() -> service.reissue(id, Map.of("expected_revision", 4)))
                    .isInstanceOfSatisfying(ApiError.class, error -> assertThat(error.status()).isEqualTo(409));
            var replacement = service.reissue(id, reissue);
            long replacementId = ((Number) replacement.get("id")).longValue();
            assertThat(replacementId).isNotEqualTo(id);
            assertThat(replacement).containsEntry("status", "pending").containsEntry("question", "每人限带几本？")
                    .containsEntry("answer", null).containsEntry("citations", List.of())
                    .containsEntry("disposition", null);
            assertThat(((Number) replacement.get("reissued_from_id")).longValue()).isEqualTo(id);
            assertThat(service.reissue(id, reissue)).containsEntry("id", replacement.get("id"));
            assertThat(service.staffItem(id)).containsEntry("status", "withdrawn");
            assertThat(((Number) service.staffItem(id).get("reissued_to_id")).longValue()).isEqualTo(replacementId);
            assertThat(service.published(1)).isEmpty();
            assertThatThrownBy(() -> service.publish(replacementId, 1, Map.of("expected_revision", 1)))
                    .isInstanceOf(ApiError.class);
            var replacementDraft = new java.util.HashMap<>(draft("接收完好的书籍"));
            replacementDraft.put("expected_revision", 1);
            replacementDraft.put("answer", "每人最多带两本完好的书籍。");
            service.draft(replacementId, replacementDraft);
            assertThat(service.published(1)).isEmpty();
            service.publish(replacementId, 1, Map.of("expected_revision", 2));
            assertThat(service.published(1)).singleElement().satisfies(row ->
                    assertThat(row).containsEntry("id", replacement.get("id")).doesNotContainKeys("reissued_from_id", "question"));
            assertThat(service.match(1, Map.of(), "每人限带几本？"))
                    .containsEntry("answer", "每人最多带两本完好的书籍。");
            assertThat(service.match(1, Map.of(), "带书本数有限制吗")).isNull();
            assertThat(history.mine(1).getFirst()).containsEntry("clarification_status", "withdrawn");

            service.withdraw(replacementId, Map.of("expected_revision", 3));
            assertThat(service.reissue(id, reissue)).containsEntry("status", "withdrawn");
            db.update("UPDATE community_notices SET withdrawn=1 WHERE id=1");
            assertThatThrownBy(() -> service.reissue(replacementId, Map.of("expected_revision", 4)))
                    .isInstanceOfSatisfying(ApiError.class, error -> assertThat(error.status()).isEqualTo(409));
            db.update("DELETE FROM community_clarification_reissues WHERE source_id=?", id);
            db.update("DELETE FROM community_clarification_requests WHERE id=?", id);
            assertThat(history.mine(1).getFirst()).containsEntry("clarification_status", "unavailable")
                    .containsEntry("clarification", snapshot.get("clarification"));
        }
    }

    private Map<String, Object> submission(String signature, String question) {
        return Map.of("request_id", UUID.randomUUID().toString(), "confirmed_redacted", true,
                "version", 1, "sources_signature", signature, "question", question);
    }

    private Map<String, Object> draft(String excerpt) {
        return Map.of("expected_revision", 2, "title", "交换数量说明", "standard_question", "每人限带几本？",
                "answer", "每人最多带三本完好的书籍。",
                "citations", List.of(Map.of("notice_id", 1, "version", 1, "paragraph", 1, "text", excerpt)));
    }
}
