package cn.raglex.community.lifecycle;

import cn.raglex.community.auth.StaffAuth;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:sqlite:file:service-lifecycle-http?mode=memory&cache=shared&foreign_keys=on&transaction_mode=IMMEDIATE",
    "spring.datasource.driver-class-name=org.sqlite.JDBC",
    "spring.datasource.username=", "spring.datasource.password=",
    "spring.datasource.hikari.maximum-pool-size=1",
    "spring.datasource.hikari.transaction-isolation=TRANSACTION_SERIALIZABLE",
    "spring.sql.init.mode=always", "spring.sql.init.schema-locations=classpath:db/schema.sql"
})
@AutoConfigureMockMvc
class ServiceLifecycleHttpTest {
    @DynamicPropertySource
    static void isolatedMysql(DynamicPropertyRegistry registry) {
        String url = System.getenv("RAGLEX_LIFECYCLE_TEST_MYSQL_URL");
        if (url == null || url.isBlank()) return;
        if (!url.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/raglex_demo_[a-f0-9]{32}\\?.+")) {
            throw new IllegalArgumentException("状态测试须连接新建的本机隔离演示库");
        }
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.driver-class-name", () -> "com.mysql.cj.jdbc.Driver");
        registry.add("spring.datasource.username", () -> System.getenv("COMMUNITY_DB_USER"));
        registry.add("spring.datasource.password", () -> System.getenv("COMMUNITY_DB_PASSWORD"));
        registry.add("spring.sql.init.schema-locations", () -> "classpath:db/mysql.sql,classpath:db/family-mysql.sql");
        registry.add("spring.datasource.hikari.transaction-isolation", () -> "TRANSACTION_REPEATABLE_READ");
    }

    @Autowired JdbcTemplate db;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test
    void staffPreviewsPublishedCorrectionAndResidentSeesOnlyScopedEvidence() throws Exception {
        db.update("insert into users(id,username,email,password_hash,role,is_active) values(1,'lifecycle','lifecycle@local.invalid',?,'admin',1)",
            StaffAuth.createPasswordHash("isolated-password-2026"));
        insertNotice(1, null, null, "健康登记办理通知", "请关注开放日期。");
        insertNotice(2, 1, 1, "健康登记暂停安排", "3号楼健康登记自2026年12月2日起暂停。");
        String api = "/api/staff/notices/1/service-status";
        var login = mvc.perform(post("/api/auth/login").contentType("application/json")
                .content(json.writeValueAsString(Map.of("username", "lifecycle", "password", "isolated-password-2026"))))
            .andExpect(status().isOk()).andReturn();
        String auth = "Bearer " + json.readTree(login.getResponse().getContentAsByteArray()).path("data").path("access_token").asText();
        mvc.perform(get(api)).andExpect(status().isUnauthorized());
        mvc.perform(get(api).header("Authorization", auth))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.documents.length()").value(2));

        var body = new LinkedHashMap<String,Object>(Map.of("source_notice_id", 2, "source_version", 1,
            "paragraph", 1, "building", "3号楼", "item", "健康登记", "status", "paused", "effective_from", "2026-12-02"));
        var preview = mvc.perform(post(api + "/preview").header("Authorization", auth)
                .contentType("application/json").content(json.writeValueAsString(body)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.before.status").value("unconfirmed"))
            .andExpect(jsonPath("$.data.after.status").value("paused"))
            .andExpect(jsonPath("$.data.proposed.citation.notice_id").value(2)).andReturn();
        String detail = "/api/notices/1";
        String resident = detail + "/service-status";
        mvc.perform(get(detail)).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.has_service_status").value(false));
        mvc.perform(get(resident).param("building", "3号楼").param("date", "2026-12-02"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("unconfirmed"));
        body.put("preview_token", json.readTree(preview.getResponse().getContentAsByteArray()).path("data").path("preview_token").asText());
        mvc.perform(post(api + "/publish").header("Authorization", auth)
                .contentType("application/json").content(json.writeValueAsString(body)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("paused"));
        mvc.perform(get("/api/notices")).andExpect(status().isOk())
            .andExpect(jsonPath("$.data[1].summary").value("请打开通知，查看适合您楼栋的当前办理安排。"));
        mvc.perform(get(resident).param("building", "3号楼").param("date", "2026-12-01"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.upcoming[0].status").value("paused"));
        mvc.perform(get(resident).param("building", "3号楼").param("date", "2026-12-02"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.citation.paragraph").value(1))
            .andExpect(jsonPath("$.data.citation.notice_id").value(2));
        mvc.perform(get(resident).param("building", "4号楼").param("date", "2026-12-02"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("unconfirmed"));
        mvc.perform(get(detail)).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.has_service_status").value(true));
        mvc.perform(get(detail + "/guide").param("building", "3号楼").param("date", "2026-12-02"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.lifecycle.results[0].status").value("paused"))
            .andExpect(jsonPath("$.data.lifecycle.results[0].citation.notice_id").value(2));
        db.update("update community_notices set withdrawn=1 where id=2");
        mvc.perform(get(detail)).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.corrections.length()").value(0))
            .andExpect(jsonPath("$.data.has_service_status").value(true));
        mvc.perform(get(resident).param("building", "3号楼").param("date", "2026-12-02"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.review_required").value(true))
            .andExpect(jsonPath("$.data.citation").doesNotExist());
    }

    private void insertNotice(int id, Integer parent, Integer parentVersion, String title, String evidence) {
        db.update("""
            insert into community_notices(id,owner_id,revision,draft_version,published_version,withdrawn,parent_notice_id)
              values(?,1,1,1,1,0,?)
            """, id, parent);
        db.update("""
            insert into community_notice_versions(notice_id,version,title,category,body,summary,explanation,rules,published_at,parent_version)
              values(?,1,?,'便民',?,'','','[]','2026-11-22',?)
            """, id, title, evidence, parentVersion);
    }
}
