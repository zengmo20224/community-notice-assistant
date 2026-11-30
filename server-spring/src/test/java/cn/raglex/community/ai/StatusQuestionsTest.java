package cn.raglex.community.ai;
import cn.raglex.community.lifecycle.ServiceLifecycle;
import cn.raglex.community.shared.ApiError;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class StatusQuestionsTest {
    private final ServiceLifecycle lifecycle=mock(ServiceLifecycle.class);
    private final StatusQuestions policy=new StatusQuestions(lifecycle);

    @Test void suspensionReplacesVenueAnswerAndRetainsOfficialSource() {
        var citation=Map.of("notice_id",9,"version",1,"paragraph",3,"text","3号楼暂停，恢复另行通知。");
        when(lifecycle.resolve(6,"3号楼","","2026-12-08")).thenReturn(Map.of(
            "status","paused","message","3号楼今天先别去。","citation",citation));
        var result=policy.override(6,"3号楼今天去哪体检？","","2026-12-08","revision");
        assertEquals("3号楼今天先别去。",result.get("answer"));
        assertEquals(List.of(citation),result.get("citations"));
        assertEquals("service_status",result.get("basis"));
        assertNull(policy.override(6,"去哪？","","2026-12-08",""));
    }
    @Test void namedOtherServiceDoesNotInheritTheOnlySuspension(){
        when(lifecycle.resolve(6,"3号楼","","2026-12-08")).thenReturn(Map.of("status","paused","item","体检",
            "message","3号楼体检暂停","citation",Map.of("paragraph",1)));
        assertEquals("needs_clarification",policy.override(6,"3号楼领卡还能去吗？","","2026-12-08","rev").get("status"));
    }
    @Test void rejectsAmbiguousBuildingAndRechecksRevision() {
        assertEquals("needs_clarification",policy.override(6,"3号楼去哪？","4号楼","2026-12-08","revision").get("status"));
        assertEquals("needs_clarification",policy.override(6,"3号楼和4号楼去哪？","","2026-12-08","revision").get("status"));
        when(lifecycle.lifecycleSignature(6)).thenReturn("new");
        assertThrows(ApiError.class,()->policy.verify(6,"old"));
    }
}
