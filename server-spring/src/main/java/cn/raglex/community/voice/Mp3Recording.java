package cn.raglex.community.voice;

import cn.raglex.community.shared.ApiError;
import java.io.IOException;
import java.util.Locale;
import java.util.Set;
import org.springframework.web.multipart.MultipartFile;

final class Mp3Recording {
    static final int LIMIT = 2_250_000;
    private static final Set<String> TYPES = Set.of("audio/mpeg", "audio/mp3", "application/octet-stream");
    private static final int[] BITRATES = {0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0};

    private Mp3Recording() {}

    static byte[] read(MultipartFile file) {
        String name = file.getOriginalFilename();
        if (file.getContentType() == null || !TYPES.contains(file.getContentType()) || name == null ||
                !name.toLowerCase(Locale.ROOT).endsWith(".mp3")) {
            throw invalid();
        }
        if (file.getSize() > LIMIT) {
            throw new ApiError(413, "录音文件过大");
        }
        try {
            byte[] audio = file.getBytes();
            validate(audio);
            return audio;
        } catch (IOException error) {
            throw new ApiError(400, "录音无法读取，请重新录制");
        }
    }

    static void validate(byte[] audio) {
        int offset = frameStart(audio);
        int end = audio.length;
        if (end >= 128 && signature(audio, end - 128, 'T', 'A', 'G')) {
            end -= 128;
        }
        int frames = 0;
        while (offset <= end - 4) {
            int size = frameSize(audio, offset);
            if (size == 0) {
                break;
            }
            offset += size;
            frames++;
        }
        if (offset != end || frames == 0) {
            throw invalid();
        }
        if (frames * 576 > 31 * 16000) {
            throw new ApiError(422, "录音超过 30 秒，请重新录制");
        }
    }

    private static int frameStart(byte[] bytes) {
        if (!signature(bytes, 0, 'I', 'D', '3')) {
            return 0;
        }
        if (bytes.length < 10) {
            return bytes.length;
        }
        int tagLength = 0;
        for (int i = 6; i < 10; i++) {
            if (bytes[i] < 0) {
                return bytes.length;
            }
            tagLength = (tagLength << 7) | bytes[i];
        }
        return 10 + tagLength + (bytes[3] == 4 && (bytes[5] & 16) != 0 ? 10 : 0);
    }

    private static boolean signature(byte[] bytes, int index, char a, char b, char c) {
        return index + 3 <= bytes.length && bytes[index] == a && bytes[index + 1] == b && bytes[index + 2] == c;
    }

    private static int frameSize(byte[] bytes, int offset) {
        int rate = bytes[offset + 2] & 0xff;
        int bitrate = BITRATES[rate >>> 4];
        if ((bytes[offset] & 0xff) != 0xff || (bytes[offset + 1] & 0xfe) != 0xf2 ||
                (rate & 0x0c) != 0x08 || (bytes[offset + 3] & 0xc0) != 0xc0 || bitrate == 0) {
            return 0;
        }
        return bitrate * 72000 / 16000 + ((rate >>> 1) & 1);
    }

    private static ApiError invalid() {
        return new ApiError(415, "请上传 16 kHz 单声道 MP3 录音");
    }
}
