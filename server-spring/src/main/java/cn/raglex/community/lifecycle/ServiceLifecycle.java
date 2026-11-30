package cn.raglex.community.lifecycle;

import cn.raglex.community.notice.NoticeRules;
import cn.raglex.community.shared.ApiError;
import cn.raglex.community.shared.PublicSources;
import cn.raglex.community.shared.Tokens;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static cn.raglex.community.lifecycle.ServiceStatusView.*;

@Service
@Transactional(readOnly = true)
public class ServiceLifecycle {
    private static final String PREVIEW = "community-service-state-preview-v1";
    private final JdbcTemplate db;
    private final PublicSources sources;
    private final Tokens tokens;
    private final int offset;

    public ServiceLifecycle(JdbcTemplate db, PublicSources sources, Tokens tokens, @Value("${COMMUNITY_UTC_OFFSET:8}") int offset) {
        this.db = db;
        this.sources = sources;
        this.tokens = tokens;
        this.offset = offset;
    }

    public java.util.Set<Long> noticeIdsWithEvents() {
        return java.util.Set.copyOf(db.queryForList("select distinct base_notice_id from community_service_events", Long.class));
    }

    public boolean hasPublishedEvents(long noticeId) {
        return Boolean.TRUE.equals(db.query("""
            select 1 from community_service_events e
              join community_notices n on coalesce(n.parent_notice_id,n.id)=e.base_notice_id
              where n.id=? limit 1
            """, result -> { return result.next(); }, noticeId));
    }

    public String lifecycleSignature(long noticeId) {
        if (!hasPublishedEvents(noticeId)) return "";
        return signature(events(baseId(noticeId)));
    }

    public boolean restrictsGuidance(long noticeId, String building, String date) {
        if (!hasPublishedEvents(noticeId)) return false;
        return results(read(noticeId), ServiceChange.building(building), NoticeRules.targetDate(date, offset)).stream()
            .anyMatch(result -> Boolean.TRUE.equals(result.get("review_required"))
                || List.of("paused", "rescheduled", "cancelled").contains(result.get("status")));
    }

    public Map<String, Object> resolve(long noticeId, String building, String item, String date) {
        var context = read(noticeId);
        date = NoticeRules.targetDate(date, offset);
        var selected = ServiceChange.building(building);
        var scoped = context.events().stream().filter(e -> selected.isEmpty() || e.building().equals(selected))
            .filter(e -> item.isEmpty() || e.item().equals(item)).toList();
        var buildings = scoped.stream().map(ServiceEvent::building).distinct().sorted().toList();
        var items = scoped.stream().map(ServiceEvent::item).distinct().sorted().toList();
        var result = select(context, scoped, selected, item, date, buildings, items);
        result.put("buildings", buildings);
        result.put("items", items);
        return withSignatures(result, context);
    }

    private static Map<String, Object> select(Context context, List<ServiceEvent> scoped, String building, String item, String date,
                                               List<String> buildings, List<String> items) {
        if (building.isEmpty() && scoped.stream().anyMatch(e -> !e.change().status().equals("normal"))) {
            return blank(building, item, date, "select_building", "请选择要查询的楼栋。");
        }
        if (building.isEmpty() && buildings.size() > 1) {
            return blank(building, item, date, "unconfirmed", "各楼栋的办理状态可按楼栋查看。");
        }
        if (items.size() > 1) return blank(building, item, date, "select_item", "请选择要查询的办理事项。");
        String actualBuilding = buildings.isEmpty() ? building : buildings.get(0);
        String actualItem = items.isEmpty() ? item : items.get(0);
        return ServiceStatusView.resolve(context.events(), context.docs(), actualBuilding, actualItem, date);
    }

