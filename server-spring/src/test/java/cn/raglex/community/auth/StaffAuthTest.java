package cn.raglex.community.auth;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StaffAuthTest {
    private static final String PASSWORD = "社区Admin1";
    private static final String SCRYPT = "scrypt:32768:8:1$SaltFixture12$"
        + "bebdd80ebe1fa148e2526f4d50b10defb0c9c1e8e7d21db8148af53d52af00955293c56870c1d85852a04b6909ca61e9587a634b975f341a2b064d5a796c5242";
    private static final String PBKDF2 = "pbkdf2:sha256:600000$SaltFixture12$"
        + "39b8532d77cee540252cb5d3227bf5acfad1af394fcc38ad5788557b1a3dfe3f";

    @Test
    void verifiesExistingScryptAndPbkdf2Encodings() {
        assertTrue(StaffAuth.matches(PASSWORD, SCRYPT));
        assertTrue(StaffAuth.matches(PASSWORD, PBKDF2));
        assertTrue(StaffAuth.matches(PASSWORD, StaffAuth.createPasswordHash(PASSWORD)));
        assertFalse(StaffAuth.matches("wrong", SCRYPT));
        assertFalse(StaffAuth.matches(PASSWORD, ""));
        assertFalse(StaffAuth.matches(PASSWORD, "pbkdf2:sha256:900000000$Salt$" + "01".repeat(32)));
    }
}

