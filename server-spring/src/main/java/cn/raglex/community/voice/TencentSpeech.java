package cn.raglex.community.voice;

import cn.raglex.community.shared.ApiError;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
class TencentSpeech {
    private static final String CONTENT_TYPE = "application/json; charset=utf-8";
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private final ObjectMapper json;
    private final VoiceQuota quota;
    private final String identity;
    private final String secret;
    private final String token;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(TIMEOUT)
            .followRedirects(HttpClient.Redirect.NEVER).build();

    TencentSpeech(ObjectMapper json, VoiceQuota quota,
                  @Value("${TENCENTCLOUD_SECRET_ID:}") String identity,
                  @Value("${TENCENTCLOUD_SECRET_KEY:}") String secret,
                  @Value("${TENCENTCLOUD_TOKEN:}") String token) {
        this.json = json;
        this.quota = quota;
        this.identity = identity.strip();
        this.secret = secret.strip();
        this.token = token.strip();
    }

    String recognize(byte[] audio) {
        String format = "mp3";
        if (WavRecording.riff(audio)) {
            WavRecording.pcm(audio);
            format = "wav";
        }
        JsonNode result = call("asr", "2019-06-14", "SentenceRecognition", Map.of(
                "EngSerViceType", "16k_zh", "SourceType", 1, "VoiceFormat", format,
                "Data", Base64.getEncoder().encodeToString(audio), "DataLen", audio.length), 1).path("Result");
        if (!result.isTextual()) {
            throw unavailable();
        }
        String text = result.asText().strip();
        if (text.isEmpty()) {
            throw new ApiError(422, "没有识别到清晰的语音，请重录或使用文字");
        }
        return text;
    }

    String speak(String text) {
        String audio = call("tts", "2019-08-23", "TextToVoice", Map.of(
                "Text", text, "SessionId", UUID.randomUUID().toString().replace("-", ""),
                "VoiceType", 1001, "SampleRate", 16000, "Codec", "mp3"),
                text.codePointCount(0, text.length())).path("Audio").asText();
        if (!validAudio(audio)) {
            throw unavailable();
        }
        return audio;
    }

    private JsonNode call(String service, String version, String action, Map<String, Object> payload, int units) {
        if (identity.isEmpty() || secret.isEmpty()) {
            throw new ApiError(503, "语音服务尚未配置，请使用文字提问");
        }
        try {
            String body = json.writeValueAsString(payload);
            String host = service + ".tencentcloudapi.com";
            Instant time = Instant.now();
            var builder = HttpRequest.newBuilder(URI.create("https://" + host + "/")).timeout(TIMEOUT)
                    .header("Content-Type", CONTENT_TYPE).header("X-TC-Action", action)
                    .header("X-TC-Version", version).header("X-TC-Timestamp", Long.toString(time.getEpochSecond()))
                    .header("Authorization", authorization(service, host, action, body, time))
                    .POST(HttpRequest.BodyPublishers.ofString(body));
            if (!token.isEmpty()) {
                builder.header("X-TC-Token", token);
            }
            HttpRequest request = builder.build();
            quota.reserve(identity, service, units);
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw unavailable();
            }
            JsonNode result = json.readTree(response.body()).path("Response");
            if (!result.isObject() || result.has("Error")) {
                throw unavailable();
            }
            return result;
        } catch (IOException | GeneralSecurityException | IllegalArgumentException error) {
            throw unavailable();
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            throw unavailable();
        }
    }

    private String authorization(String service, String host, String action, String body, Instant now)
            throws GeneralSecurityException {
        String signed = "content-type;host;x-tc-action";
        String headers = "content-type:" + CONTENT_TYPE + "\nhost:" + host
                + "\nx-tc-action:" + action.toLowerCase(Locale.ROOT) + "\n";
        String canonical = "POST\n/\n\n" + headers + "\n" + signed + "\n" + VoiceQuota.digest(body);
        String date = now.atOffset(ZoneOffset.UTC).toLocalDate().toString();
        String scope = date + "/" + service + "/tc3_request";
        String prefix = "TC3-HMAC-SHA256";
        String toSign = prefix + "\n" + now.getEpochSecond() + "\n" + scope + "\n" + VoiceQuota.digest(canonical);
        byte[] dateKey = mac(("TC3" + secret).getBytes(StandardCharsets.UTF_8), date);
        byte[] serviceKey = mac(dateKey, service);
        byte[] signingKey = mac(serviceKey, "tc3_request");
        String signature = HexFormat.of().formatHex(mac(signingKey, toSign));
        return prefix + " Credential=" + identity + "/" + scope + ", SignedHeaders=" + signed
                + ", Signature=" + signature;
    }

    private static byte[] mac(byte[] key, String text) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
    }

    static boolean validAudio(String value) {
        try {
            return value != null && !value.isEmpty() && Base64.getDecoder().decode(value).length > 0;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private static ApiError unavailable() {
        return new ApiError(502, "语音服务暂时不可用，请稍后重试或使用文字");
    }
}
