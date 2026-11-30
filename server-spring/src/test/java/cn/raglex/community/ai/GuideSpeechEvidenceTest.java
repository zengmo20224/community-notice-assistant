package cn.raglex.community.ai;

import cn.raglex.community.lifecycle.ServiceLifecycle;
import cn.raglex.community.shared.ApiError;
import cn.raglex.community.shared.PublicSources;
import cn.raglex.community.shared.Tokens;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GuideSpeechEvidenceTest {
    @Test
    void refusesPreviousSpeechAfterStatusUpdateAndAcceptsOnlyCurrentApprovedGuide() {
        var sources = mock(PublicSources.class);
        var lifecycle = mock(ServiceLifecycle.class);
        var evidence = new SpeechEvidence(new Tokens(new ObjectMapper()), sources, null, null);
        evidence.lifecycle(lifecycle, 8);
        when(sources.notice(1)).thenReturn(Map.of("version", 2, "sources_signature", "source"));
        when(lifecycle.lifecycleSignature(1)).thenReturn("");
        var citations = List.of(Map.<String, Object>of("paragraph", 1, "text", "登记已暂停。"));
        String oldGuide = (String) evidence.guideFields(1, 2, "source", "", "到A厅办理", citations).get("speech_token");
        assertTrue(evidence.isApprovedBrief(oldGuide));
        assertEquals("到A厅办理", evidence.validate(1, oldGuide));
        when(lifecycle.lifecycleSignature(1)).thenReturn("paused");
        assertEquals(409, assertThrows(ApiError.class, () -> evidence.validate(1, oldGuide)).status());
        assertTrue(evidence.guideFields(1, 2, "source", "", "到A厅办理", citations).isEmpty());
        String newGuide = (String) evidence.guideFields(1, 2, "source", "paused", "登记已暂停", citations).get("speech_token");
        assertEquals("登记已暂停", evidence.validate(1, newGuide));
    }
}
