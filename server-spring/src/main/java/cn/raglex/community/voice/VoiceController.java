package cn.raglex.community.voice;

import cn.raglex.community.ai.SpeechEvidence;
import cn.raglex.community.shared.ApiError;
import cn.raglex.community.shared.Limits;
import cn.raglex.community.shared.PublicSources;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;

@RestController
@RequestMapping("/api")
public class VoiceController {
    private final PublicSources sources;
    private final SpeechEvidence evidence;
    private final SpeechAudio audio;
    private final LocalSpeechRecognition recognition;
    private final Limits limits;
    private final ObjectMapper json;

    public VoiceController(PublicSources sources, SpeechEvidence evidence, SpeechAudio audio,
                           LocalSpeechRecognition recognition, Limits limits, ObjectMapper json) {
        this.sources = sources;
        this.evidence = evidence;
        this.audio = audio;
        this.recognition = recognition;
        this.limits = limits;
        this.json = json;
    }

    @PostMapping(path = "/community-questions/voice/transcribe", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> transcribeHomepage(MultipartHttpServletRequest request) {
        limits.check("voice_transcribe", request.getRemoteAddr(), 6);
        return success(recognition.recognize(recording(request)).response());
    }

    @PostMapping(path = "/notices/{noticeId}/voice/transcribe", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> transcribe(@PathVariable long noticeId, MultipartHttpServletRequest request) {
        limits.check("voice_transcribe", request.getRemoteAddr(), 6);
        String version = formField(request, "version", 20);
        String signature = formField(request, "sources_signature", 64);
        requireScope(noticeId, version, signature);
        LocalSpeechRecognition.Result result = recognition.recognize(recording(request));
        requireScope(noticeId, version, signature);
        return success(result.response());
    }

    @PostMapping(path = "/notices/{noticeId}/voice/synthesize", consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> synthesize(@PathVariable long noticeId, HttpServletRequest request) {
        limits.check("voice_synthesize", request.getRemoteAddr(), 18);
        if (request.getContentLengthLong() > 16384) {
            throw new ApiError(413, "朗读请求过大");
        }
        Map<String, Object> data = synthesisBody(request);
        if (!(data.get("speech_token") instanceof String token) || token.isBlank() || token.length() > 15000) {
            throw new ApiError(400, "朗读凭证无效，请重新提问");
        }
        Object partValue = data.getOrDefault("part", 0);
        if (!(partValue instanceof Integer position) || position < 0) {
            throw invalidPart();
        }
        String validated = evidence.validate(noticeId, token);
        List<String> parts = SpeechAudio.parts(validated);
        if (position >= parts.size()) {
            throw invalidPart();
        }
        boolean approvedBrief = evidence.isApprovedBrief(token);
        String encoded;
        try {
            encoded = audio.render(parts.get(position), approvedBrief);
        } catch (ApiError unavailable) {
            if (position != 0 || !Boolean.TRUE.equals(data.get("allow_device_fallback"))
                    || !List.of(429, 502, 503).contains(unavailable.status())) {
                throw unavailable;
            }
            requireSameSpeech(noticeId, token, validated);
            return success(Map.of("device_text", validated));
        }
        requireSameSpeech(noticeId, token, validated);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("audio_base64", encoded);
        result.put("content_type", "audio/mpeg");
        result.put("next_part", position + 1 < parts.size() ? position + 1 : null);
        return success(result);
    }

    private void requireSameSpeech(long noticeId, String token, String validated) {
        if (!validated.equals(evidence.validate(noticeId, token))) {
            throw new ApiError(409, "朗读内容已更新，请刷新后重试");
        }
    }

    private Map<String, Object> synthesisBody(HttpServletRequest request) {
        try {
            byte[] body = request.getInputStream().readNBytes(16385);
            if (body.length > 16384) {
                throw new ApiError(413, "朗读请求过大");
            }
            Map<String, Object> data = json.readerFor(new TypeReference<Map<String, Object>>() {})
                    .with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readValue(body);
            if (data != null) {
                return data;
            }
        } catch (IOException invalid) {
            throw new ApiError(400, "请提交 JSON 对象");
        }
        throw new ApiError(400, "请提交 JSON 对象");
    }

    private byte[] recording(MultipartHttpServletRequest request) {
        List<MultipartFile> clips = request.getFiles("audio");
        if (clips.size() != 1 || request.getMultiFileMap().size() != 1) {
            throw new ApiError(400, "请上传一段 WAV 或 MP3 录音");
        }
        MultipartFile clip = clips.get(0);
        return WavRecording.namedWav(clip.getOriginalFilename()) ? WavRecording.read(clip) : Mp3Recording.read(clip);
    }

    private String formField(MultipartHttpServletRequest request, String field, int length) {
        String[] values = request.getParameterValues(field);
        if (values == null || values.length != 1 || values[0].strip().isEmpty() || values[0].strip().length() > length) {
            throw new ApiError(400, "请核对公告版本和来源版本");
        }
        return values[0].strip();
    }

    private void requireScope(long noticeId, String version, String signature) {
        Map<String, Object> notice = sources.notice(noticeId);
        if (!version.equals(String.valueOf(notice.get("version"))) ||
                !signature.equals(notice.get("sources_signature"))) {
            throw new ApiError(409, "公告或来源已更新，请刷新后重新录音");
        }
    }

    private Map<String, Object> success(Object value) {
        return Map.of("success", true, "data", value);
    }

    private ApiError invalidPart() {
        return new ApiError(400, "朗读段落无效");
    }
}
