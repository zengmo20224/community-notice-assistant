package cn.raglex.community.clarify;

import cn.raglex.community.shared.Limits;
import cn.raglex.community.shared.PublicSources;
import cn.raglex.community.shared.WebErrors;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class CoverageClarificationTest {
    @Test
    void staffDispositionGatesPublicationAndConflictingClarificationsStaySeparate() throws Exception {
        try (var connection = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            new ResourceDatabasePopulator(new ClassPathResource("db/schema.sql")).populate(connection);
            var db = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            db.update("INSERT INTO users(id,username,email,password_hash,role,is_active,created_at) VALUES(1,'admin','a@b','fixture','admin',1,'now')");
            db.update("INSERT INTO community_notices(id,owner_id,revision,draft_version,published_version,withdrawn) VALUES(1,1,1,1,1,0)");
            db.update("""
                INSERT INTO community_notice_versions(notice_id,version,title,category,body,summary,explanation,rules,published_at)
                VALUES(1,1,'图书交换','活动','活动接收完好书籍。','','','[]','2026-11-01')
                """);
            var json = new ObjectMapper();
            var sources = new PublicSources(db, json);
            var service = new Clarifications(db, sources, json, 8);
            var mvc = MockMvcBuilders.standaloneSetup(new ClarificationController(service,new Limits()))
                    .setControllerAdvice(new WebErrors()).build();
            String signature = sources.signature(1);
            String form = json.writeValueAsString(Map.of("request_id", UUID.randomUUID().toString(), "confirmed_redacted", true,
                    "version", 1, "sources_signature", signature, "question", "带几本？"));
            mvc.perform(post("/api/notices/1/clarification-requests").contentType("application/json").content(form))
                    .andExpect(status().isCreated()).andExpect(jsonPath("$.data.id").value(1));
            String staff = "/api/staff/clarification-requests/1";
            mvc.perform(put(staff+"/draft").contentType("application/json").content(json.writeValueAsString(draft(1,"最多三本。"))))
                    .andExpect(status().isOk());
            mvc.perform(put(staff+"/disposition").requestAttr("staffId",1L).contentType("application/json")
                    .content("{\"expected_revision\":2,\"category\":\"unclear_expression\",\"basis\":\"需要核对\"}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.disposition.category").value("unclear_expression"));
            mvc.perform(post(staff+"/publish").requestAttr("staffId",1L).contentType("application/json")
                    .content("{\"expected_revision\":3}")).andExpect(status().isConflict());
            service.saveDisposition(1,1,Map.of("expected_revision",3,"category","missing_rule","basis","增补数量规则"));
            mvc.perform(post(staff+"/publish").requestAttr("staffId",1L).contentType("application/json")
                    .content("{\"expected_revision\":4}")).andExpect(status().isOk());
            assertThat(service.publish(1,1,Map.of("expected_revision",4))).containsEntry("status","published");

            long next = ((Number)service.submit(1,Map.of("request_id",UUID.randomUUID().toString(),"confirmed_redacted",true,
                    "version",1,"sources_signature",signature,"question","带几本？")).get("id")).longValue();
            service.draft(next,draft(1,"最多五本。"));
            service.publish(next,1,Map.of("expected_revision",2));
            assertThat(service.match(1,Map.of(),"带几本？")).containsEntry("status","clarification_conflict");
            mvc.perform(get("/api/notices/1/clarifications")).andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(2));
            mvc.perform(get("/api/notices/1/clarifications/1")).andExpect(status().isOk()).andExpect(jsonPath("$.data.question").doesNotExist());
            mvc.perform(get("/api/staff/clarification-requests")).andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(2));
            mvc.perform(post(staff+"/withdraw").contentType("application/json").content("{\"expected_revision\":5}"))
                    .andExpect(status().isOk());
            assertThat(service.withdraw(1,Map.of("expected_revision",5))).containsEntry("status","withdrawn");
            assertThat(service.match(1,Map.of(),"带几本？")).containsEntry("answer","最多五本。");
        }
    }

    private Map<String,Object> draft(int revision,String answer) {
        return Map.of("expected_revision",revision,"title","交换数量说明","standard_question","带几本？","answer",answer,
                "citations",List.of(Map.of("notice_id",1,"version",1,"paragraph",1,"text","接收完好书籍")));
    }
}
