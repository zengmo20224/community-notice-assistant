package cn.raglex.community.voice;

import cn.raglex.community.shared.ApiError;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.nio.charset.StandardCharsets;
import org.springframework.web.multipart.MultipartFile;

/** Only the canonical, uncompressed PCM envelope produced by the mini-program is accepted. */
final class WavRecording {
    private static final int HEADER = 44;
    private static final int MAX_PCM = 30 * 16000 * 2;
    private static final Set<String> TYPES = Set.of("audio/wav", "audio/x-wav", "audio/wave", "application/octet-stream");

    private WavRecording() {}

    static boolean namedWav(String name) {
        return name != null && name.toLowerCase(Locale.ROOT).endsWith(".wav");
    }

    static boolean riff(byte[] bytes) { return signature(bytes, 0, "RIFF"); }

    static byte[] read(MultipartFile file) {
        if (!namedWav(file.getOriginalFilename()) || file.getContentType() == null ||
                !TYPES.contains(file.getContentType())) throw invalid();
        if (file.getSize() > Mp3Recording.LIMIT) throw new ApiError(413, "录音文件过大");
        try {
            byte[] wave = file.getBytes();
            pcm(wave);
            return wave;
        } catch (IOException error) {
            throw new ApiError(400, "录音无法读取，请重新录制");
        }
    }

    static byte[] pcm(byte[] wave) {
        if (wave.length <= HEADER || (wave.length & 1) != 0 || !riff(wave)
                || !signature(wave, 8, "WAVEfmt ") || !signature(wave, 36, "data")) throw invalid();
        ByteBuffer header = ByteBuffer.wrap(wave).order(ByteOrder.LITTLE_ENDIAN);
        if (header.getInt(4) != wave.length - 8 || header.getInt(16) != 16 ||
                header.getShort(20) != 1 || header.getShort(22) != 1 ||
                header.getInt(24) != 16000 || header.getInt(28) != 32000 ||
                header.getShort(32) != 2 || header.getShort(34) != 16 ||
                header.getInt(40) != wave.length - HEADER) throw invalid();
        if (wave.length - HEADER > MAX_PCM) throw new ApiError(422, "录音超过 30 秒，请重新录制");
        byte[] pcm = Arrays.copyOfRange(wave, HEADER, wave.length);
        if (!LocalSpeechAudio.hasAudio(pcm)) throw new ApiError(422, "没有识别到清晰的语音，请重录或使用文字");
        return pcm;
    }

    private static boolean signature(byte[] bytes, int offset, String value) {
        byte[] expected = value.getBytes(StandardCharsets.US_ASCII);
        if (offset + expected.length > bytes.length) return false;
        for (int i = 0; i < expected.length; i++) if (bytes[offset + i] != expected[i]) return false;
        return true;
    }

    private static ApiError invalid() {
        return new ApiError(415, "请上传 16 kHz 单声道 16 位 PCM WAV 或 MP3 录音");
    }
}
