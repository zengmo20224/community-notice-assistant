package cn.raglex.community.voice;

import cn.raglex.community.shared.ApiError;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class LocalSpeechRecognitionTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void onlyCompleteHighConfidenceWordsQualify() throws Exception {
        var segment = json.readTree("""
                {"text":"登记 表 丢 了 怎么办", "result":[
                {"word":"登记","conf":0.96,"start":0.2,"end":0.6},
                {"word":"表","conf":0.98,"start":0.6,"end":0.8},
                {"word":"丢","conf":0.95,"start":0.8,"end":1.1},
                {"word":"了","conf":0.99,"start":1.1,"end":1.3},
                {"word":"怎么办","conf":0.99,"start":1.3,"end":2.0}]}
                """);
        var result = LocalSpeechRecognition.assess(List.of(segment), 2.3);
        assertThat(result.text()).isEqualTo("登记表丢了怎么办");
        assertThat(result.autoSubmit()).isTrue();
        ((com.fasterxml.jackson.databind.node.ObjectNode) segment.path("result").get(2)).put("conf", 0.80);
        assertThat(LocalSpeechRecognition.assess(List.of(segment), 2.3).autoSubmit()).isFalse();
        assertThat(LocalSpeechRecognition.assess(List.of(segment), 20).autoSubmit()).isFalse();
        assertThat(LocalSpeechRecognition.assess(List.of(json.readTree("{\"text\":\"不完整结果\"}")), 2).autoSubmit()).isFalse();
    }

    @Test
    void confidentPartialSentenceCannotHideLaterUnrecognizedAudibleClause() throws Exception {
        var segment = json.readTree("""
                {"text":"登记 表 丢 了 怎么办", "result":[
                {"word":"登记","conf":0.99,"start":0.2,"end":0.6},
                {"word":"表","conf":0.99,"start":0.6,"end":0.8},
                {"word":"丢","conf":0.99,"start":0.8,"end":1.1},
                {"word":"了","conf":0.99,"start":1.1,"end":1.3},
                {"word":"怎么办","conf":0.99,"start":1.3,"end":2.0}]}
                """);
        byte[] pcm = new byte[4 * 32000];
        audible(pcm, 0.2, 2.0);
        assertThat(LocalSpeechRecognition.assess(List.of(segment), pcm).autoSubmit()).isTrue();
        audible(pcm, 2.8, 3.6);
        assertThat(LocalSpeechRecognition.assess(List.of(segment), pcm).autoSubmit()).isFalse();
        assertThat(LocalSpeechRecognition.assess(List.of(segment), new byte[4 * 32000]).autoSubmit()).isFalse();
    }

    private void audible(byte[] pcm, double start, double end) {
        for (int i = (int)(start * 16000); i < (int)(end * 16000); i++) {
            short sample = (short) (1000 * Math.sin(i * 0.1));
            pcm[2 * i] = (byte) sample;
            pcm[2 * i + 1] = (byte) (sample >> 8);
        }
    }
    @Test
    void emptyIsNeverAQuestion() throws Exception {
        assertThatThrownBy(() -> LocalSpeechRecognition.assess(List.of(json.readTree("{\"text\":\" \"}")), 2))
                .isInstanceOfSatisfying(ApiError.class, error -> assertThat(error.status()).isEqualTo(422));
    }

    @Test
    void defaultKeepsCloudQuotaFlowButDoesNotInventTrust() {
        var cloud = mock(TencentSpeech.class);
        byte[] bytes = {1, 2, 3};
        when(cloud.recognize(bytes)).thenReturn("去哪办理？");
        var recognizer = new LocalSpeechRecognition(json, cloud, "", "false", "ffmpeg");
        var response = recognizer.recognize(bytes);
        assertThat(response.text()).isEqualTo("去哪办理？");
        assertThat(response.autoSubmit()).isFalse();
        verify(cloud).recognize(bytes);
    }
}
