package cn.raglex.community.voice;

import cn.raglex.community.help.ResidentHelp;
import cn.raglex.community.shared.ApiError;
import cn.raglex.community.shared.Limits;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
class PrivateHelpSpeech {
    private final ResidentHelp help;
    private final TencentSpeech provider;
    private final Limits limits;

    PrivateHelpSpeech(ResidentHelp help, TencentSpeech provider, Limits limits) {
        this.help = help;
        this.provider = provider;
        this.limits = limits;
    }

    @PostMapping("/api/me/help/{id}/speech")
    ResponseEntity<?> speak(@RequestAttribute long userId, @PathVariable String id,
                            @RequestParam(defaultValue = "0") int part) {
        String reply = help.speechText(userId, id);
        var parts = SpeechAudio.parts(reply);
        if (part < 0 || part >= parts.size()) throw new ApiError(400, "朗读段落无效");
        limits.check("private_help_speech", Long.toString(userId), 20);
        String audio = provider.speak(parts.get(part));
        if (!reply.equals(help.speechText(userId, id))) throw new ApiError(409, "答复已更新，请刷新后重新播放");
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("audio_base64", audio);
        data.put("content_type", "audio/mpeg");
        data.put("next_part", part + 1 < parts.size() ? part + 1 : null);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("success", true, "data", data));
    }
}


