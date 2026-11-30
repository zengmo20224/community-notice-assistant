package cn.raglex.community.voice;

import cn.raglex.community.ai.SeniorBriefs;
import cn.raglex.community.ai.SpeechEvidence;
import cn.raglex.community.clarify.Clarifications;
import cn.raglex.community.shared.Limits;
import cn.raglex.community.shared.PublicSources;
import cn.raglex.community.shared.Tokens;
import cn.raglex.community.shared.WebErrors;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class VoicePlaybackTest {
    @TempDir
    Path temporary;

    @Test
    void servesApprovedCacheButRejectsChangedScopeAndExpiredToken() throws Exception {
        var sqlite = new SQLiteDataSource();
        sqlite.setUrl("jdbc:sqlite::memory:");
        try (var ds = new SingleConnectionDataSource(sqlite.getConnection(), true)) {
            new ResourceDatabasePopulator(new ClassPathResource("db/schema.sql")).execute(ds);
            var db = new JdbcTemplate(ds);
            var json = new ObjectMapper();
            var sources = new PublicSources(db, json);
            var tokens = new Tokens(json);
            var limits = new Limits();
            var briefs = new SeniorBriefs(db, json, sources, tokens, null, limits, null, null);
            var evidence = new SpeechEvidence(tokens, sources, briefs, new Clarifications(db, sources, json, 8));
            var provider = mock(TencentSpeech.class);
            String text = "请在大厅登记。";
            Path cache = temporary.resolve("approved.sqlite3");
            try (var connection = DriverManager.getConnection("jdbc:sqlite:" + cache);
                 var setup = connection.createStatement()) {
                setup.execute("CREATE TABLE clips(digest TEXT UNIQUE,audio TEXT NOT NULL)");
                try (var insert = connection.prepareStatement("INSERT INTO clips VALUES(?,?)")) {
                    insert.setString(1, VoiceQuota.digest("zh-cn-1001-mp3-v1:" + text));
                    insert.setString(2, "SUQz");
                    insert.executeUpdate();
                }
            }
            db.update("INSERT INTO users(id,username,email,password_hash,role,is_active,created_at) VALUES(1,'admin','a@b','x','admin',1,'now')");
            db.update("""
                    INSERT INTO community_notices(id,owner_id,revision,draft_version,published_version,withdrawn,parent_notice_id)
                    VALUES(1,1,1,1,1,0,NULL),(2,1,1,1,1,1,1)
                    """);
            db.update("""
                    INSERT INTO community_notice_versions(notice_id,version,title,category,body,summary,explanation,rules,published_at,parent_version)
                    VALUES(1,1,'登记','活动',?,'','','[]','2026-11-21',NULL),
                          (2,1,'更正','活动','请在门口登记。','','','[]','2026-11-22',1)
                    """, text);
            db.update("""
                    INSERT INTO community_senior_briefs(notice_id,version,status,attempt,points,approved_by)
                    VALUES(1,1,'approved','test-attempt',?,1)
                    """, json.writeValueAsString(java.util.List.of(Map.of("text", text))));
            var mvc = MockMvcBuilders.standaloneSetup(new VoiceController(sources, evidence, new SpeechAudio(provider, cache.toString()), mock(LocalSpeechRecognition.class), limits, json))
                    .setControllerAdvice(new WebErrors()).build();
            var claims = Map.<String, Object>of("notice_id", 1, "version", 1,
                    "sources_signature", sources.signature(1), "brief_attempt", "test-attempt");
            String nonce = tokens.sign("community-verified-speech-v1", claims, Duration.ofMinutes(5));
            String body = json.writeValueAsString(Map.of("speech_token", nonce, "part", 0));
            String endpoint = "/api/notices/1/voice/synthesize";
            mvc.perform(post(endpoint).contentType("application/json").content(body)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.audio_base64").value("SUQz"))
                    .andExpect(jsonPath("$.data.next_part").isEmpty());

            String expired = tokens.sign("community-verified-speech-v1", claims, Duration.ofSeconds(-30));
            mvc.perform(post(endpoint).contentType("application/json")
                    .content(json.writeValueAsString(Map.of("speech_token", expired))))
                    .andExpect(status().isConflict());
            db.update("UPDATE community_notices SET withdrawn=0 WHERE id=2");
            mvc.perform(post(endpoint).contentType("application/json").content(body)).andExpect(status().isConflict());
            verifyNoInteractions(provider);
        }
    }

    @Test
    void policyRequiresExplicitVerificationAndPreservesBothServices() throws Exception {
        Path policy = temporary.resolve("free-voice.json");
        String id = "fixture-account";
        LocalDate today = LocalDate.of(2026, 11, 23);
        String[] tts = {"free-voice", "tts", "--through", "2026-11-24", "--units", "2000", "--verified-free-only"};
        String[] asr = {"free-voice", "asr", "--through", "2026-11-25", "--units", "7", "--verified-free-only"};
        assertThatThrownBy(() -> FreeVoiceCommand.record(java.util.Arrays.copyOf(tts, 6), id, policy, today))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(policy).doesNotExist();
        FreeVoiceCommand.record(tts, id, policy, today);
        FreeVoiceCommand.record(asr, id, policy, today);
        var actual = new ObjectMapper().readTree(policy.toFile());
        assertThat(actual.properties()).extracting(Map.Entry::getKey).containsExactlyInAnyOrderElementsOf(Set.of("account", "asr", "tts"));
        assertThat(actual.path("account").asText()).isEqualTo(VoiceQuota.digest(id));
        assertThat(actual.path("tts").path("units").asInt()).isEqualTo(2000);
        assertThat(actual.path("asr").path("checked").asText()).isEqualTo(today.toString());
    }
}
