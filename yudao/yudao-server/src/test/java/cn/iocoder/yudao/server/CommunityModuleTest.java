package cn.iocoder.yudao.server;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Verifies that the upstream server entry point loads the community module. */
@SpringBootTest(classes = YudaoServerApplication.class, properties = {
    "spring.datasource.url=jdbc:sqlite:file:yudao-community-smoke?mode=memory&cache=shared&foreign_keys=on&transaction_mode=IMMEDIATE",
    "spring.datasource.driver-class-name=org.sqlite.JDBC",
    "spring.datasource.username=",
    "spring.datasource.password=",
    "spring.datasource.hikari.maximum-pool-size=1",
    "spring.datasource.hikari.transaction-isolation=TRANSACTION_SERIALIZABLE",
    "spring.sql.init.mode=always",
    "spring.sql.init.schema-locations=classpath:db/schema.sql",
    "DEEPSEEK_API_KEY=",
    "TENCENTCLOUD_SECRET_ID=",
    "TENCENTCLOUD_SECRET_KEY="
})
@AutoConfigureMockMvc
class CommunityModuleTest {
    @Autowired MockMvc mvc;

    @Test
    void exposesCommunityHttpEndpointsFromYudaoServer() throws Exception {
        mvc.perform(get("/api/health"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("ok"));
        mvc.perform(get("/api/notices"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data").isArray());
        mvc.perform(get("/api/staff/notices")).andExpect(status().isUnauthorized());
    }
}