    public Map<String, Object> snapshot(long noticeId, String building, String date) {
        var context = read(noticeId);
        var selected = ServiceChange.building(building);
        var target = NoticeRules.targetDate(date, offset);
        return withSignatures(new LinkedHashMap<>(Map.of("target_date", target, "results", results(context, selected, target),
            "buildings", context.events().stream().map(ServiceEvent::building).distinct().sorted().toList())), context);
    }

    private static List<Map<String, Object>> results(Context context, String building, String date) {
        return context.events().stream().filter(e -> building.isEmpty() || e.building().equals(building))
            .map(e -> List.of(e.building(), e.item())).distinct()
            .map(scope -> ServiceStatusView.resolve(context.events(), context.docs(), scope.get(0), scope.get(1), date)).toList();
    }

    public Map<String, Object> staffView(long noticeId) {
        var context = read(noticeId);
        var documents = context.docs().stream().map(doc -> Map.of("id", doc.get("id"), "version", doc.get("version"),
            "title", doc.get("title"), "paragraphs", doc.get("paragraphs"))).toList();
        var records = context.events().stream().map(event -> {
            var row = event.view(citation(event, context.docs()));
            row.put("withdrawn", event.withdrawn());
            return row;
        }).toList();
        return Map.of("documents", documents, "records", records);
    }

    public Map<String, Object> preview(long noticeId, Map<String, Object> body, long staffId) {
        var context = read(noticeId);
        var proposed = validate(body, context);
        var simulated = new ArrayList<>(context.events());
        simulated.add(proposed);
        return Map.of("before", ServiceStatusView.resolve(context.events(), context.docs(), proposed.building(),
            proposed.item(), proposed.from()), "after", ServiceStatusView.resolve(simulated, context.docs(),
            proposed.building(), proposed.item(), proposed.from()), "proposed", proposed.view(citation(proposed, context.docs())),
            "preview_token", tokens.sign(PREVIEW, authorization(context, proposed, staffId), Duration.ofMinutes(15)));
    }

    @Transactional
    public Map<String, Object> publish(long noticeId, Map<String, Object> body, String token, long staffId) {
        var authorized = tokens.verify(PREVIEW, token);
        lockGroup(noticeId);
        var context = read(noticeId);
        var proposed = validate(body, context);
        if (!authorized.equals(authorization(context, proposed, staffId))) {
            throw new ApiError(409, "办理状态或公告已更新，请重新预演");
        }
        var generated = new GeneratedKeyHolder();
        db.update(connection -> {
            var statement = connection.prepareStatement("""
                insert into community_service_events(base_notice_id,source_notice_id,source_version,paragraph,item,building,
                  status,effective_from,effective_to,rescheduled_to,evidence,approved_by,published_at)
                  values (?,?,?,?,?,?,?,?,?,?,?,?,?)
                """, Statement.RETURN_GENERATED_KEYS);
            var change = proposed.change();
            Object[] values = {context.baseId(), change.sourceId(), change.version(), change.paragraph(), change.item(),
                change.building(), change.status(), change.from(), change.through(), change.rescheduledTo(),
                proposed.evidence(), staffId, Instant.now().toString()};
            for (int i = 0; i < values.length; i++) statement.setObject(i + 1, values[i]);
            return statement;
        }, generated);
        var saved = new ServiceEvent(Objects.requireNonNull(generated.getKey()).longValue(),
            proposed.change(), proposed.evidence(), false);
        return saved.view(citation(saved, context.docs()));
    }

    @Transactional
    public Map<String, Object> withdraw(long noticeId, long eventId, long staffId) {
        long base = lockGroup(noticeId);
        int updated = db.update("""
            update community_service_events set withdrawn_by=?,withdrawn_at=?
              where id=? and base_notice_id=? and withdrawn_at is null
            """, staffId, Instant.now().toString(), eventId, base);
        if (updated != 1) throw new ApiError(409, "状态记录已撤回或不属于这份通知");
        return Map.of("id", eventId, "withdrawn", true);
    }

