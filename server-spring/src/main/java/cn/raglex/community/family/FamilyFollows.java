package cn.raglex.community.family;

import cn.raglex.community.shared.ApiError;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(isolation = Isolation.REPEATABLE_READ)
class FamilyFollows {
    private record Follow(long noticeId, String building, String title, String signature,
                          String revision, String relayedRevision, String relayedAt) {}

    record Entry(long noticeId, String building, String title, String status, String availability,
                 String revision, String relayedAt, Map<String,Object> current,
                 List<Map<String,Object>> upcoming, List<Map<String,Object>> serviceStatuses) {}

    private final JdbcTemplate db;
    private final FamilySnapshot snapshots;

    FamilyFollows(JdbcTemplate db, FamilySnapshot snapshots) {
        this.db = db;
        this.snapshots = snapshots;
    }

    public List<Entry> list(long userId) {
        lockOwner(userId);
        return load(userId).stream().map(follow -> refresh(userId, follow)).toList();
    }

    public Entry follow(long userId, long noticeId, String building) {
        lockOwner(userId);
        var follows = load(userId);
        var previous = follows.stream().filter(entry -> entry.noticeId == noticeId && entry.building.equals(building)).findFirst();
        if (previous.isPresent()) return refresh(userId, previous.get());
        if (follows.size() >= 30) throw new ApiError(409, "已关注 30 项，请先取消不需要的关注");
        if (!snapshots.canFollow(noticeId, building)) throw new ApiError(400, "这条事项未公布适用的楼栋安排，请核对公告");
        var snapshot = snapshots.read(noticeId, building, "");
        String revision = revision();
        db.update("""
            insert into community_family_follows(user_id, notice_id, building, title, signature, revision)
            values (?, ?, ?, ?, ?, ?)
            """, userId, noticeId, building, snapshot.title(), snapshot.signature(), revision);
        return entry(new Follow(noticeId, building, snapshot.title(), snapshot.signature(), revision, null, null), snapshot);
    }

    public Entry acknowledge(long userId, long noticeId, String building, String expected) {
        lockOwner(userId);
        var follow = load(userId).stream().filter(row -> row.noticeId == noticeId && row.building.equals(building))
            .findFirst().orElseThrow(() -> new ApiError(404, "没有找到该关注"));
        var latest = refresh(userId, follow);
        if (!latest.revision.equals(expected)) throw new ApiError(409, "事项已有更新，请查看当前安排后再确认");
        if (latest.status.equals("relayed")) return latest;
        String when = Instant.now().toString();
        db.update("""
            update community_family_follows set relayed_revision=?,relayed_at=?
            where user_id=? and notice_id=? and building=?
            """, expected, when, userId, noticeId, building);
        return new Entry(noticeId, building, latest.title, "relayed", latest.availability,
            latest.revision, when, latest.current, latest.upcoming, latest.serviceStatuses);
    }

    public void remove(long userId, long noticeId, String building) {
        lockOwner(userId);
        db.update("delete from community_family_follows where user_id=? and notice_id=? and building=?", userId, noticeId, building);
    }

    private void lockOwner(long userId) {
        // Serialize writes for each owner's follows, including the first follow and the account limit.
        db.update("update users set id=id where id=?", userId);
    }

    private List<Follow> load(long userId) {
        return db.query("""
            select notice_id, building, title, signature, revision, relayed_revision, relayed_at
            from community_family_follows where user_id=? order by notice_id desc, building
            """, (rs, row) -> new Follow(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getString(5), rs.getString(6), rs.getString(7)), userId);
    }

    private Entry refresh(long userId, Follow follow) {
        var snapshot = snapshots.read(follow.noticeId, follow.building, follow.title);
        String revision = follow.signature.equals(snapshot.signature()) ? follow.revision : revision();
        if (!revision.equals(follow.revision) || !snapshot.title().equals(follow.title)) {
            db.update("""
                update community_family_follows set title=?, signature=?, revision=?
                where user_id=? and notice_id=? and building=?
                """, snapshot.title(), snapshot.signature(), revision, userId, follow.noticeId, follow.building);
        }
        return entry(new Follow(follow.noticeId, follow.building, snapshot.title(), snapshot.signature(), revision,
            follow.relayedRevision, follow.relayedAt), snapshot);
    }

    private static Entry entry(Follow follow, FamilySnapshot.Snapshot snapshot) {
        String status = Objects.equals(follow.revision, follow.relayedRevision) ? "relayed"
            : follow.relayedRevision == null ? "pending" : "relay_again";
        return new Entry(follow.noticeId, follow.building, follow.title, status, snapshot.availability(), follow.revision,
            follow.relayedAt, snapshot.current(), snapshot.upcoming(), snapshot.serviceStatuses());
    }

    private static String revision() {
        return UUID.randomUUID().toString();
    }
}

