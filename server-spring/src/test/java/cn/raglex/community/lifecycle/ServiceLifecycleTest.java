package cn.raglex.community.lifecycle;

import cn.raglex.community.shared.ApiError;
import cn.raglex.community.shared.PublicSources;
import cn.raglex.community.shared.Tokens;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import static org.junit.jupiter.api.Assertions.*;

class ServiceLifecycleTest {
    private ServiceLifecycle lifecycle;
    private JdbcTemplate db;

    @BeforeEach
    void setUp() {
        var ds = new SingleConnectionDataSource("jdbc:sqlite::memory:", true);
        new ResourceDatabasePopulator(new ClassPathResource("db/schema.sql")).execute(ds);
        db = new JdbcTemplate(ds);
        db.update("insert into users(id,username,email,password_hash) values(1,'fixture','fixture@local.invalid','fixture')");
        db.update("insert into community_notices(id,owner_id,revision,draft_version,published_version,withdrawn) values(1,1,1,1,1,0)");
        db.update("""
            insert into community_notice_versions(notice_id,version,title,category,body,summary,explanation,rules,published_at)
              values(1,1,'办理通知','便民',?,'','','[]','2026-12-01')
            """, "3号楼健康登记于2026-12-01正常办理。\n3号楼健康登记于2026-12-02暂停。\n3号楼健康登记于2026-12-03恢复。\n3号楼健康登记于2026-12-03取消。\n4号楼健康登记于2026-12-02正常办理。\n3号楼健康登记于2026-12-04改期至2026-12-08。\n13号楼健康登记于2026-12-02暂停。\n3号楼健康登记于2026-12-02不会暂停。\n3号楼健康登记于2026-12-02暂停，但代办业务除外。");
        var json = new ObjectMapper();
        lifecycle = new ServiceLifecycle(db, new PublicSources(db, json), new Tokens(json), 8);
    }

    @Test
    void previewIsReadOnlyAndCannotPublishStaleOrDifferentSelection() {
        var normal = form("normal", 1, "2026-12-01");
        var pause = form("paused", 2, "2026-12-02");
        var preview = lifecycle.preview(1, normal, 1);
        assertFalse(lifecycle.hasPublishedEvents(1));
        assertThrows(ApiError.class, () -> lifecycle.publish(1, pause, token(preview), 1));
        var stale = lifecycle.preview(1, pause, 1);
        lifecycle.publish(1, normal, token(preview), 1);
        assertThrows(ApiError.class, () -> lifecycle.publish(1, pause, token(stale), 1));
        assertThrows(ApiError.class, () -> lifecycle.preview(1, form("cancelled", 2, "2026-12-02"), 1));
        assertThrows(ApiError.class, () -> lifecycle.preview(1, form("paused", 2, "2026-12-03"), 1));
    }

    @Test
    void rejectsEvidenceThatTrimsAnotherBuildingNegationOrException() {
        for (int paragraph : List.of(7, 8, 9)) {
            var request = new java.util.LinkedHashMap<>(form("paused", paragraph, "2026-12-02"));
            assertThrows(ApiError.class, () -> lifecycle.preview(1, request, 1));
            request.put("evidence", "3号楼健康登记于2026-12-02暂停");
            assertThrows(ApiError.class, () -> lifecycle.preview(1, request, 1));
        }
    }
    @Test
    void scopeFutureConflictAndWithdrawalAreResolvedConservatively() {
        publish(form("normal", 1, "2026-12-01"));
        assertEquals("normal", lifecycle.resolve(1, "", "健康登记", "2026-12-01").get("status"));
        publish(form("paused", 2, "2026-12-02"));
        assertEquals("select_building", lifecycle.resolve(1, "", "健康登记", "2026-12-01").get("status"));
        publish(form("resumed", 3, "2026-12-03"));
        assertEquals("resumed", lifecycle.resolve(1, "3号楼", "健康登记", "2026-12-03").get("status"));
        assertFalse(lifecycle.restrictsGuidance(1, "3号楼", "2026-12-03"));
        var cancelled = publish(form("cancelled", 4, "2026-12-03"));
        var first = lifecycle.resolve(1, "3号楼", "健康登记", "2026-12-01");
        assertEquals("normal", first.get("status"));
        assertEquals(2, ((List<?>) first.get("upcoming")).size());
        assertEquals("paused", lifecycle.resolve(1, "3号楼", "健康登记", "2026-12-02").get("status"));
        assertEquals("conflict", lifecycle.resolve(1, "3号楼", "健康登记", "2026-12-03").get("status"));
        assertEquals("unconfirmed", lifecycle.resolve(1, "4号楼", "健康登记", "2026-12-02").get("status"));
        assertTrue(lifecycle.restrictsGuidance(1, "", "2026-12-02"));
        assertFalse(lifecycle.restrictsGuidance(1, "4号楼", "2026-12-02"));
        lifecycle.withdraw(1, ((Number) cancelled.get("id")).longValue(), 1);
        assertEquals("unconfirmed", lifecycle.resolve(1, "3号楼", "健康登记", "2026-12-03").get("status"));
    }

    @Test
    void rescheduledDateAndExpiryAreBoundToSource() {
        var request = new java.util.LinkedHashMap<>(form("rescheduled", 6, "2026-12-04"));
        request.put("rescheduled_to", "2026-12-08");
        publish(request);
        assertEquals("2026-12-08", lifecycle.resolve(1, "3号楼", "健康登记", "2026-12-04").get("rescheduled_to"));
        db.update("update community_service_events set effective_to='2026-12-05'");
        assertEquals("unconfirmed", lifecycle.resolve(1, "3号楼", "健康登记", "2026-12-06").get("status"));
        db.update("update community_notices set published_version=2");
        db.update("""
            insert into community_notice_versions(notice_id,version,title,category,body,summary,explanation,rules,published_at)
              values(1,2,'办理更新','便民','请咨询','','','[]','2026-12-02')
            """);
        var invalidated = lifecycle.resolve(1, "3号楼", "健康登记", "2026-12-04");
        assertEquals("unconfirmed", invalidated.get("status"));
        assertNull(invalidated.get("citation"));
    }

    private Map<String, Object> publish(Map<String, Object> form) {
        return lifecycle.publish(1, form, token(lifecycle.preview(1, form, 1)), 1);
    }

    private String token(Map<String, Object> preview) {
        return (String) preview.get("preview_token");
    }

    private Map<String, Object> form(String status, int paragraph, String date) {
        return Map.of("source_notice_id", 1, "source_version", 1, "paragraph", paragraph,
            "item", "健康登记", "building", "3号楼", "status", status, "effective_from", date);
    }
}
