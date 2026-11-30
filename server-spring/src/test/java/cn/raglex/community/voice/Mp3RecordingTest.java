package cn.raglex.community.voice;

import cn.raglex.community.shared.ApiError;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class Mp3RecordingTest {
    @Test
    void acceptsCompleteFramesButRejectsTruncationAndOverlongAudio() {
        assertThatCode(() -> Mp3Recording.validate(frames(10))).doesNotThrowAnyException();
        assertThatThrownBy(() -> Mp3Recording.validate(new byte[]{-1, -13, 24, -64})).isInstanceOf(ApiError.class);
        assertThatThrownBy(() -> Mp3Recording.validate(frames(900))).isInstanceOf(ApiError.class);
    }

    private byte[] frames(int count) {
        byte[] bytes = new byte[36 * count];
        for (int i = 0; i < bytes.length; i += 36) {
            bytes[i] = (byte) 0xff;
            bytes[i + 1] = (byte) 0xf3;
            bytes[i + 2] = 0x18;
            bytes[i + 3] = (byte) 0xc0;
        }
        return bytes;
    }
}
