package cn.raglex.community.contacts;

import cn.raglex.community.shared.ApiError;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** White-box checks of how building names typed by residents are normalised. */
class QaBuildingWhiteBoxTest {
    @Test void aBareNumberBecomesABuildingName() {
        assertEquals("3号楼", ResidentContacts.normalizeBuilding("3"));
        assertEquals("3号楼", ResidentContacts.normalizeBuilding("3号楼"));
        assertEquals("12号楼", ResidentContacts.normalizeBuilding(" 12号楼 "));
        assertEquals("9999号楼", ResidentContacts.normalizeBuilding("9999"));
        assertEquals("", ResidentContacts.normalizeBuilding(""), "an empty building simply means not filled in");
    }

    @Test void anythingElseIsAskedAgain() {
        for (String bad : new String[] {"0", "03", "abc", "3栋", "10000", "3号楼A座", "三号楼", "-3", "12 号楼"}) {
            ApiError error = assertThrows(ApiError.class, () -> ResidentContacts.normalizeBuilding(bad), bad);
            assertEquals(400, error.status(), bad);
        }
    }
}
