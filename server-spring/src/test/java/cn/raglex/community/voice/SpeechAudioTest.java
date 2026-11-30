package cn.raglex.community.voice;

import cn.raglex.community.shared.ApiError;
import cn.raglex.community.shared.Limits;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class SpeechAudioTest {
    @TempDir
    Path temporary;

    @Test
    void approvedAudioReadsLegacyCacheWithoutAProviderAndSplitKeepsAllText() throws Exception {
        Path cache = temporary.resolve("approved.sqlite3");
        String text = "请携带身份证。";
        try (var conn = DriverManager.getConnection("jdbc:sqlite:" + cache);
             var schema = conn.createStatement();
             var write = conn.prepareStatement("CREATE TABLE IF NOT EXISTS clips(digest TEXT UNIQUE,audio TEXT NOT NULL)")) {
            write.execute();
            try (var insert = conn.prepareStatement("INSERT INTO clips(digest,audio) VALUES(?,?)")) {
                insert.setString(1, VoiceQuota.digest("zh-cn-1001-mp3-v1:" + text));
                insert.setString(2, "SUQz");
                insert.executeUpdate();
            }
        }
        TencentSpeech provider = mock(TencentSpeech.class);
        assertThat(new SpeechAudio(provider, cache.toString()).render(text, true)).isEqualTo("SUQz");
        verifyNoInteractions(provider);

        String longText = ("中".repeat(85) + "。").repeat(4) + "🙂";
        var parts = SpeechAudio.parts(longText);
        assertThat(parts.get(0)).endsWith("。").hasSize(86);
        assertThat(String.join("", parts)).isEqualTo(longText);
    }

    @Test
    void offlineFallbackCachesOnlyWhenCloudIsUnavailable() {
        TencentSpeech provider = mock(TencentSpeech.class);
        OfflineSpeech offline = mock(OfflineSpeech.class);
        String cache = temporary.resolve("fallback.sqlite3").toString();
        var speech = new SpeechAudio(provider, cache, offline);
        when(provider.speak("你好")).thenThrow(new ApiError(503, "quota"));
        when(offline.speak("你好")).thenReturn("SUQz");
        assertThat(speech.render("你好", false)).isEqualTo("SUQz");
        assertThat(speech.render("你好", false)).isEqualTo("SUQz");
        verify(provider, times(1)).speak("你好");
        verify(offline, times(1)).speak("你好");
        assertThat(Path.of(cache)).doesNotExist();
        when(provider.speak("云端正常")).thenReturn("SUQ0");
        assertThat(speech.render("云端正常", true)).isEqualTo("SUQ0");
        verifyNoMoreInteractions(offline);
        when(provider.speak("invalid")).thenThrow(new ApiError(400, "invalid"));
        assertThatThrownBy(() -> speech.render("invalid", false)).isInstanceOf(ApiError.class);
        verifyNoMoreInteractions(offline);
    }
    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "raglex.offlineVoiceSmoke", matches = "true")
    void installedWindowsVoiceProducesAnMp3() {
        String audio = new OfflineSpeech().speak("你好，社区通知朗读测试。");
        assertThat(java.util.Base64.getDecoder().decode(audio)).hasSizeGreaterThan(256);
    }
    @Test
    void freePackBindsAccountAndDateAndDoesNotResetWhenReread() throws Exception {
        var json = new ObjectMapper();
        Path policy = temporary.resolve("free-voice.json");
        var sqlite = new SQLiteDataSource();
        sqlite.setUrl("jdbc:sqlite:" + temporary.resolve("community.sqlite3"));
        var db = new JdbcTemplate(sqlite);
        db.execute("CREATE TABLE community_voice_usage(day TEXT PRIMARY KEY,calls INTEGER NOT NULL)");
        var quota = new VoiceQuota(db, json, mock(Limits.class), policy.toString(), 10);
        String identity = "fixture-account";
        String today = LocalDate.now(ZoneOffset.ofHours(8)).toString();
        String yesterday = LocalDate.now(ZoneOffset.ofHours(8)).minusDays(1).toString();
        json.writeValue(policy.toFile(), Map.of("account", VoiceQuota.digest(identity),
                "asr", Map.of("through", today, "checked", yesterday, "units", 1)));
        assertThatThrownBy(() -> quota.reserve(identity, "asr", 1))
                .isInstanceOfSatisfying(ApiError.class, error -> assertThat(error.status()).isEqualTo(503));
        assertThat(db.queryForObject("SELECT count(*) FROM community_voice_usage", Integer.class)).isZero();

        var verified = Map.of("account", VoiceQuota.digest(identity),
                "asr", Map.of("through", today, "checked", today, "units", 1));
        json.writeValue(policy.toFile(), verified);
        assertThatThrownBy(() -> quota.reserve("different-account", "asr", 1))
                .isInstanceOfSatisfying(ApiError.class, error -> assertThat(error.status()).isEqualTo(503));
        quota.reserve(identity, "asr", 1);
        json.writeValue(policy.toFile(), verified);
        assertThatThrownBy(() -> quota.reserve(identity, "asr", 1))
                .isInstanceOfSatisfying(ApiError.class, error -> assertThat(error.status()).isEqualTo(429));
    }
}
