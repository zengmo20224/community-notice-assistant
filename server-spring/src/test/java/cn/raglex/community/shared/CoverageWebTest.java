package cn.raglex.community.shared;

import org.junit.jupiter.api.Test;
import org.sqlite.SQLiteDataSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class CoverageWebTest {
    @Test
    void healthUsesActualDatabaseAndDeepLinksForwardToSpa() throws Exception {
        var sqlite = new SQLiteDataSource();
        sqlite.setUrl("jdbc:sqlite::memory:");
        var mvc = MockMvcBuilders.standaloneSetup(new WebEntry(sqlite)).build();
        mvc.perform(get("/api/health")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.backend").value("spring-boot"))
                .andExpect(jsonPath("$.data.database").value("SQLite"));
        mvc.perform(get("/staff/users")).andExpect(forwardedUrl("/index.html"));
        mvc.perform(get("/senior")).andExpect(forwardedUrl("/index.html"));
        mvc.perform(get("/senior/notices/6").param("view", "ask")).andExpect(forwardedUrl("/index.html"));
        mvc.perform(get("/notices/6")).andExpect(forwardedUrl("/index.html"));
    }

    @Test
    void errorEnvelopeOmitsParserAndDatabaseExceptionMessages() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new Requests()).setControllerAdvice(new WebErrors()).build();
        mvc.perform(get("/probe/typed/not-a-number")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
        mvc.perform(get("/probe/busy")).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value("暂时无法读写公告，请稍后重试"));
        mvc.perform(get("/probe/oversized")).andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.message").value("上传内容过大"));
    }

    @RestController
    static class Requests {
        @GetMapping("/probe/typed/{id}") long typed(@PathVariable long id) { return id; }
        @GetMapping("/probe/busy") void busy() { throw new DataAccessResourceFailureException("fixture internal error"); }
        @GetMapping("/probe/oversized") void oversized() { throw new MaxUploadSizeExceededException(1024); }
    }
}
