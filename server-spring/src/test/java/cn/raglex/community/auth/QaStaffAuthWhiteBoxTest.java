package cn.raglex.community.auth;

import cn.raglex.community.shared.ApiError;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** White-box checks of password hashing, stored-hash verification and the account input rules. */
class QaStaffAuthWhiteBoxTest {
    private static final String PASSWORD = "correct horse battery staple";
    private static String stored;

    @BeforeAll static void hashOnce() {
        stored = StaffAuth.createPasswordHash(PASSWORD);
    }

    private static int status(Runnable action) {
        return assertThrows(ApiError.class, action::run).status();
    }

    @Test void newHashesUseScryptWithARandomSalt() {
        assertTrue(stored.startsWith("scrypt:32768:8:1$"));
        String[] parts = stored.split("\\$");
        assertEquals(16, parts[1].length());
        assertEquals(128, parts[2].length());
        assertNotEquals(StaffAuth.createPasswordHash(PASSWORD), stored, "two hashes of one password differ");
    }

    @Test void theRightPasswordVerifiesAndNothingElseDoes() {
        assertTrue(StaffAuth.matches(PASSWORD, stored));
        assertFalse(StaffAuth.matches(PASSWORD + "x", stored));
        assertFalse(StaffAuth.matches(PASSWORD.substring(1), stored));
        assertFalse(StaffAuth.matches("", stored));
        assertFalse(StaffAuth.matches(PASSWORD.toUpperCase(), stored));
        assertFalse(StaffAuth.matches(PASSWORD, stored.toUpperCase()));
        assertFalse(StaffAuth.matches(PASSWORD, null));
    }

    @Test void hashesFromImportedDataAreStillAccepted() throws Exception {
        byte[] salt = "legacy-salt".getBytes(StandardCharsets.UTF_8);
        byte[] key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(new PBEKeySpec(PASSWORD.toCharArray(), salt, 120_000, 512)).getEncoded();
        String legacy = "pbkdf2:sha256:120000$legacy-salt$" + HexFormat.of().formatHex(key);
        assertTrue(StaffAuth.matches(PASSWORD, legacy));
        assertFalse(StaffAuth.matches("wrong password", legacy));
    }

    @Test void malformedOrExcessiveStoredHashesAreRejectedWithoutThrowing() {
        String hex = "ab".repeat(32);
        for (String bad : List.of(
                "", "x", "a$b$c", "scrypt:32768:8:1$salt$nothex", "scrypt:32768:8:1$salt$abcd",
                "scrypt:999999:8:1$salt$" + hex, "scrypt:32768:99:1$salt$" + hex, "scrypt:32768:8:9$salt$" + hex,
                "scrypt:1:8:1$salt$" + hex, "scrypt:32768:8:1$salt$" + "ab".repeat(200),
                "pbkdf2:sha256:0$salt$" + hex, "pbkdf2:sha256:9999999$salt$" + hex, "pbkdf2:md5:100$salt$" + hex,
                "argon2:1:1$salt$" + hex, "scrypt:32768:8$salt$" + hex)) {
            assertFalse(StaffAuth.matches(PASSWORD, bad), bad);
        }
    }

    @Test void newPasswordsNeedTwelveTo128Characters() {
        assertEquals(400, status(() -> Accounts.password("short-short", true)));
        assertEquals("abcdefghijkl", Accounts.password("abcdefghijkl", true));
        Accounts.password("x".repeat(128), true);
        assertEquals(400, status(() -> Accounts.password("x".repeat(129), true)));
        assertEquals(400, status(() -> Accounts.password(null, true)));
        assertEquals(400, status(() -> Accounts.password(123456789012L, true)));
        assertEquals(400, status(() -> Accounts.password("abc\u0000defghijkl", true)));
        assertEquals("p", Accounts.password("p", false), "existing accounts may have shorter passwords");
        assertEquals(400, status(() -> Accounts.password("", false)));
    }

    @Test void textFieldsAreTrimmedAndBounded() {
        assertEquals("", Accounts.text(Map.of(), "username", "账号", 80));
        assertEquals("abc", Accounts.text(Map.of("username", "  abc  "), "username", "账号", 80));
        assertEquals("x".repeat(80), Accounts.text(Map.of("username", "x".repeat(80)), "username", "账号", 80));
        assertEquals(400, status(() -> Accounts.text(Map.of("username", "x".repeat(81)), "username", "账号", 80)));
        assertEquals(400, status(() -> Accounts.text(Map.of("username", 12), "username", "账号", 80)));
        assertEquals(400, status(() -> Accounts.text(Map.of("username", "a\u0000b"), "username", "账号", 80)));
    }
}
