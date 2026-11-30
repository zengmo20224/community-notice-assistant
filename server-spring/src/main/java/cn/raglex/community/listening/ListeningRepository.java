package cn.raglex.community.listening;

import cn.raglex.community.shared.ApiError;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;
import static cn.raglex.community.listening.ListeningOrder.date;

@Repository
class ListeningRepository {
    private final JdbcTemplate db;
    private final ObjectMapper json;

    ListeningRepository(JdbcTemplate db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    record Event(long id, int version, long baseId, int baseVersion, String title, String publishedAt,
                 boolean revised, List<String> buildings, ListeningOrder.Policy policy, LocalDate parentExpiry) {
        boolean correction() { return id != baseId; }
        String key() { return id + ":" + version; }
        boolean open(LocalDate day) { return policy.open(day) && (parentExpiry == null || !day.isAfter(parentExpiry)); }
        LocalDate expiry() {
            var own = policy.expiresOn();
            return parentExpiry == null || own != null && own.isBefore(parentExpiry) ? own : parentExpiry;
        }
    }

    List<Event> events() {
        return events("");
    }

    List<Event> forNotice(long baseId) {
        return events(" and (n.id=? or b.id=?)", baseId, baseId);
    }

    private List<Event> events(String scope, Object... params) {
        return db.query("""
            select n.id,v.version,coalesce(n.parent_notice_id,n.id) base_id,
                   coalesce(v.parent_version,v.version) base_version,v.title,v.published_at,v.rules,
                   exists (select 1 from community_notice_versions older
                     where older.notice_id=n.id and older.published_at is not null and older.version<v.version) revised,
                   p.priority,p.senior,p.registration_until,p.expires_on,parent_policy.expires_on parent_expiry
            from community_notices n
            join community_notice_versions v on v.notice_id=n.id and v.version=n.published_version
            left join community_notices b on b.id=n.parent_notice_id
            left join community_listening_policies p on p.notice_id=n.id and p.version=v.version
            left join community_listening_policies parent_policy on parent_policy.notice_id=b.id and parent_policy.version=b.published_version
            where n.withdrawn=0 and
              (n.parent_notice_id is null or (b.withdrawn=0 and b.published_version=v.parent_version))
            """ + scope + " order by v.published_at desc,n.id desc", (row, ignored) -> new Event(row.getLong("id"), row.getInt("version"),
                row.getLong("base_id"),row.getInt("base_version"),row.getString("title"),row.getString("published_at"),
                row.getBoolean("revised"),buildings(row.getString("rules")),
                new ListeningOrder.Policy(row.getBoolean("priority"),row.getBoolean("senior"),
                    date(row.getString("registration_until")),date(row.getString("expires_on"))),date(row.getString("parent_expiry"))), params);
    }

    record RelatedEdition(long id, int version, List<Map<String,Object>> rules) {}

    List<RelatedEdition> relatedEditions(long base, int version) {
        return db.query("""
            select n.id,v.version,v.rules from community_notices n
            join community_notice_versions v on v.notice_id=n.id
            where n.parent_notice_id=? and v.parent_version=? and v.published_at is not null
            """, (row, ignored) -> new RelatedEdition(row.getLong(1), row.getInt(2), parseRules(row.getString(3))),
            base, version);
    }
    Map<String,Object> historical(long id, int before, int played) {
        return db.query("""
            select version,title,body,rules from community_notice_versions
            where notice_id=? and version<? and (?=0 or version=?) and published_at is not null
            order by version desc limit 1
            """, (row, ignored) -> Map.<String,Object>of("id", id, "version", row.getInt("version"),
                "title", row.getString("title"), "paragraphs",
                cn.raglex.community.notice.NoticeRules.paragraphs(row.getString("body")), "rules",
                parseRules(row.getString("rules"))), id, before, played, played).stream().findFirst().orElse(Map.of());
    }
    private List<String> buildings(String rules) {
        return parseRules(rules).stream().map(row -> (String) row.get("building")).distinct().sorted().toList();
    }

    private List<Map<String,Object>> parseRules(String rules) {
        try {
            return json.readValue(rules, new TypeReference<>() {});
        } catch (JsonProcessingException invalid) {
            throw new IllegalStateException("公告楼栋规则无法读取", invalid);
        }
    }

    void lockUser(long userId) {
        db.update("update users set id=id where id=?", userId);
    }

    void lockNotice(long noticeId) {
        db.update("update community_notices set revision=revision where id=?", noticeId);
    }

    List<Pending> pending(long userId) {
        return db.query("""
            select id,notice_id from community_listening_recommendations
            where user_id=? and completed=false order by id
            """, (row, ignored) -> new Pending(row.getLong("id"), row.getLong("notice_id")), userId);
    }

    List<String> receipts(long userId) {
        return db.query("select event_id,event_version,state_stamp from community_listening_receipts where user_id=?",
            (row, ignored) -> row.getLong(1) + ":" + row.getInt(2) + ":" + row.getString(3), userId);
    }

    void receive(long userId, long noticeId, int version, String stamp) {
        insertOnce("""
            insert into community_listening_receipts(user_id,event_id,event_version,state_stamp)
            select ?,?,?,? where not exists (
                select 1 from community_listening_receipts where user_id=? and event_id=? and event_version=? and state_stamp=?
            )
            """, userId, noticeId, version, stamp, userId, noticeId, version, stamp);
    }

    private void insertOnce(String sql, Object... args) {
        try {
            db.update(sql, args);
        } catch (DuplicateKeyException repeated) {
            // The only unique constraint on these two receipt tables is the scoped playback key.
        }
    }
    record Recall(long noticeId, int version, String prior, String wrong, String instruction, int paragraph, boolean current) {}

    List<Recall> recalls() {
        return db.query("""
            select c.notice_id,c.version,c.prior_attempt,c.what_was_wrong,c.current_instruction,c.source_paragraph,
                   exists(select 1 from community_senior_briefs b where b.notice_id=c.notice_id and b.version=c.version
                          and b.status='approved' and b.attempt=c.replacement_attempt) as current_approval
            from community_brief_corrections c
            order by c.created_at desc,c.notice_id desc,c.prior_attempt
            """, (row, ignored) -> new Recall(row.getLong(1), row.getInt(2), row.getString(3),
                row.getString(4), row.getString(5), row.getInt(6), row.getBoolean(7)));
    }

    List<String> starts(long userId) {
        return db.queryForList("select playback_key from community_listening_starts where user_id=?", String.class, userId);
    }

    void start(long user, long notice, int version, String building, String key, String brief) {
        insertOnce("""
            insert into community_listening_starts(user_id,notice_id,version,building,playback_key,brief_attempt)
            select ?,?,?,?,?,? where not exists (
                select 1 from community_listening_starts where user_id=? and playback_key=?
            )
            """, user, notice, version, building, key, brief, user, key);
    }
    record Pending(long id, long baseId) {}

    record Recommendation(long userId, long baseId, long id) {}

    Recommendation recommendation(long actor, String requestId) {
        return db.query("""
            select user_id,notice_id,recommendation_id from community_listening_requests
            where actor_id=? and request_id=?
            """, (row, ignored) -> new Recommendation(row.getLong(1), row.getLong(2), row.getLong(3)),
            actor, requestId).stream().findFirst().orElse(null);
    }

    long addRecommendation(long actor, String requestId, long user, long notice) {
        long id = pending(user).stream().filter(item -> item.baseId() == notice).findFirst()
            .map(Pending::id).orElseGet(() -> insertPending(user, notice));
        db.update("""
            insert into community_listening_requests(actor_id,request_id,user_id,notice_id,recommendation_id)
            values(?,?,?,?,?)
            """, actor, requestId, user, notice, id);
        return id;
    }

    private long insertPending(long user, long notice) {
        var key = new GeneratedKeyHolder();
        db.update(connection -> {
            var statement = connection.prepareStatement("""
                insert into community_listening_recommendations(user_id,notice_id) values(?,?)
                """, Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1, user);
            statement.setLong(2, notice);
            return statement;
        }, key);
        return key.getKey().longValue();
    }

    void finishPending(long user, long notice, long id) {
        db.update("""
            update community_listening_recommendations set completed=true
            where user_id=? and notice_id=? and id=? and completed=false
            """, user, notice, id);
    }

    Event current(long id) {
        return events(" and n.id=?", id).stream().findFirst()
            .orElseThrow(() -> new ApiError(404, "该通知未发布或已撤回"));
    }

    void savePolicy(long notice, int version, boolean priority, boolean senior, String registration, String expiry, long staff) {
        db.update("delete from community_listening_policies where notice_id=? and version=?", notice, version);
        db.update("""
            insert into community_listening_policies(notice_id,version,priority,senior,registration_until,expires_on,staff_id)
            values(?,?,?,?,?,?,?)
            """, notice, version, priority, senior, registration, expiry, staff);
    }
}









