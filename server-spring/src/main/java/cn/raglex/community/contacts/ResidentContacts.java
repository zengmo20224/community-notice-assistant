package cn.raglex.community.contacts;

import cn.raglex.community.shared.ApiError;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ResidentContacts {
    private static final String ACTIVE = " is_active = true AND role = 'user' ";
    private static final String RESIDENT = """
        SELECT u.id, COALESCE(NULLIF(p.display_name,''), NULLIF(u.real_name,''), u.username) AS resident_name,
            p.senior, p.building, p.callback_phone, p.primary_family_id
        FROM users u LEFT JOIN community_resident_profiles p ON p.user_id = u.id
        WHERE u.is_active = true AND u.role = 'user'
        """;
    private final JdbcTemplate db;

    public ResidentContacts(JdbcTemplate db) {
        this.db = db;
    }

    public record Contact(long userId, String name) {}
    record Profile(long userId, String name, boolean senior, String building, String phone, Long primaryFamilyId) {}
    record Elder(long userId, String name, boolean senior, String building) {}
    record Relation(long userId, String name, boolean confirmed) {}

    public void requireAccess(long actorId, long seniorId) {
        if (actorId == seniorId) {
            profile(actorId);
            return;
        }
        if (!hasLink(seniorId, actorId)) {
            throw new ApiError(403, "该长辈尚未授权您办理");
        }
    }

    public String requireBuilding(long actorId, long seniorId, String supplied) {
        requireAccess(actorId, seniorId);
        String known = building(seniorId);
        if (known.isEmpty()) throw new ApiError(400, "请先在居民资料填写楼栋");
        if (supplied != null && !supplied.isBlank() && !known.equals(normalizeBuilding(supplied))) {
            throw new ApiError(403, "代办楼栋须与居民资料一致");
        }
        return known;
    }

    public boolean isSenior(long userId) { return profile(userId).senior(); }
    public String building(long userId) { return profile(userId).building(); }
    public String phone(long userId) { return profile(userId).phone(); }

    public Contact primary(long seniorId) {
        Profile senior = profile(seniorId);
        Long familyId = senior.primaryFamilyId();
        if (!senior.senior() || familyId == null || !hasLink(seniorId, familyId)) return null;
        return contacts(" AND u.id = ?", familyId).stream().findFirst().orElse(null);
    }

    Map<String, Object> view(long userId) {
        return Map.of("self", profile(userId), "elders", elders(userId),
            "family", relations(userId, true), "sent", relations(userId, false));
    }

    @Transactional
    public void save(long userId, String name, boolean senior, String building, String phone) {
        String normalized = normalizeBuilding(building);
        if (!phone.isEmpty() && !phone.matches("\\+?[0-9][0-9 -]{5,18}[0-9]")) {
            throw new ApiError(400, "请填写有效联系电话，或留空");
        }
        lockResident(userId);
        Profile previous = profile(userId);
        Integer existing = db.queryForObject("SELECT COUNT(*) FROM community_resident_profiles WHERE user_id=?", Integer.class, userId);
        if (existing != null && existing > 0) {
            db.update("""
                UPDATE community_resident_profiles
                SET display_name=?, senior=?, building=?, callback_phone=?, primary_family_id=?
                WHERE user_id=?
                """, name, senior, normalized, phone, senior ? previous.primaryFamilyId() : null, userId);
        } else {
            db.update("""
                INSERT INTO community_resident_profiles (user_id,display_name,senior,building,callback_phone) VALUES (?,?,?,?,?)
                """, userId, name, senior, normalized, phone);
        }
        if (!senior && previous.senior()) db.update("DELETE FROM community_resident_links WHERE senior_id=?", userId);
    }

    @Transactional
    public void invite(long familyId, String account) {
        profile(familyId);
        List<Long> targets = db.query("SELECT id FROM users WHERE" + ACTIVE + "AND username=?",
            (rs,i) -> rs.getLong(1), account);
        // A submitted account name does not establish permission to read any resident data.
        if (targets.isEmpty() || targets.get(0) == familyId) return;
        long seniorId = targets.get(0);
        lockResident(seniorId);
        if (!isSenior(seniorId)) return;
        Integer count = db.queryForObject("SELECT COUNT(*) FROM community_resident_links WHERE senior_id=? AND family_id=?",
            Integer.class, seniorId, familyId);
        if (count != null && count == 0) {
            db.update("INSERT INTO community_resident_links (senior_id,family_id,confirmed) VALUES (?,?,false)", seniorId, familyId);
        }
    }

    @Transactional
    public void respond(long seniorId, long familyId, boolean confirm) {
        lockResident(seniorId);
        if (!isSenior(seniorId)) throw new ApiError(403, "请先开启长辈模式");
        if (!confirm) {
            deleteLink(seniorId, familyId);
            return;
        }
        profile(familyId);
        if (db.update("UPDATE community_resident_links SET confirmed=true WHERE senior_id=? AND family_id=?",
            seniorId, familyId) == 0 && !hasLink(seniorId, familyId)) throw new ApiError(404, "邀请已失效");
    }

    @Transactional
    public void leave(long familyId, long seniorId) {
        profile(familyId);
        if (!hasLink(seniorId, familyId)) return;
        lockResident(seniorId);
        deleteLink(seniorId, familyId);
    }

    @Transactional
    public void setPrimary(long seniorId, Long familyId) {
        lockResident(seniorId);
        if (!isSenior(seniorId)) throw new ApiError(403, "请先开启长辈模式");
        if (familyId != null) {
            profile(familyId);
            if (!hasLink(seniorId, familyId)) throw new ApiError(403, "只能选择已同意的家属");
        }
        db.update("UPDATE community_resident_profiles SET primary_family_id=? WHERE user_id=?", familyId, seniorId);
    }

    private Profile profile(long id) {
        return db.query(RESIDENT + " AND u.id=?", ResidentContacts::readProfile, id).stream().findFirst()
            .orElseThrow(() -> new ApiError(403, "需要启用的居民账号"));
    }

    private static Profile readProfile(ResultSet rs, int row) throws SQLException {
        Number familyId = (Number) rs.getObject("primary_family_id");
        return new Profile(rs.getLong("id"), rs.getString("resident_name"), rs.getBoolean("senior"),
            orEmpty(rs.getString("building")), orEmpty(rs.getString("callback_phone")),
            familyId == null ? null : familyId.longValue());
    }

    private List<Contact> contacts(String filter, Object... args) {
        return db.query(RESIDENT + filter, (rs,i) -> new Contact(rs.getLong("id"), rs.getString("resident_name")), args);
    }

    private List<Elder> elders(long familyId) {
        return db.query(RESIDENT + """
            AND p.senior=true AND EXISTS (SELECT 1 FROM community_resident_links l
                WHERE l.senior_id=u.id AND l.family_id=? AND l.confirmed=true) ORDER BY u.id
            """, (rs,i) -> new Elder(rs.getLong("id"), rs.getString("resident_name"), true, orEmpty(rs.getString("building"))), familyId);
    }

    private List<Relation> relations(long id, boolean received) {
        String side = received ? "l.senior_id=? AND l.family_id" : "l.family_id=? AND l.confirmed=true AND l.senior_id";
        return db.query(RESIDENT.replace("WHERE u.is_active", "JOIN community_resident_links l ON " + side
            + "=u.id WHERE u.is_active").replace("SELECT u.id,", "SELECT l.confirmed, u.id,") + " ORDER BY u.id",
            (rs,i) -> new Relation(rs.getLong("id"), rs.getString("resident_name"), rs.getBoolean("confirmed")), id);
    }

    private boolean hasLink(long seniorId, long familyId) {
        Integer count = db.queryForObject("""
            SELECT COUNT(*) FROM community_resident_links l
            JOIN users u ON u.id=l.family_id
            JOIN users s ON s.id=l.senior_id
            JOIN community_resident_profiles p ON p.user_id=l.senior_id
            WHERE l.senior_id=? AND l.family_id=? AND l.confirmed=true AND p.senior=true
              AND u.is_active=true AND u.role='user' AND s.is_active=true AND s.role='user'
            """, Integer.class, seniorId, familyId);
        return count != null && count > 0;
    }

    /** Hold the resident row lock in the caller's transaction while authorizing a write. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void lockResident(long id) {
        db.update("UPDATE users SET id=id WHERE id=? AND" + ACTIVE, id);
        profile(id);
    }

    private void deleteLink(long seniorId, long familyId) {
        db.update("UPDATE community_resident_profiles SET primary_family_id=NULL WHERE user_id=? AND primary_family_id=?",
            seniorId, familyId);
        db.update("DELETE FROM community_resident_links WHERE senior_id=? AND family_id=?", seniorId, familyId);
    }

    static String normalizeBuilding(String input) {
        if (input.isEmpty()) return "";
        var matcher = java.util.regex.Pattern.compile("([1-9][0-9]{0,3})(?:号楼)?").matcher(input.strip());
        if (!matcher.matches()) throw new ApiError(400, "请填写楼号，例如 3 或 3号楼");
        return matcher.group(1) + "号楼";
    }

    private static String orEmpty(String value) { return value == null ? "" : value; }
}
