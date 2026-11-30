package cn.raglex.community.listening;

import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ListeningOrderTest {
    @Test
    void expiryIsInclusiveAndRegistrationDoesNotClosePlayback() {
        var policy = new ListeningOrder.Policy(true, true, LocalDate.parse("2026-11-18"), LocalDate.parse("2026-11-28"));
        assertTrue(policy.open(LocalDate.parse("2026-11-28")));
        assertFalse(policy.open(LocalDate.parse("2026-11-29")));
    }

    @Test
    void ageWindowKeepsSevenDaysAndRejectsFuturePublications() {
        var now = Instant.parse("2026-11-24T10:00:00Z");
        assertTrue(ListeningOrder.recent("2026-11-17T10:00:00Z", now));
        assertFalse(ListeningOrder.recent("2026-11-17T09:59:59Z", now));
        assertFalse(ListeningOrder.recent("2026-11-24T10:01:00Z", now));
    }

    @Test
    void scopeMatchesUnknownButDoesNotMistakeAnotherBuilding() {
        var scope = java.util.List.of("4号楼");
        assertTrue(ListeningOrder.applies(scope, ""));
        assertTrue(ListeningOrder.applies(scope, "4号楼"));
        assertFalse(ListeningOrder.applies(scope, "3号楼"));
    }
}
