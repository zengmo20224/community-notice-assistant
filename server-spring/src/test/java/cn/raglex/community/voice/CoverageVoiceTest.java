package cn.raglex.community.voice;

import cn.raglex.community.ai.SpeechEvidence;
import cn.raglex.community.shared.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.*;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class CoverageVoiceTest {
    @TempDir Path temporary;

    @Test
    @SuppressWarnings("unchecked")
    void providerSignsRequestsAndQuotaPrecedesTransport() throws Exception {
        var quota = mock(VoiceQuota.class);
        var http = mock(HttpClient.class);
        var response = (HttpResponse<String>) mock(HttpResponse.class);
        var provider = new TencentSpeech(new ObjectMapper(), quota, "fixture-account", "fixture-secret", "fixture-token");
        ReflectionTestUtils.setField(provider, "client", http);
        when(http.<String>send(any(), any())).thenReturn(response);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn("{\"Response\":{\"Result\":\"  图书交换在哪办？  \"}}",
                "{\"Response\":{\"Audio\":\"SUQz\"}}", "{\"Response\":{\"Result\":\" \"}}",
                "{\"Response\":{\"Error\":{\"Code\":\"Unavailable\"}}}", "{\"Response\":{\"Audio\":\"???\"}}");
        assertThat(provider.recognize(new byte[]{1,2,3})).isEqualTo("图书交换在哪办？");
        var sequence = inOrder(quota, http);
        sequence.verify(quota).reserve("fixture-account", "asr", 1);
        sequence.verify(http).send(argThat(request ->
                request.uri().getHost().equals("asr.tencentcloudapi.com")
                && request.headers().firstValue("X-TC-Action").orElse("").equals("SentenceRecognition")
                && request.headers().firstValue("X-TC-Token").orElse("").equals("fixture-token")
                && request.headers().firstValue("Authorization").orElse("")
                    .matches("TC3-HMAC-SHA256 Credential=fixture-account/.+/asr/tc3_request, SignedHeaders=content-type;host;x-tc-action, Signature=[a-f0-9]{64}")), any());
        assertThat(provider.speak("书📚")).isEqualTo("SUQz");
        verify(quota).reserve("fixture-account", "tts", 2);
        assertStatus(422, () -> provider.recognize(new byte[]{4}));
        assertStatus(502, () -> provider.recognize(new byte[]{4}));
        assertStatus(502, () -> provider.speak("无效音频"));
        doThrow(new ApiError(429, "已用完")).when(quota).reserve("fixture-account", "asr", 1);
        clearInvocations(http);
        assertStatus(429, () -> provider.recognize(new byte[]{4}));
        verifyNoInteractions(http);
        assertStatus(503, () -> new TencentSpeech(new ObjectMapper(), quota, "", "", "").speak("文字"));
    }

    @Test
    void multipartUsesCurrentScopeAndRejectsChangedOrInvalidRecording() throws Exception {
        var provider = mock(TencentSpeech.class);
        var sources = mock(PublicSources.class);
        when(sources.notice(6L)).thenReturn(Map.of("version", 2, "sources_signature", "scope"));
        var ui = MockMvcBuilders.standaloneSetup(new VoiceController(sources, mock(SpeechEvidence.class),
                new SpeechAudio(provider, temporary.resolve("voice-cache.db").toString()), new LocalSpeechRecognition(new ObjectMapper(), provider, "", "false", "ffmpeg"), new Limits(), new ObjectMapper()))
                .setControllerAdvice(new WebErrors()).build();
        byte[] bytes = new byte[46];
        bytes[0] = 'I'; bytes[1] = 'D'; bytes[2] = '3';
        bytes[10] = (byte) 0xff; bytes[11] = (byte) 0xf3; bytes[12] = 0x18; bytes[13] = (byte) 0xc0;
        var clip = new MockMultipartFile("audio", "fixture.mp3", "audio/mpeg", bytes);
        when(provider.recognize(any())).thenReturn("地点在哪里？");
        String scoped = "/api/notices/6/voice/transcribe";
        ui.perform(multipart(scoped).file(clip).param("version","2").param("sources_signature","scope"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.text").value("地点在哪里？"))
                .andExpect(jsonPath("$.data.auto_submit").value(false));
        ui.perform(multipart(scoped).file(clip).param("version","2").param("sources_signature","outdated"))
                .andExpect(status().isConflict());
        ui.perform(multipart(scoped).file(clip)).andExpect(status().isBadRequest());
        var invalid = new MockMultipartFile("audio", "fixture.wav", "audio/wav", bytes);
        ui.perform(multipart("/api/community-questions/voice/transcribe").file(invalid)).andExpect(status().isUnsupportedMediaType());
        ui.perform(multipart("/api/community-questions/voice/transcribe").file(clip).file(clip)).andExpect(status().isBadRequest());
        verify(provider).recognize(bytes);
    }

    @Test
    void onlyApprovedAudioPersistsAcrossPlayers() {
        var provider = mock(TencentSpeech.class);
        when(provider.speak("核准语音")).thenReturn("SUQz");
        when(provider.speak("答复")).thenReturn("SUQ0");
        var path = temporary.resolve("approved.db").toString();
        var first = new SpeechAudio(provider, path);
        assertThat(first.render("核准语音", true)).isEqualTo("SUQz");
        assertThat(new SpeechAudio(provider, path).render("核准语音", true)).isEqualTo("SUQz");
        assertThat(first.render("答复", false)).isEqualTo("SUQ0");
        assertThat(first.render("答复", false)).isEqualTo("SUQ0");
        assertThat(new SpeechAudio(provider, path).render("答复", false)).isEqualTo("SUQ0");
        verify(provider).speak("核准语音");
        verify(provider, times(2)).speak("答复");
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "RAGLEX_MYSQL_MIGRATION_TEST", matches = "1")
    void dailyBudgetFailsClosedAndDoesNotResetOnRepeat() throws Exception {
        try (var connection = cn.raglex.community.storage.PrimaryDatabase.open()) {
            assertThat(connection.getCatalog()).startsWith("raglex_demo_");
            var db = new org.springframework.jdbc.core.JdbcTemplate(
                    new org.springframework.jdbc.datasource.SingleConnectionDataSource(connection, true));
            db.execute("CREATE TEMPORARY TABLE community_voice_usage(day DATE PRIMARY KEY,calls INTEGER NOT NULL)");
            var json = new ObjectMapper();
            var policy = temporary.resolve("policy.json");
            var today = java.time.LocalDate.now(java.time.ZoneOffset.ofHours(8)).toString();
            json.writeValue(policy.toFile(), Map.of("account",VoiceQuota.digest("fixture"),
                    "tts", Map.of("checked",today,"through",today,"units",3)));
            var limits = new Limits();
            assertStatus(503, () -> new VoiceQuota(db,json,limits,policy.toString(),0).reserve("fixture","tts",1));
            var quota = new VoiceQuota(db,json,limits,policy.toString(),1);
            assertStatus(429, () -> quota.reserve("fixture","tts",4));
            assertThat(db.queryForObject("SELECT COUNT(*) FROM community_voice_usage",Integer.class)).isZero();
            quota.reserve("fixture","tts",1);
            assertStatus(429, () -> quota.reserve("fixture","tts",1));
            assertThat(db.queryForObject("SELECT calls FROM community_voice_usage",Integer.class)).isEqualTo(1);
        }
    }

    @Test
    void deviceFallbackRequiresOptInFirstPartAndCurrentEvidence() throws Exception {
        var evidence = mock(SpeechEvidence.class);
        var audio = mock(SpeechAudio.class);
        String verified = "请在服务大厅办理。".repeat(20);
        when(evidence.validate(6L, "valid")).thenReturn(verified);
        when(audio.render(anyString(), eq(false))).thenThrow(new ApiError(429, "已用完"));
        var mvc = MockMvcBuilders.standaloneSetup(new VoiceController(mock(PublicSources.class), evidence,
                audio, mock(LocalSpeechRecognition.class), new Limits(), new ObjectMapper()))
                .setControllerAdvice(new WebErrors()).build();
        String endpoint = "/api/notices/6/voice/synthesize";
        mvc.perform(post(endpoint).contentType("application/json").content("""
                {"speech_token":"valid","part":0,"allow_device_fallback":true,"device_text":"任意用户输入"}
                """)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.device_text").value(verified))
                .andExpect(jsonPath("$.data.audio_base64").doesNotExist());
        verify(evidence, times(2)).validate(6L, "valid");
        mvc.perform(post(endpoint).contentType("application/json").content("""
                {"speech_token":"valid","part":0}
                """)).andExpect(status().isTooManyRequests());
        mvc.perform(post(endpoint).contentType("application/json").content("""
                {"speech_token":"valid","part":1,"allow_device_fallback":true}
                """)).andExpect(status().isTooManyRequests());
        when(evidence.validate(6L, "changed")).thenReturn(verified).thenThrow(new ApiError(409, "版本已更正"));
        mvc.perform(post(endpoint).contentType("application/json").content("""
                {"speech_token":"changed","part":0,"allow_device_fallback":true}
                """)).andExpect(status().isConflict()).andExpect(jsonPath("$.data.device_text").doesNotExist());
        when(evidence.validate(6L, "withdrawn")).thenThrow(new ApiError(404, "公告已撤销"));
        mvc.perform(post(endpoint).contentType("application/json").content("""
                {"speech_token":"withdrawn","part":0,"allow_device_fallback":true}
                """)).andExpect(status().isNotFound()).andExpect(jsonPath("$.data.device_text").doesNotExist());
    }

    private void assertStatus(int status, org.assertj.core.api.ThrowableAssert.ThrowingCallable operation) {
        assertThatThrownBy(operation).isInstanceOfSatisfying(ApiError.class,
                error -> assertThat(error.status()).isEqualTo(status));
    }
}
