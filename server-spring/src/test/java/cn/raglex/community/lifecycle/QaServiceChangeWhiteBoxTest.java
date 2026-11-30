package cn.raglex.community.lifecycle;

import cn.raglex.community.shared.ApiError;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** White-box checks of how a service-status change is parsed and how strictly its evidence is checked. */
class QaServiceChangeWhiteBoxTest {
    private static final String PAUSE = "3号楼便民卡办理自2026年11月28日起暂停，后续安排另行通知。";

    private static Map<String,Object> body(String status, String from) {
        var body = new HashMap<String,Object>();
        body.put("status", status);
        body.put("effective_from", from);
        body.put("source_notice_id", 7);
        body.put("source_version", 1);
        body.put("paragraph", 1);
        body.put("item", "便民卡");
        body.put("building", "3号楼");
        return body;
    }

    private static int status(Runnable action) {
        return assertThrows(ApiError.class, action::run).status();
    }

    @Test void aPauseIsParsedWithItsScope() {
        var change = ServiceChange.parse(body("paused", "2026-11-28"));
        assertEquals("paused", change.status());
        assertEquals("3号楼", change.building());
        assertEquals("便民卡", change.item());
        assertEquals("2026-11-28", change.from());
        assertEquals(7L, change.sourceId());
        assertEquals("", change.through());
        assertEquals("", change.rescheduledTo());
        assertEquals("3号楼", ServiceChange.building("3 号楼"), "an inner space is tolerated");
        assertEquals("", ServiceChange.building(""));
    }

    @Test void incompleteOrContradictoryInputIsRejected() {
        assertEquals(400, status(() -> ServiceChange.parse(body("", "2026-11-28"))), "missing status");
        assertEquals(400, status(() -> ServiceChange.parse(body("paused", ""))), "missing date");
        assertEquals(400, status(() -> ServiceChange.parse(body("rescheduled", "2026-11-28"))), "reschedule needs a new date");
        assertEquals(400, status(() -> ServiceChange.parse(Map.of("status", "paused"))), "everything else missing");
        var withNewDate = body("paused", "2026-11-28");
        withNewDate.put("rescheduled_to", "2026-12-02");
        assertEquals(400, status(() -> ServiceChange.parse(withNewDate)), "a new date only belongs to a reschedule");
        var sameDay = body("rescheduled", "2026-11-28");
        sameDay.put("rescheduled_to", "2026-11-28");
        assertEquals(400, status(() -> ServiceChange.parse(sameDay)), "new date must differ");
        var backwards = body("paused", "2026-11-28");
        backwards.put("effective_to", "2026-11-27");
        assertEquals(400, status(() -> ServiceChange.parse(backwards)), "end before start");
        for (String building : new String[] {"", "3栋", "3号楼A座"}) {
            var other = body("paused", "2026-11-28");
            other.put("building", building);
            assertEquals(400, status(() -> ServiceChange.parse(other)), "building " + building);
        }
        var longNumber = body("paused", "2026-11-28");
        longNumber.put("source_notice_id", 7L);
        assertEquals(400, status(() -> ServiceChange.parse(longNumber)), "ids must be plain integers");
        var zero = body("paused", "2026-11-28");
        zero.put("paragraph", 0);
        assertEquals(400, status(() -> ServiceChange.parse(zero)), "paragraph numbers start at 1");
        var noItem = body("paused", "2026-11-28");
        noItem.put("item", " ");
        assertEquals(400, status(() -> ServiceChange.parse(noItem)), "item is required");
        assertEquals(400, status(() -> ServiceChange.parse(body("paused", "2026-13-01"))), "impossible date");
    }

    @Test void evidenceMustStateOneBuildingOneItemOneStatusAndTheDate() {
        var pause = ServiceChange.parse(body("paused", "2026-11-28"));
        assertDoesNotThrow(() -> pause.verifyEvidence(PAUSE, PAUSE));
        assertEquals(422, status(() -> pause.verifyEvidence(PAUSE + " ", PAUSE)), "evidence must equal the paragraph");
        assertEquals(422, status(() -> ServiceChange.parse(body("cancelled", "2026-11-28")).verifyEvidence(PAUSE, PAUSE)),
            "status differs from the text");
        for (String weak : new String[] {
                "3号楼便民卡办理暂停。",
                "3号楼和4号楼便民卡自2026年11月28日起暂停。",
                "3号楼办理自2026年11月28日起暂停。",
                "如果下雨，3号楼便民卡自2026年11月28日起暂停。",
                "3号楼便民卡自2026年11月28日起不暂停。",
                "3号楼便民卡自2026年11月28日起暂停，恢复后重新开放。",
                "3号楼便民卡原定2026年11月29日的办理暂停。"}) {
            assertEquals(422, status(() -> pause.verifyEvidence(weak, weak)), weak);
        }
    }

    @Test void aRescheduleMustNameItsNewDate() {
        var rescheduled = body("rescheduled", "2026-11-28");
        rescheduled.put("rescheduled_to", "2026-12-02");
        var change = ServiceChange.parse(rescheduled);
        assertEquals("2026-12-02", change.rescheduledTo());
        String supported = "3号楼便民卡原定2026年11月28日的办理改期至2026年12月2日。";
        assertDoesNotThrow(() -> change.verifyEvidence(supported, supported));
        String unsupported = "3号楼便民卡原定2026年11月28日的办理改期至2026年12月3日。";
        assertEquals(422, status(() -> change.verifyEvidence(unsupported, unsupported)));
    }
}
