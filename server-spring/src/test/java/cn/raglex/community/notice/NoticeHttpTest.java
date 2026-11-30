package cn.raglex.community.notice;

import cn.raglex.community.auth.StaffAuth;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static cn.raglex.community.notice.NoticeRules.fields;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"spring.sql.init.mode=always", "DEEPSEEK_API_KEY=", "TENCENTCLOUD_SECRET_ID=", "TENCENTCLOUD_SECRET_KEY="})
@AutoConfigureMockMvc
class NoticeHttpTest {
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        String mysql = System.getenv("RAGLEX_NOTICE_TEST_MYSQL_URL");
        if (mysql != null && !mysql.isBlank()) {
            if (!mysql.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/raglex_demo_[a-f0-9]{32}\\?.+")) {
                throw new IllegalArgumentException("MySQL 测试须连接新建的本机隔离演示库");
            }
            registry.add("spring.datasource.url", () -> mysql);
            registry.add("spring.datasource.username", () -> System.getenv("COMMUNITY_DB_USER"));
            registry.add("spring.datasource.password", () -> System.getenv("COMMUNITY_DB_PASSWORD"));
            registry.add("spring.datasource.driver-class-name", () -> "com.mysql.cj.jdbc.Driver");
            registry.add("spring.datasource.hikari.transaction-isolation", () -> "TRANSACTION_REPEATABLE_READ");
            registry.add("spring.sql.init.schema-locations", () -> "classpath:db/mysql.sql");
            return;
        }
        String name = "notice-test-" + UUID.randomUUID();
        registry.add("spring.datasource.url", () -> "jdbc:sqlite:file:" + name
            + "?mode=memory&cache=shared&foreign_keys=on&busy_timeout=10000&transaction_mode=IMMEDIATE");
        registry.add("spring.datasource.driver-class-name", () -> "org.sqlite.JDBC");
        registry.add("spring.datasource.username", () -> "");
        registry.add("spring.datasource.password", () -> "");
        registry.add("spring.datasource.hikari.transaction-isolation", () -> "TRANSACTION_SERIALIZABLE");
        registry.add("spring.sql.init.schema-locations", () -> "classpath:db/schema.sql");
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "1");
    }

    @org.springframework.boot.test.web.server.LocalServerPort int port;
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;

    private JsonNode liveGet(String path,String auth,Map<String,String> query) throws Exception {
        var uri=org.springframework.web.util.UriComponentsBuilder.fromUriString("http://127.0.0.1:"+port+path);
        query.forEach(uri::queryParam);
        var request=java.net.http.HttpRequest.newBuilder(uri.build().encode().toUri()).header("Authorization",auth).GET().build();
        var response=java.net.http.HttpClient.newHttpClient().send(request,java.net.http.HttpResponse.BodyHandlers.ofString());
        assertEquals(200,response.statusCode());
        return json.readTree(response.body()).path("data");
    }

    @Test
    void staffPublishesImportedNoticeAndCorrectsOnlyAffectedBuilding() throws Exception {
        String password = "test-password-123";
        db.update("insert into users(username,email,password_hash,role,is_active) values(?,?,?,'admin',1)",
            "fixture", "fixture@local.invalid", StaffAuth.createPasswordHash(password));
        mvc.perform(get("/api/staff/notices")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/staff;matrix=1/notices")).andExpect(status().isUnauthorized());

        var login = request(post("/api/auth/login"), Map.of("username", "fixture", "password", password), null, 200);
        String auth = "Bearer " + login.path("access_token").asText();
        request(get("/api/auth/profile"), null, auth, 200);
        var upload = new MockMultipartFile("file", "公告.txt", "text/plain",
            "3号楼到A厅办理。\r\n\r\n4号楼到B厅办理。".getBytes(StandardCharsets.UTF_8));
        var imported = request(multipart("/api/staff/notice-imports").file(upload), null, auth, 201);
        assertEquals(2, imported.path("paragraphs").size());
        var form = fields("title", "办理安排", "category", "办事", "body", imported.path("body").asText(),
            "source_file_id", imported.path("id").asInt(), "audience", "居民", "topic", "登记",
            "issuer", "社区居委会", "effective_at", "2026-11-23T09:30",
            "rules", List.of(place("3号楼", "A厅", 1, ""), place("4号楼", "B厅", 2, "")));
        var saved = request(post("/api/staff/notices"), form, auth, 201);
        assertEquals("社区居委会", request(get("/api/staff/notices"), null, auth, 200).get(0).path("issuer").asText());
        String title=saved.path("title").asText();
        var filteredStaff=request(get("/api/staff/notices/page").param("title",title).param("status","0")
            .param("pageNo","1").param("pageSize","1"),null,auth,200);
        assertEquals(1,filteredStaff.path("total").asInt());
        assertEquals(saved.path("id"),filteredStaff.path("list").get(0).path("id"));
        assertEquals(filteredStaff,liveGet("/api/staff/notices/page",auth,Map.of("title",title,"status","0","pageNo","1","pageSize","1")));
        var wrongStatus=request(get("/api/staff/notices/page").param("title",title).param("status","1"),null,auth,200);
        assertEquals(0,wrongStatus.path("total").asInt());
        assertTrue(wrongStatus.path("list").isEmpty());
        var literal=request(get("/api/staff/notices/page").param("title","%"),null,auth,200);
        assertEquals(0,literal.path("total").asInt());
        request(get("/api/staff/notices/page").param("status","4"),null,auth,400);
        String staff = "/api/staff/notices/" + saved.path("id").asInt();
        String resident = "/api/notices/" + saved.path("id").asInt();
        request(get(resident), null, null, 404);
        var summary = request(post(staff + "/summarize"), Map.of("expected_revision", 1), auth, 200);
        assertEquals("model_unconfigured", summary.path("status").asText());
        assertEquals(1, summary.path("revision").asInt());
        var publishBase = request(post(staff + "/publish"), Map.of("expected_revision", 1), auth, 200);
        assertEquals("published", publishBase.path("status").asText());
        var filtered = request(get("/api/notices").param("audience", "居民").param("topic", "登记"), null, null, 200);
        assertEquals(1, filtered.size());
        var detail = request(get(resident), null, null, 200);
        assertEquals(1, detail.path("change_snapshot").path("sources").size());
        assertEquals("2026-11-23T09:30", detail.path("effective_at").asText());
        String signature = detail.path("sources_signature").asText();

        var correctionForm = fields("title", "3号楼地点更正", "category", "办事", "parent_notice_id", saved.path("id").asInt(),
            "parent_version", 1, "body", "3号楼自2026-11-23到C厅办理。",
            "rules", List.of(place("3号楼", "C厅", 1, "2026-11-23")));
        var correction = request(post("/api/staff/notices"), correctionForm, auth, 201);
        String fix = "/api/staff/notices/" + correction.path("id").asInt();
        var revision = Map.of("expected_revision", 1);
        var oldPreview = request(post(fix + "/impact-preview"), revision, auth, 200);
        assertEquals("3号楼", oldPreview.path("affected_buildings").get(0).asText());
        assertEquals(4, oldPreview.path("scenarios").size());
        request(post(fix + "/publish"), revision, auth, 409);

        // A second correction changes the public source set without mutating the original draft.
        var sibling = request(post("/api/staff/notices"), fields("title", "4号楼补充", "category", "办事",
            "parent_notice_id", saved.path("id").asInt(), "body", "4号楼自2026-11-25到D厅办理。",
            "rules", List.of(place("4号楼", "D厅", 1, "2026-11-25"))), auth, 201);
        String siblingStaff = "/api/staff/notices/" + sibling.path("id").asInt();
        var siblingPreview = request(post(siblingStaff + "/impact-preview"), revision, auth, 200);
        request(post(siblingStaff + "/publish"), approval(siblingPreview, 1), auth, 200);
        request(post(fix + "/publish"), approval(oldPreview, 1), auth, 409);
        var preview = request(post(fix + "/impact-preview"), revision, auth, 200);
        request(post(fix + "/publish"), approval(preview, 1), auth, 200);

        var schedule = request(get(resident + "/arrangements").param("date", "2026-11-23").param("building", "4号楼"),
            null, null, 200);
        assertEquals("B厅", schedule.path("rows").get(0).path("value").asText());
        var guide = request(get(resident + "/guide").param("intent", "place").param("building", "3号楼")
            .param("date", "2026-11-23"), null, null, 200);
        assertEquals("C厅", guide.path("rows").get(0).path("value").asText());
        assertFalse(guide.path("speech_token").asText().isEmpty());
        assertEquals("A厅", guide.path("changes").get(0).path("previous").path("value").asText());
        var points = guide.path("check_points");
        assertEquals("pending", points.get(0).path("status").asText());
        assertEquals("changed", points.get(1).path("status").asText());
        assertEquals("3号楼自2026-11-23到C厅办理。", points.get(1).path("current").path("citation").path("text").asText());
        assertFalse(guide.path("speech_text").asText().contains("A厅"));
        assertEquals("pending", preview.path("scenarios").get(0).path("fields").get(0).path("status").asText());
        request(get(resident + "/guide").param("sources_signature", signature), null, null, 409);

        request(post(fix + "/withdraw"), Map.of("expected_revision", 2), auth, 200);
        var after = request(get(resident + "/guide").param("intent", "place").param("building", "3号楼")
            .param("date", "2026-11-23"), null, null, 200);
        assertEquals("A厅", after.path("rows").get(0).path("value").asText());
        request(get("/api/notices/" + correction.path("id").asInt()), null, null, 404);
        assertEquals(3, db.queryForObject("""
            select count(*) from community_senior_briefs where notice_id in (?,?,?)
            """, Integer.class, saved.path("id").asLong(), correction.path("id").asLong(), sibling.path("id").asLong()));
    }

    @Test
    void approvedBriefCarriesThroughCorrectionAndPauseSuppressesOnlyAffectedBuilding() throws Exception {
        String username = "checklist-fixture";
        String password = "test-password-456";
        db.update("insert into users(username,email,password_hash,role,is_active) values(?,?,?,'admin',1)",
            username, "checklist@local.invalid", StaffAuth.createPasswordHash(password));
        String auth = "Bearer " + request(post("/api/auth/login"), Map.of("username", username, "password", password), null, 200)
            .path("access_token").asText();
        var originalText = List.of("体检地点在青禾里社区服务中心一楼大厅，请从东门进入，在入口左侧登记台报到。",
            "请按现场人员指引排队。", "请携带身份证原件和体检登记表。",
            "3号楼体检自2026-11-24起暂停办理。");
        var record = request(post("/api/staff/notices"), fields("title", "体检核对公告", "category", "健康",
            "body", String.join("\n", originalText), "rules", List.of()), auth, 201);
        int base = record.path("id").asInt();
        String staff = "/api/staff/notices/" + base;
        String resident = "/api/notices/" + base;
        var revision = Map.of("expected_revision", 1);
        request(post(staff + "/publish"), revision, auth, 200);
        var approved = java.util.stream.IntStream.range(0, 3).mapToObj(index -> {
            String text = originalText.get(index);
            return fields("quote", text, "text", text, "citations",
                List.of(fields("notice_id", base, "version", 1, "paragraph", index + 1, "text", text)));
        }).toList();
        db.update("update community_senior_briefs set status='approved', points=? where notice_id=? and version=1",
            json.writeValueAsString(approved), base);
        var fix = request(post("/api/staff/notices"), fields("title", "体检入口更正", "category", "健康", "parent_notice_id", base,
            "body", "3号楼自2026-11-23换北门。", "rules", List.of(place("3号楼", "北门", 1, "2026-11-23"))), auth, 201);
        String fixStaff = "/api/staff/notices/" + fix.path("id").asInt();
        var preview = request(post(fixStaff + "/impact-preview"), revision, auth, 200);
        assertTrue(preview.path("scenarios").toString().contains("身份证原件和体检登记表"));
        request(post(fixStaff + "/publish"), approval(preview, 1), auth, 200);
        String day = "2026-11-24";
        var third = request(get(resident + "/guide").param("building", "3号楼").param("date", day), null, null, 200);
        assertEquals("北门", third.path("check_points").get(1).path("current").path("value").asText());
        assertEquals("confirmed", third.path("check_points").get(2).path("status").asText());
        String earlierToken = third.path("speech_token").asText();
        assertFalse(earlierToken.isBlank());
        var chooseBeforePause = request(get(resident + "/guide").param("date", day), null, null, 200);
        assertEquals("select_building", chooseBeforePause.path("status").asText());
        assertTrue(chooseBeforePause.path("rows").isEmpty());
        var fourthBeforePause = request(get(resident + "/guide").param("building", "4号楼").param("date", day), null, null, 200);
        assertTrue(fourthBeforePause.path("speech_text").asText().contains("东门"));

        var event = fields("source_notice_id", base, "source_version", 1, "paragraph", 4, "item", "体检", "building", "3号楼",
            "status", "paused", "effective_from", day, "evidence", originalText.get(3));
        var eventPreview = request(post(staff + "/service-status/preview"), event, auth, 200);
        event.put("preview_token", eventPreview.path("preview_token").asText());
        request(post(staff + "/service-status/publish"), event, auth, 200);
        var blocked = request(get(resident + "/guide").param("building", "3号楼").param("date", day), null, null, 200);
        assertTrue(blocked.path("lifecycle_restricted").asBoolean());
        assertTrue(blocked.path("speech_text").asText().contains("暂停"));
        assertFalse(blocked.toString().contains("北门"));
        assertTrue(request(get(resident + "/arrangements").param("building", "3号楼").param("date", day),
            null, null, 200).path("rows").isEmpty());
        var choose = request(get(resident + "/guide").param("date", day), null, null, 200);
        assertEquals("select_building", choose.path("status").asText());
        assertEquals(List.of("3号楼"), json.convertValue(choose.path("buildings"), List.class));
        var fourth = request(get(resident + "/guide").param("building", "4号楼").param("date", day), null, null, 200);
        assertFalse(fourth.path("lifecycle_restricted").asBoolean());
        assertTrue(fourth.path("speech_text").asText().contains("东门"));
        assertTrue(fourth.path("speech_text").asText().contains("身份证原件和体检登记表"));
        request(post(resident + "/voice/synthesize"), Map.of("speech_token", earlierToken), null, 409);
    }

    @Test
    void residentRegistrationPasswordAndAdministratorStatusAreAuthorizedSeparately() throws Exception {
        String managerPassword = "manager-fixture-123";
        db.update("insert into users(username,email,password_hash,role,is_active) values(?,?,?,'admin',1)",
            "manager", "manager@local.invalid", StaffAuth.createPasswordHash(managerPassword));
        var signup = fields("username", "resident", "email", "resident@local.invalid",
            "full_name", "示例居民", "password", "first-pass-1234");
        var elevated = new java.util.LinkedHashMap<>(signup);
        elevated.put("role", "admin");
        request(post("/api/auth/register"), elevated, null, 400);
        var account = request(post("/api/auth/register"), signup, null, 201);
        assertEquals("user", account.path("role").asText());
        request(post("/api/auth/register"), signup, null, 409);

        var resident = request(post("/api/auth/login"),
            Map.of("username", "resident@local.invalid", "password", signup.get("password")), null, 200);
        String auth = "Bearer " + resident.path("access_token").asText();
        request(get("/api/staff/users"), null, auth, 403);
        request(get("/api/account/profile"), null, null, 401);
        request(get("/api/account/profile"), null, "Bearer " + resident.path("refresh_token").asText(), 401);
        assertEquals(account.path("id").asLong(), request(get("/api/account/profile"), null, auth, 200).path("id").asLong());

        var change = fields("current_password", "wrong", "new_password", "replacement-1234");
        request(post("/api/account/password"), change, auth, 400);
        change.put("current_password", signup.get("password"));
        request(post("/api/account/password"), change, auth, 200);
        request(get("/api/account/profile"), null, auth, 401);
        request(post("/api/auth/login"),
            Map.of("username", "resident", "password", signup.get("password")), null, 401);
        var renewed = request(post("/api/auth/login"),
            Map.of("username", "resident", "password", change.get("new_password")), null, 200);
        String renewedAuth = "Bearer " + renewed.path("access_token").asText();

        var manager = request(post("/api/auth/login"), Map.of("username", "manager", "password", managerPassword), null, 200);
        String managerAuth = "Bearer " + manager.path("access_token").asText();
        var users = request(get("/api/staff/users"), null, managerAuth, 200);
        assertFalse(users.toString().contains("password_hash"));
        request(get("/api/staff/users/page"),null,renewedAuth,403);
        var page1=request(get("/api/staff/users/page").param("pageNo","1").param("pageSize","1"),null,managerAuth,200);
        var page2=request(get("/api/staff/users/page").param("pageNo","2").param("pageSize","1"),null,managerAuth,200);
        assertTrue(page1.path("total").asInt()>=2);
        assertEquals(page1.path("total"),page2.path("total"));
        assertEquals(page1,liveGet("/api/staff/users/page",managerAuth,Map.of("pageNo","1","pageSize","1")));
        assertNotEquals(page1.path("list").get(0).path("id"),page2.path("list").get(0).path("id"));
        assertFalse(page1.toString().contains("password_hash"));
        request(get("/api/staff/users/page").param("pageSize","201"),null,managerAuth,400);
        String userStatus = "/api/staff/users/" + account.path("id").asLong() + "/status";
        request(patch(userStatus), Map.of("is_active", false), renewedAuth, 403);
        request(patch(userStatus), Map.of("is_active", false), managerAuth, 200);
        request(get("/api/account/profile"), null, renewedAuth, 401);
        request(post("/api/auth/login"),
            Map.of("username", "resident", "password", change.get("new_password")), null, 401);
        request(patch(userStatus), Map.of("is_active", true), managerAuth, 200);
        request(get("/api/account/profile"), null, renewedAuth, 401);
        request(post("/api/auth/login"),
            Map.of("username", "resident", "password", change.get("new_password")), null, 200);
        request(patch("/api/staff/users/" + manager.path("user").path("id").asLong() + "/status"),
            Map.of("is_active", false), managerAuth, 403);
    }


    @Test
    void concurrentCorrectionsCannotBothPublishUnderTheSamePreviewedSourceSet() throws Exception {
        String password = "concurrent-fixture-123";
        db.update("insert into users(username,email,password_hash,role,is_active) values(?,?,?,'admin',1)",
            "concurrent", "concurrent@local.invalid", StaffAuth.createPasswordHash(password));
        var login = request(post("/api/auth/login"), Map.of("username", "concurrent", "password", password), null, 200);
        String auth = "Bearer " + login.path("access_token").asText();
        var base = request(post("/api/staff/notices"), fields("title", "冲突检查", "category", "审核",
            "body", "3号楼到甲厅。", "rules", List.of(place("3号楼", "甲厅", 1, ""))), auth, 201);
        int baseId = base.path("id").asInt();
        var revision = Map.of("expected_revision", 1);
        request(post("/api/staff/notices/" + baseId + "/publish"), revision, auth, 200);

        var corrections = new java.util.ArrayList<String>();
        var approvals = new java.util.ArrayList<Map<String, Object>>();
        for (String location : List.of("乙厅", "丙厅")) {
            var correction = request(post("/api/staff/notices"), fields("title", "更正" + location, "category", "审核",
                "parent_notice_id", baseId, "body", "3号楼去" + location + "。",
                "rules", List.of(place("3号楼", location, 1, "2026-11-23"))), auth, 201);
            String path = "/api/staff/notices/" + correction.path("id").asInt();
            corrections.add(path);
            approvals.add(approval(request(post(path + "/impact-preview"), revision, auth, 200), 1));
        }

        var gate = new CyclicBarrier(2);
        var workers = Executors.newFixedThreadPool(2);
        try {
            var first = workers.submit(() -> publishAtGate(gate, corrections.get(0), approvals.get(0), auth));
            var second = workers.submit(() -> publishAtGate(gate, corrections.get(1), approvals.get(1), auth));
            var codes = List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS))
                .stream().sorted().toList();
            assertEquals(List.of(200, 409), codes);
        } finally {
            workers.shutdownNow();
        }
    }

    private int publishAtGate(CyclicBarrier gate, String path, Map<String, Object> data, String auth) throws Exception {
        gate.await(10, TimeUnit.SECONDS);
        return mvc.perform(post(path + "/publish").header("Authorization", auth).contentType("application/json")
            .content(json.writeValueAsBytes(data))).andReturn().getResponse().getStatus();
    }


    private JsonNode request(MockHttpServletRequestBuilder request, Map<String, ?> data, String auth, int expected)
        throws Exception {
        if (auth != null) request.header("Authorization", auth);
        if (data != null) request.contentType("application/json").content(json.writeValueAsBytes(data));
        var result = mvc.perform(request).andExpect(status().is(expected)).andReturn().getResponse();
        return json.readTree(result.getContentAsByteArray()).path("data");
    }

    private static Map<String, Object> approval(JsonNode preview, int revision) {
        return Map.of("expected_revision", revision, "impact_preview_token", preview.path("token").asText());
    }

    private static Map<String, Object> place(String building, String value, int paragraph, String start) {
        return fields("building", building, "field", "place", "value", value, "paragraph", paragraph,
            "effective_from", start);
    }
}

