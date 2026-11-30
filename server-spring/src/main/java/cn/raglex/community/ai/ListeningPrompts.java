package cn.raglex.community.ai;

import cn.raglex.community.shared.ApiError;
import cn.raglex.community.shared.PublicSources;
import java.util.Map;
import org.springframework.web.bind.annotation.*;
import static cn.raglex.community.ai.Evidence.*;

@RestController
class ListeningPrompts {
    private static final Map<String,String> LINES = Map.of(
        "ended", "这件事已经结束。您可以查看历史通知。",
        "building", "没有听清您问的是哪一栋，请再说一次楼号，也可以点选。",
        "retry", "刚才没有听清，请再说一次您的问题。",
        "choose", "还是没听清。您可以点选屏幕上的选项，也可以请家人或社区帮忙。"
    );
    private final PublicSources sources;
    private final SpeechEvidence speech;

    ListeningPrompts(PublicSources sources, SpeechEvidence speech) {
        this.sources = sources;
        this.speech = speech;
    }

    @GetMapping("/api/notices/{id}/voice/prompt")
    Map<String,Object> prompt(@PathVariable long id, @RequestParam String kind) {
        var message = LINES.get(kind);
        if (message == null) throw new ApiError(400,"没有这个语音提示");
        var doc = sources.notice(id);
        return Map.of("success",true,"data",speech.message(id,(int)number(doc,"version"),string(doc,"sources_signature"),message));
    }
}