    private long baseId(long id) {
        return db.query("select coalesce(parent_notice_id,id) from community_notices where id=?",
            rows -> {
                if (!rows.next()) throw new ApiError(404, "通知不存在");
                return rows.getLong(1);
            }, id);
    }

    private long lockGroup(long noticeId) {
        boolean mysql = Boolean.TRUE.equals(db.execute((ConnectionCallback<Boolean>) connection ->
            connection.getMetaData().getDatabaseProductName().equalsIgnoreCase("MySQL")));
        if (!mysql) {
            db.update("update community_notices set revision=revision where id=?", noticeId);
            return baseId(noticeId);
        }
        // A locking read keeps MySQL from starting an older repeatable-read snapshot before the group lock.
        long base = db.query("select coalesce(parent_notice_id,id) from community_notices where id=? for update",
            rows -> {
                if (!rows.next()) throw new ApiError(404, "通知不存在");
                return rows.getLong(1);
            }, noticeId);
        if (base != noticeId) db.queryForList("select id from community_notices where id=? for update", base);
        return base;
    }

    private List<ServiceEvent> events(long baseId) {
        return db.query("select * from community_service_events where base_notice_id=? order by id", (row, index) -> {
            var change = new ServiceChange(row.getLong("source_notice_id"), row.getInt("source_version"),
                row.getInt("paragraph"), row.getString("item"), row.getString("building"), row.getString("status"),
                row.getString("effective_from"), row.getString("effective_to"), row.getString("rescheduled_to"));
            return new ServiceEvent(row.getLong("id"), change, row.getString("evidence"), row.getString("withdrawn_at") != null);
        }, baseId);
    }

    private Context read(long noticeId) {
        var docs = sources.documents(noticeId);
        long base = number(docs.get(0), "id");
        return new Context(base, docs, sources.signature(noticeId), events(base));
    }

    private static ServiceEvent validate(Map<String, Object> body, Context context) {
        var change = ServiceChange.parse(body);
        var source = context.docs().stream()
            .filter(doc -> number(doc, "id") == change.sourceId() && number(doc, "version") == change.version())
            .findFirst().orElseThrow(() -> new ApiError(409, "引用须为此通知组当前公开的正式版本"));
        var paragraphs = paragraphs(source);
        if (change.paragraph() > paragraphs.size()) throw new ApiError(400, "找不到引用的原文段落");
        var paragraph = (String) paragraphs.get(change.paragraph() - 1).get("text");
        var evidence = ServiceChange.field(body, "evidence", 1200, false);
        if (paragraph.codePointCount(0, paragraph.length()) > 1200) {
            throw new ApiError(422, "请选择1200字以内的完整公开原文段落");
        }
        if (evidence.isEmpty()) evidence = paragraph;
        change.verifyEvidence(paragraph, evidence);
        return new ServiceEvent(Long.MAX_VALUE, change, evidence, false);
    }

    private static Map<String, Object> authorization(Context context, ServiceEvent event, long staffId) {
        return Map.of("base", Long.toString(context.baseId()), "staff", Long.toString(staffId), "signature",
            context.sourcesSignature(), "lifecycle", signature(context.events()), "change", event.change().toString(),
            "evidence", event.evidence());
    }

    private static Map<String, Object> withSignatures(Map<String, Object> result, Context context) {
        result.put("sources_signature", context.sourcesSignature());
        result.put("lifecycle_signature", signature(context.events()));
        return result;
    }

    private static String signature(List<ServiceEvent> events) {
        if (events.isEmpty()) return "";
        try {
            var hash = MessageDigest.getInstance("SHA-256");
            for (var event : events) {
                hash.update((event.id() + ":" + event.withdrawn() + "\n").getBytes(StandardCharsets.UTF_8));
            }
            return HexFormat.of().formatHex(hash.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private record Context(long baseId, List<Map<String, Object>> docs, String sourcesSignature, List<ServiceEvent> events) {}
}
