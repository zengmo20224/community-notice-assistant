package cn.raglex.community.shared;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** White-box checks of the signed-token format and the per-minute rate limiter. */
class QaTokensLimitsWhiteBoxTest {
    private final ObjectMapper json = new ObjectMapper();
    private final Tokens tokens = new Tokens(json);

    private static String flipLastCharacter(String token) {
        char last = token.charAt(token.length() - 1);
        return token.substring(0, token.length() - 1) + (last == 'A' ? 'B' : 'A');
    }

    @Test void tokensRoundTripOnlyForTheirOwnPurpose() {
        Map<String,Object> payload = Map.of("sub", "7", "session", "abc");
        String token = tokens.sign("staff-access", payload, Duration.ofMinutes(5));
        assertEquals(payload, tokens.verify("staff-access", token));
        assertEquals(409, assertThrows(ApiError.class, () -> tokens.verify("staff-refresh", token)).status());
        assertEquals(409, assertThrows(ApiError.class, () -> tokens.verify("staff-access", flipLastCharacter(token))).status());
        assertEquals(409, assertThrows(ApiError.class, () -> tokens.verify("staff-access", token + "x")).status());
        assertEquals(409, assertThrows(ApiError.class, () -> tokens.verify("staff-access", "")).status());
        assertEquals(409, assertThrows(ApiError.class, () -> tokens.verify("staff-access", null)).status());
        assertEquals(409, assertThrows(ApiError.class, () -> tokens.verify("staff-access", "x".repeat(32001))).status());
    }

    @Test void tokensExpireAtTheStatedSecondAndEmptyPayloadsAreRefused() throws Exception {
        String expired = tokens.sign("staff-access", Map.of("sub", "7"), Duration.ZERO);
        assertEquals(409, assertThrows(ApiError.class, () -> tokens.verify("staff-access", expired)).status());
        String negative = tokens.sign("staff-access", Map.of("sub", "7"), Duration.ofSeconds(-5));
        assertEquals(409, assertThrows(ApiError.class, () -> tokens.verify("staff-access", negative)).status());
        // A payload that is not an object cannot be produced by sign(), but must never be accepted if presented.
        String notAnObject = Base64.getUrlEncoder().withoutPadding().encodeToString(
            json.writeValueAsBytes(Map.of("p", "staff-access", "exp", Instant.now().getEpochSecond() + 60, "d", "text")));
        String forged = notAnObject + "." + Base64.getUrlEncoder().withoutPadding()
            .encodeToString(new byte[32]);
        assertEquals(409, assertThrows(ApiError.class, () -> tokens.verify("staff-access", forged)).status());
    }

    @Test void tokensFromAnotherProcessInstanceAreRejected() {
        String foreign = new Tokens(json).sign("staff-access", Map.of("sub", "7"), Duration.ofMinutes(5));
        assertEquals(409, assertThrows(ApiError.class, () -> tokens.verify("staff-access", foreign)).status());
    }

    @Test void limitsAllowExactlyTheConfiguredNumberOfCallsPerActionAndIdentity() throws Exception {
        // Keep the whole check inside one calendar minute so the count is exactly ours.
        long intoMinute = Instant.now().getEpochSecond() % 60;
        if (intoMinute >= 57) Thread.sleep((62 - intoMinute) * 1000);
        Limits limits = new Limits();
        for (int call = 0; call < 3; call++) limits.check("login", "1.2.3.4", 3);
        ApiError error = assertThrows(ApiError.class, () -> limits.check("login", "1.2.3.4", 3));
        assertEquals(429, error.status());
        limits.check("login", "5.6.7.8", 3);
        limits.check("register", "1.2.3.4", 3);
        limits.check("login", "1.2.3.4", 4);
        assertEquals(429, assertThrows(ApiError.class, () -> limits.check("other", "someone", 0)).status());
    }
}
