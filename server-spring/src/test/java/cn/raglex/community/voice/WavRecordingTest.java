package cn.raglex.community.voice;

import cn.raglex.community.shared.ApiError;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class WavRecordingTest {
    static byte[] wave(int samples, short value) {
        ByteBuffer buffer = ByteBuffer.allocate(44 + samples * 2).order(ByteOrder.LITTLE_ENDIAN);
        buffer.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(buffer.capacity() - 8);
        buffer.put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16);
        buffer.putShort((short) 1).putShort((short) 1).putInt(16000).putInt(32000);
        buffer.putShort((short) 2).putShort((short) 16);
        buffer.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(samples * 2);
        for (int i = 0; i < samples; i++) buffer.putShort(value);
        return buffer.array();
    }

    @Test void canonicalWavIsRecognizedWithoutFfmpeg() throws Exception {
        byte[] wav = wave(16000, (short) 200);
        assertThat(WavRecording.read(new MockMultipartFile("audio", "record.wav", "application/octet-stream", wav))).isEqualTo(wav);
        try (var clip = new LocalSpeechAudio("file-not-present-ffmpeg").decode(wav)) {
            assertThat(clip.pcm()).hasSize(32000);
            assertThat(clip.pcm()[0]).isEqualTo((byte) 200);
        }
    }

    @Test void rejectsInconsistentHeadersAndUnsupportedPcm() {
        for (int offset : new int[]{4, 8, 12, 16, 20, 22, 24, 28, 32, 34, 36, 40}) {
            byte[] bad = wave(16000, (short) 200);
            bad[offset] ^= 1;
            assertStatus(415, () -> WavRecording.pcm(bad));
        }
        assertStatus(415, () -> WavRecording.pcm(new byte[44]));
        assertStatus(415, () -> WavRecording.pcm(java.util.Arrays.copyOf(wave(16000, (short) 200), 32045)));
        assertStatus(422, () -> WavRecording.pcm(wave(480001, (short) 200)));
        assertStatus(422, () -> WavRecording.pcm(wave(16000, (short) 0)));
        assertStatus(415, () -> WavRecording.read(new MockMultipartFile("audio", "record.mp3", "audio/wav", wave(16000, (short) 200))));
    }

    @Test void endpointAcceptsOnlyValidWavAndPreservesNoticeScope() throws Exception {
        var provider = org.mockito.Mockito.mock(TencentSpeech.class);
        var sources = org.mockito.Mockito.mock(cn.raglex.community.shared.PublicSources.class);
        var json = new com.fasterxml.jackson.databind.ObjectMapper();
        org.mockito.Mockito.when(sources.notice(6L)).thenReturn(java.util.Map.of("version", 2, "sources_signature", "scope"));
        byte[] wav = wave(16000, (short) 200);
        org.mockito.Mockito.when(provider.recognize(wav)).thenReturn("在哪里办理？");
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(
                new VoiceController(sources, org.mockito.Mockito.mock(cn.raglex.community.ai.SpeechEvidence.class),
                        org.mockito.Mockito.mock(SpeechAudio.class), new LocalSpeechRecognition(json, provider, "", "false", "unused"),
                        new cn.raglex.community.shared.Limits(), json))
                .setControllerAdvice(new cn.raglex.community.shared.WebErrors()).build();
        var clip = new MockMultipartFile("audio", "record.wav", "application/octet-stream", wav);
        String endpoint = "/api/notices/6/voice/transcribe";
        mvc.perform(multipart(endpoint).file(clip).param("version", "2").param("sources_signature", "scope"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.auto_submit").value(false));
        mvc.perform(multipart(endpoint).file(clip).param("version", "2").param("sources_signature", "wrong"))
                .andExpect(status().isConflict());
        mvc.perform(multipart(endpoint).file(new MockMultipartFile("audio", "record.wav", "audio/wav", new byte[44]))
                .param("version", "2").param("sources_signature", "scope")).andExpect(status().isUnsupportedMediaType());
        org.mockito.Mockito.verify(provider).recognize(wav);
        org.mockito.Mockito.verifyNoMoreInteractions(provider);
    }

    @Test @SuppressWarnings("unchecked")
    void tencentSendsWavOnlyAfterValidationAndQuotaReservation() throws Exception {
        var quota = org.mockito.Mockito.mock(VoiceQuota.class);
        var http = org.mockito.Mockito.mock(java.net.http.HttpClient.class);
        var response = (java.net.http.HttpResponse<String>) org.mockito.Mockito.mock(java.net.http.HttpResponse.class);
        var json = new com.fasterxml.jackson.databind.ObjectMapper();
        var provider = new TencentSpeech(json, quota, "fixture", "fixture", "");
        org.springframework.test.util.ReflectionTestUtils.setField(provider, "client", http);
        org.mockito.Mockito.when(http.<String>send(org.mockito.Mockito.any(), org.mockito.Mockito.any())).thenReturn(response);
        org.mockito.Mockito.when(response.statusCode()).thenReturn(200);
        org.mockito.Mockito.when(response.body()).thenReturn("{\"Response\":{\"Result\":\"地点在哪？\"}}");
        byte[] wav = wave(16000, (short) 200);
        assertThat(provider.recognize(wav)).isEqualTo("地点在哪？");
        var request = org.mockito.ArgumentCaptor.forClass(java.net.http.HttpRequest.class);
        var order = org.mockito.Mockito.inOrder(quota, http);
        order.verify(quota).reserve("fixture", "asr", 1);
        order.verify(http).send(request.capture(), org.mockito.Mockito.any());
        var body = new java.io.ByteArrayOutputStream();
        var completed = new java.util.concurrent.CompletableFuture<Void>();
        request.getValue().bodyPublisher().orElseThrow().subscribe(new java.util.concurrent.Flow.Subscriber<ByteBuffer>() {
            public void onSubscribe(java.util.concurrent.Flow.Subscription sub) { sub.request(Long.MAX_VALUE); }
            public void onNext(ByteBuffer item) { byte[] bytes = new byte[item.remaining()]; item.get(bytes); body.writeBytes(bytes); }
            public void onError(Throwable error) { completed.completeExceptionally(error); }
            public void onComplete() { completed.complete(null); }
        });
        completed.get(1, java.util.concurrent.TimeUnit.SECONDS);
        var payload = json.readTree(body.toByteArray());
        assertThat(payload.path("VoiceFormat").asText()).isEqualTo("wav");
        assertThat(payload.path("DataLen").asInt()).isEqualTo(wav.length);
        assertThat(java.util.Base64.getDecoder().decode(payload.path("Data").asText())).isEqualTo(wav);
        byte[] bad = wav.clone();
        bad[40] ^= 1;
        assertStatus(415, () -> provider.recognize(bad));
        org.mockito.Mockito.verifyNoMoreInteractions(quota, http);
    }

    private void assertStatus(int status, org.assertj.core.api.ThrowableAssert.ThrowingCallable operation) {
        assertThatThrownBy(operation).isInstanceOfSatisfying(ApiError.class, error -> assertThat(error.status()).isEqualTo(status));
    }
}
