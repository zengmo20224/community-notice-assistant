package cn.raglex.community.notice;
import cn.iocoder.yudao.framework.common.pojo.PageResult;

import cn.raglex.community.ai.SeniorBriefs;
import cn.raglex.community.shared.ApiError;
import cn.raglex.community.shared.PublicSources;
import cn.raglex.community.shared.Published;
import cn.raglex.community.shared.Tokens;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.SecureRandom;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatterBuilder;
import java.util.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import static cn.raglex.community.notice.NoticeRules.*;

@Service
public class NoticeService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String IMPACT = "community-impact-preview-v1";
    private final JdbcTemplate db;
    private final NoticeMapper mapper;
    private final ObjectMapper json;
    private final PublicSources sources;
    private final Tokens tokens;
    private final ApplicationEventPublisher events;
    private SeniorBriefs briefs;

    public NoticeService(JdbcTemplate db, NoticeMapper mapper, ObjectMapper json, PublicSources sources, Tokens tokens,
                         ApplicationEventPublisher events) {
        this.db = db;
        this.mapper = mapper;
        this.json = json;
        this.sources = sources;
        this.tokens = tokens;
        this.events = events;
    }

    @Autowired
    void briefs(SeniorBriefs value) { this.briefs = value; }

    private static int version(Map<String, Object> notice) {
        return ((Number) notice.get("version")).intValue();
    }

    private static long id(Map<String, Object> notice) {
        return ((Number) notice.get("id")).longValue();
    }

    private static Integer optionalInt(Object value) {
        return value instanceof Number number ? number.intValue() : null;
    }

    private static Long optionalLong(Object value) {
        return value instanceof Number number ? number.longValue() : null;
    }

    static String status(Map<String, Object> row) {
        if (Boolean.TRUE.equals(row.get("withdrawn")) || row.get("withdrawn") instanceof Number number && number.intValue() != 0) return "withdrawn";
        Integer published = optionalInt(row.get("published_version"));
        if (published == null) return "draft";
        return published == version(row) ? "published" : "editing";
    }

    public List<Map<String, Object>> listStaff() {
        return staffViews(mapper.listStaff());
    }

    @Transactional(readOnly = true)
    public PageResult<Map<String,Object>> pageStaff(NoticePageReqVO request) {
        if (request.getPageNo()==null || request.getPageNo()<1 || request.getPageSize()==null
            || request.getPageSize()<1 || request.getPageSize()>200)
            throw invalid("请选择有效的分页参数");
        String title=request.getTitle();
        if (title!=null && (title.indexOf(0)>=0 || title.codePointCount(0,title.length())>160))
            throw invalid("标题筛选最多160字");
        if (request.getStatus()!=null && !Set.of(0,1,2,3).contains(request.getStatus()))
            throw invalid("请选择有效的通知状态");
        var page=mapper.selectPage(request);
        return new PageResult<>(staffViews(page.getList()),page.getTotal());
    }

    private List<Map<String,Object>> staffViews(List<Map<String,Object>> rows) {
        return rows.stream().map(row -> {
            Map<String, Object> result = new LinkedHashMap<>(row);
            for (String key : List.of("parent_notice_id", "parent_version", "published_version", "published_at",
                                      "issuer", "effective_at")) result.putIfAbsent(key, null);
            result.put("status", status(row));
            result.remove("withdrawn");
            return result;
        }).toList();
    }


    private Map<String, Object> rawDraft(long id) {
        return db.queryForList("""
            select n.id,n.parent_notice_id,n.revision,n.published_version,n.withdrawn,n.last_publish_revision,
                   v.version,v.title,v.category,coalesce(v.audience,'') audience,coalesce(v.topic,'') topic,
                   v.published_at,v.parent_version,v.issuer,v.effective_at,v.body,v.rules,v.summary,v.explanation,v.source_file_id,v.preview
            from community_notices n join community_notice_versions v on v.notice_id=n.id and v.version=n.draft_version
            where n.id=?
            """, id).stream().findFirst().orElseThrow(() -> new ApiError(404, "公告不存在或已撤下"));
    }

    public Map<String, Object> draft(long id) {
        var row = rawDraft(id);
        var result = new LinkedHashMap<>(row);
        result.put("status", status(row));
        result.put("paragraphs", paragraphs((String) row.get("body")));
        result.put("rules", parseJson(row.get("rules")));
        result.put("preview", parseJson(row.get("preview")));
        result.remove("last_publish_revision");
        result.remove("withdrawn");
        return result;
    }

    private Object parseJson(Object text) {
        if (text == null) return null;
        try {
            return json.readValue((String) text, Object.class);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Invalid stored notice JSON", exception);
        }
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Cannot encode notice JSON", exception);
        }
    }

    public Map<String, Object> importFile(MultipartFile upload, long user) {
        var file = NoticeImport.parse(upload);
        long id = insertId("""
            insert into community_notice_imports(owner_id,filename,content) values(?,?,?)
            """, user, file.filename(), file.content());
        return fields("id", id, "source_file_id", id, "filename", file.filename(), "body", file.body(),
            "paragraphs", paragraphs(file.body()));
    }

    private Map<String, Object> validateDraft(Map<String, Object> data, long user, Long parent) {
        String text = text(data, "body", 16000, "正文", true);
        Integer source = integer(data, "source_file_id", false);
        if (source != null && db.queryForObject("""
            select count(*) from community_notice_imports where id=? and owner_id=?
            """, Integer.class, source, user) == 0) throw new ApiError(403, "无法使用所选来源文件");
        Integer parentVersion = parent == null ? null : parentVersion(parent, "请关联已发布的基准公告");
        Integer requested = integer(data, "parent_version", false);
        if (parent != null && requested != null && !requested.equals(parentVersion)) {
            throw conflict("基准公告已更新，请刷新并重新核对补充内容");
        }
        return fields("title", text(data, "title", 160, "标题", true),
            "category", text(data, "category", 40, "分类", true),
            "audience", text(data, "audience", 80, "适用对象", false),
            "topic", text(data, "topic", 80, "主题", false),
            "body", text, "summary", text(data, "summary", 2000, "摘要", false),
            "explanation", text(data, "explanation", 5000, "通俗解读", false),
            "rules", encode(validate(data.getOrDefault("rules", List.of()), paragraphs(text), parent != null)),
            "source_file_id", source, "parent_version", parentVersion,
            "issuer", text(data, "issuer", 160, "发布单位", false),
            "effective_at", effectiveAt(text(data, "effective_at", 40, "生效时间", false)));
    }

    private Integer parentVersion(long parent, String message) {
        return db.queryForList("""
            select published_version from community_notices
            where id=? and parent_notice_id is null and withdrawn=0 and published_version is not null
            """, Integer.class, parent).stream().findFirst().orElseThrow(() -> conflict(message));
    }

    @Transactional
    public Map<String, Object> create(Map<String, Object> form, long user) {
        Integer parent = integer(form, "parent_notice_id", false);
        if (parent != null) acquireWrite(parent, sqlite());
        var values = validateDraft(form, user, optionalLong(parent));
        var notice = new NoticeRow();
        notice.ownerId = user;
        notice.parentNoticeId = optionalLong(parent);
        notice.revision = 1;
        notice.draftVersion = 1;
        notice.withdrawn = false;
        if (mapper.insert(notice) != 1 || notice.id == null) throw new IllegalStateException("无法新增公告");
        long id = notice.id;
        insertVersion(id, 1, values);
        return draft(id);
    }

    private Object[] values(Map<String, Object> data, Object... trailing) {
        var columns = List.of("title", "category", "audience", "topic", "body", "summary",
            "explanation", "rules", "source_file_id", "parent_version", "issuer", "effective_at");
        List<Object> result = new ArrayList<>();
        columns.forEach(column -> result.add(data.get(column)));
        Collections.addAll(result, trailing);
        return result.toArray();
    }

    private void insertVersion(long id, int version, Map<String, Object> data) {
        db.update("""
            insert into community_notice_versions(title,category,audience,topic,body,summary,explanation,
                rules,source_file_id,parent_version,issuer,effective_at,notice_id,version)
            values(?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            """, values(data, id, version));
    }

    private static ApiError conflict(String message) {
        return new ApiError(409, message);
    }

    private static String effectiveAt(String value) {
        if (value.isEmpty()) return null;
        if (!value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}(:[0-9]{2})?")) {
            throw invalid("请填写有效的生效时间");
        }
        try {
            if (value.startsWith("0000")) throw invalid("请填写有效的生效时间");
            return LocalDateTime.parse(value).toString();
        } catch (DateTimeParseException exception) {
            throw invalid("请填写有效的生效时间");
        }
    }

    private long insertId(String sql, Object... parameters) {
        var keys = new GeneratedKeyHolder();
        db.update(connection -> {
            var statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < parameters.length; i++) statement.setObject(i + 1, parameters[i]);
            return statement;
        }, keys);
        if (keys.getKey() == null) throw new IllegalStateException("写入公告后未返回标识");
        return keys.getKey().longValue();
    }

    private boolean sqlite() {
        return Boolean.TRUE.equals(db.execute((ConnectionCallback<Boolean>) connection ->
            "SQLite".equalsIgnoreCase(connection.getMetaData().getDatabaseProductName())));
    }

    private void acquireWrite(long id, boolean sqlite) {
        if (sqlite) {
            db.update("update community_notices set revision=revision where id=?", id);
        } else {
            db.queryForList("select id from community_notices where id=? for update", id);
        }
    }

    private void acquireScopeWrite(long id) {
        boolean sqlite = sqlite();
        // In MySQL, the locking read gets the current row without establishing a consistent-read snapshot.
        String sql = "select parent_notice_id from community_notices where id=?" + (sqlite ? "" : " for update");
        var notices = db.queryForList(sql, id);
        if (notices.isEmpty()) throw new ApiError(404, "公告不存在或已撤下");
        Long parent = optionalLong(notices.get(0).get("parent_notice_id"));
        if (parent != null) acquireWrite(parent, sqlite);
        if (sqlite) acquireWrite(id, true);
    }


    private static void checkRevision(Map<String, Object> notice, int expected) {
        if (optionalInt(notice.get("revision")) != expected) throw conflict("公告已更新，请重新加载后操作");
    }

    @Transactional
    public Map<String, Object> update(long id, Map<String, Object> form, long user) {
        int revision = integer(form, "expected_revision", true);
        acquireScopeWrite(id);
        var raw = rawDraft(id);
        checkRevision(raw, revision);
        Long parent = optionalLong(raw.get("parent_notice_id"));
        if (form.containsKey("parent_notice_id") && !Objects.equals(optionalLong(integer(form, "parent_notice_id", false)), parent)) {
            throw invalid("已创建的补充说明不能转到其他事项");
        }
        var data = fields("audience", raw.get("audience"), "topic", raw.get("topic"),
            "issuer", Objects.toString(raw.get("issuer"), ""), "effective_at", Objects.toString(raw.get("effective_at"), ""));
        data.putAll(form);
        var changes = validateDraft(data, user, parent);
        int draft = version(raw);
        boolean fork = Objects.equals(optionalInt(raw.get("published_version")), draft);
        if (fork) {
            insertVersion(id, ++draft, changes);
        } else {
            boolean changed = List.of("title", "category", "body", "parent_version").stream()
                .anyMatch(field -> !Objects.equals(raw.get(field), changes.get(field)));
            changed |= !Objects.equals(parseJson(raw.get("rules")), parseJson(changes.get("rules")));
            db.update("""
                update community_notice_versions set title=?,category=?,audience=?,topic=?,body=?,summary=?,
                explanation=?,rules=?,source_file_id=?,parent_version=?,issuer=?,effective_at=?,preview=?
                where notice_id=? and version=?
                """, values(changes, changed ? null : raw.get("preview"), id, draft));
        }
        db.update("update community_notices set draft_version=?,revision=revision+1 where id=?", draft, id);
        return draft(id);
    }

    @Transactional
    public Map<String, Object> withdraw(long id, int expected) {
        acquireScopeWrite(id);
        var raw = rawDraft(id);
        if (raw.get("published_version") == null) throw invalid("此通知尚未发布");
        checkRevision(raw, expected);
        db.update("update community_notices set withdrawn=1,revision=revision+1 where id=?", id);
        return draft(id);
    }

    record Impact(Map<String, Object> scope, List<Map<String, Object>> documents, Map<String, Object> candidate,
                  List<Map<String, Object>> approvedPoints) {}

    @Transactional
    public Map<String, Object> impact(long id, int expected, String today) {
        acquireScopeWrite(id);
        Impact impact = impactScope(draft(id), expected);
        String token = tokens.sign(IMPACT, impact.scope(), Duration.ofHours(8));
        return NoticeImpact.preview(impact, token, today);
    }

    private Impact impactScope(Map<String, Object> draft, int expected) {
        Long parent = optionalLong(draft.get("parent_notice_id"));
        if (parent == null) throw invalid("发布预演适用于更正草稿");
        if (optionalInt(draft.get("revision")) != expected
            || Objects.equals(optionalInt(draft.get("published_version")), version(draft))) {
            throw conflict("更正草稿已更新，请重新打开后预演");
        }
        Integer parentVersion = parentVersion(parent, "基准公告已更新，请重新核对更正草稿");
        if (!parentVersion.equals(optionalInt(draft.get("parent_version")))) {
            throw conflict("基准公告已更新，请重新核对更正草稿");
        }
        var documents = sources.documents(parent);
        var approvedPoints = briefs == null ? List.<Map<String, Object>>of() : briefs.approvedPoints(documents.get(0));
        var scope = fields("notice_id", id(draft), "revision", expected, "draft_version", version(draft),
            "parent_version", parentVersion, "sources_signature", sources.signature(parent),
            "approved_points_signature", approvedPointsSignature(approvedPoints));
        return new Impact(scope, documents, draft, approvedPoints);
    }

    private String approvedPointsSignature(List<Map<String, Object>> points) {
        try {
            return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(points)));
        } catch (java.security.NoSuchAlgorithmException | JsonProcessingException impossible) {
            throw new IllegalStateException("Cannot fingerprint approved points", impossible);
        }
    }

    private void checkImpact(Map<String, Object> draft, int expected, Object rawToken) {
        if (!(rawToken instanceof String token) || token.isBlank() || token.length() > 2048) {
            throw conflict("正式发布更正前，请先预演并核对影响");
        }
        Map<String, Object> approved;
        try {
            approved = tokens.verify(IMPACT, token.strip());
        } catch (RuntimeException error) {
            throw conflict("发布预演凭证无效，请重新预演");
        }
        Impact current = impactScope(draft, expected);
        var currentScope = current.scope();
        if (!approved.keySet().equals(currentScope.keySet())
            || currentScope.entrySet().stream().anyMatch(entry ->
                !Objects.equals(Objects.toString(entry.getValue()), Objects.toString(approved.get(entry.getKey()))))) {
            throw conflict("更正草稿或公开资料已更新，请重新预演并核对影响");
        }
    }

    @Transactional
    public Map<String, Object> publish(long id, Map<String, Object> form, long user) {
        int expected = integer(form, "expected_revision", true);
        acquireScopeWrite(id);
        var raw = rawDraft(id);
        Integer published = optionalInt(raw.get("published_version"));
        boolean withdrawn = "withdrawn".equals(status(raw));
        if (Objects.equals(optionalInt(raw.get("last_publish_revision")), expected)
            && optionalInt(raw.get("revision")) == expected + 1 && !withdrawn && published != null) return draft(id);
        checkRevision(raw, expected);
        int version = version(raw);
        if (Objects.equals(published, version)) {
            if (withdrawn) throw conflict("请先保存新草稿再重新发布");
            return draft(id);
        }
        if (raw.get("parent_notice_id") != null || form.containsKey("impact_preview_token")) {
            checkImpact(draft(id), expected, form.get("impact_preview_token"));
        }
        String now = new DateTimeFormatterBuilder().appendInstant(6).toFormatter().format(Instant.now()).replace("Z", "+00:00");
        db.update("""
            update community_notices set published_version=?,last_publish_revision=?,withdrawn=0,revision=revision+1
            where id=?
            """, version, expected, id);
        db.update("""
            update community_notice_versions set approved_by=?,published_at=? where notice_id=? and version=?
            """, user, now, id, version);
        byte[] attempt = new byte[16];
        RANDOM.nextBytes(attempt);
        db.update("""
            insert into community_senior_briefs(notice_id,version,status,attempt) values(?,?,'pending',?)
            """, id, version, HexFormat.of().formatHex(attempt));
        events.publishEvent(new Published(id, version));
        return draft(id);
    }
}

