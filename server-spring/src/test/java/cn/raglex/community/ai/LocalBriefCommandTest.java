package cn.raglex.community.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LocalBriefCommandTest {
    final ObjectMapper json = new ObjectMapper();
    final SeniorBriefs briefs = mock(SeniorBriefs.class);
    final Map<String,Object> visible = Map.of("version",1,"status","approved","sources_signature","sig");

    @Test void archiveRequiresTheSameApprovedAttempt() throws Exception {
        var row = json.readTree("{\"id\":2,\"version\":1,\"status\":\"approved\",\"sources_signature\":\"sig\",\"attempt\":\"abc\"}");
        when(briefs.payload(2,false)).thenReturn(visible);
        when(briefs.payload(2,true)).thenReturn(Map.of("version",1,"status","approved","attempt","abc"));
        assertTrue(LocalBriefCommand.enqueue(briefs,row));
        verify(briefs).retry(eq(2L),any(),argThat(arg -> arg.path("regenerate").asBoolean() && arg.path("attempt").asText().equals("abc")));
        when(briefs.payload(2,true)).thenReturn(Map.of("version",1,"status","pending_review","attempt","new"));
        assertFalse(LocalBriefCommand.enqueue(briefs,row));
    }

    @Test void skipProtectedOrSupersededBeforeSubmitting() throws Exception {
        var row=json.readTree("{\"id\":2,\"version\":1,\"status\":\"not_generated\",\"sources_signature\":\"sig\"}");
        when(briefs.payload(2,false)).thenReturn(Map.of("version",1,"status","correction_present","sources_signature","sig"));
        assertFalse(LocalBriefCommand.enqueue(briefs,row));
        when(briefs.payload(2,false)).thenReturn(Map.of("version",2,"status","not_generated","sources_signature","new"));
        assertFalse(LocalBriefCommand.enqueue(briefs,row));
        verify(briefs,never()).retry(anyLong(),any(),any());
        when(briefs.payload(2,false)).thenReturn(Map.of("version",1,"status","not_generated","sources_signature","sig"));
        when(briefs.payload(2,true)).thenReturn(Map.of("version",1,"status","not_generated"));
        assertTrue(LocalBriefCommand.enqueue(briefs,row));
        verify(briefs).retry(eq(2L),any(),argThat(arg -> arg.path("only_missing").asBoolean()));
    }
}
