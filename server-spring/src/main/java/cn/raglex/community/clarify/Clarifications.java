package cn.raglex.community.clarify;

import cn.raglex.community.shared.ApiError;
import cn.raglex.community.shared.PublicSources;
import com.fasterxml.jackson.core.JacksonException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class Clarifications {
    private static final String TABLE = "community_clarification_requests";
    private static final Set<String> EDITABLE = Set.of("pending", "draft");
    private static final Set<String> DISPOSITIONS = Set.of("unclear_expression", "missing_rule", "conflicting_arrangements");
    private static final Pattern BUILDING = Pattern.compile("([0-9]{1,4})[ \\t　]*号[ \\t　]*楼");
    private static final Pattern RELATIVE = Pattern.compile(
            "今[天日早晚]|明[天日早晚]|大后天|后天|前天|昨[天日早晚]|[本这上下](?:周(?!边|围|年)|星期|礼拜|个月|月)|[今明去]年|近期|现在|刚才|待会");
    private static final Pattern PRIVATE = Pattern.compile(
            "[\\w.%+-]+@[\\w.-]+\\.[a-z]{2,}|(?<!\\d)(?:\\+?86[ -]?)?1[3-9]\\d(?:[ -]?\\d){8}(?!\\d)|"
            + "(?<!\\d)\\d{17}[\\dX](?!\\d)|(?<!\\d)\\d{15}(?!\\d)|(?<!\\d)\\d{3,4}[- ]\\d{7,8}(?!\\d)|"
            + "(?:姓名|联系人|家庭住址|家庭地址|住址|详细地址|门牌号|手机号|手机号码|联系电话|身份证号|证件号码|微信号)\\s*[:：]"
            + "(?!\\s*(?:\\[(?:已隐藏|已脱敏)\\]|【(?:已隐藏|已脱敏)】))\\s*[^\\s，。！？；、,.!?;]|"
            + "(?:我是|我叫|本人叫)[\\u4e00-\\u9fff]{2,4}(?=[，,。；;\\s]|$)|"
            + "\\d+\\s*(?:号楼\\s*)?(?:\\d+\\s*单元\\s*)?\\d{2,6}\\s*(?:室|户)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS);

    private final JdbcTemplate db;
    private final PublicSources sources;
    private final ObjectMapper json;
    private final ZoneOffset offset;

    public Clarifications(JdbcTemplate db, PublicSources sources, ObjectMapper json,
                          @Value("${COMMUNITY_UTC_OFFSET:8}") int offset) {
        this.db = db;
        this.sources = sources;
        this.json = json;
        this.offset = ZoneOffset.ofHours(offset);
    }

    public static boolean hasPrivateText(String value) {
        return PRIVATE.matcher(Normalizer.normalize(value, Normalizer.Form.NFKC)).find();
    }

    @Transactional
    public Map<String, Object> submit(long noticeId, Map<String, Object> data) {
        if (!Boolean.TRUE.equals(data.get("confirmed_redacted"))) {
            throw new ApiError(400, "请先确认提交内容已脱敏");
        }
        String question = redacted(text(data, "question", 500, "疑问", true));
        String requestId = text(data, "request_id", 36, "请求编号", true);
        try {
            String canonical = UUID.fromString(requestId).toString();
            if (!requestId.equalsIgnoreCase(canonical)) {
                throw new IllegalArgumentException();
            }
            requestId = canonical;
        } catch (IllegalArgumentException invalid) {
            throw new ApiError(400, "请求编号应为 UUID");
        }
        long version = integer(data, "version");
        String signature = text(data, "sources_signature", 64, "来源版本", true);
        Conditions conditions = conditions(data);
        Map<String, Object> existing = byRequestId(requestId);
        if (existing == null) {
            Scope scope = scope(noticeId);
            if (version != scope.version() || !signature.equals(scope.signature())) {
                throw new ApiError(409, "公告或补充说明已更新，请刷新后再提交疑问");
            }
            try {
                db.update("INSERT INTO " + TABLE + """
                        (request_id,notice_id,notice_version,sources_signature,question,building,target_date,created_at,status,revision)
                        VALUES (?,?,?,?,?,?,?,?,'pending',1)
                        """, requestId, noticeId, version, signature, question, conditions.building(), conditions.date(), now());
                existing = byRequestId(requestId);
            } catch (DuplicateKeyException duplicate) {
                existing = concurrentSubmission(requestId);
                if (existing == null) {
                    throw duplicate;
                }
            }
        }
        if (number(existing, "notice_id") != noticeId || number(existing, "notice_version") != version ||
                !signature.equals(existing.get("sources_signature")) || !question.equals(existing.get("question")) ||
                !conditions.equals(conditionsOf(existing))) {
            throw new ApiError(409, "提交请求编号已用于另一条疑问");
        }
        return Map.of("id", existing.get("id"), "status", "pending");
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> published(long id) {
        return currentPublic(scope(id), null);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> published(long id, long itemId) {
        return currentPublic(scope(id), itemId).stream().findFirst()
                .orElseThrow(() -> new ApiError(404, "澄清不存在或已失效"));
    }

    @Transactional(readOnly = true)
    public String historicalStatus(long notice, long version, long id, String title, String question, String answer) {
        var rows = db.queryForList("SELECT * FROM " + TABLE
                + " WHERE id=? AND notice_id=? AND notice_version=?", id, notice, version);
        if (rows.isEmpty()) return "unavailable";
        var row = rows.getFirst();
        if (Objects.toString(row.get("published_at"), "").isBlank()
                || !Objects.equals(title, row.get("title"))
                || !Objects.equals(question, row.get("standard_question"))
                || !Objects.equals(answer, row.get("answer"))) return "unavailable";
        if ("withdrawn".equals(row.get("status"))) return "withdrawn";
        if (!"published".equals(row.get("status"))) return "unavailable";
        return checkedPublic(row, eligible(row, visibleScope(notice))) == null ? "unavailable" : "active";
    }

    @Transactional(readOnly = true)
    public Map<String, Object> match(long id, Map<String, Object> data, String question) {
        String key = exactKey(question);
        if (key.isEmpty() || RELATIVE.matcher(key).find()) {
            return null;
        }
        Conditions conditions = conditions(data);
        List<Map<String, Object>> matches = new ArrayList<>();
        for (Map<String, Object> row : currentPublic(scope(id), null)) {
            if (!conditions.equals(conditionsOf(row))) {
                continue;
            }
            List<String> aliases = db.queryForList("SELECT question FROM " + TABLE
                    + " WHERE id=? OR (merged_into_id=? AND status='merged')", String.class, row.get("id"), row.get("id"));
            if (key.equals(exactKey((String) row.get("standard_question"))) ||
                    aliases.stream().anyMatch(alias -> key.equals(exactKey(alias)))) {
                matches.add(row);
            }
        }
        if (matches.isEmpty()) {
            return null;
        }
        if (matches.stream().map(row -> row.get("answer")).distinct().count() > 1) {
            return Map.of("status", "clarification_conflict", "clarification_candidates", matches,
                    "message", "同一问法有不同的已发布答复，请查看澄清原文并向工作人员核实。");
        }
        Map<String, Object> chosen = matches.get(0);
        return Map.of("status", "answered", "basis", "staff_clarification", "answer", chosen.get("answer"),
                "citations", chosen.get("citations"), "clarification_id", chosen.get("id"), "clarification", chosen);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> inbox() {
        Map<Long, Scope> scopes = new HashMap<>();
        return db.queryForList("SELECT * FROM " + TABLE + " ORDER BY id DESC").stream()
                .map(row -> staff(row, scopes.computeIfAbsent(number(row, "notice_id"), this::visibleScope))).toList();
    }

    @Transactional
    public Map<String, Object> draft(long id, Map<String, Object> data) {
        Map<String, Object> row = item(id);
        requireEditable(row, "仅可编辑待处理疑问或草稿");
        List<Map<String, Object>> docs = requireEligible(row, "关联公告已变更，无法保存");
        String title = safePublic(text(data, "title", 160, "公开标题", true), "公开标题");
        String question = safePublic(text(data, "standard_question", 500, "公开标准问题", true), "公开标准问题");
        String answer = safePublic(text(data, "answer", 2000, "公开答复", true), "公开答复");
        String expiry = date(data, "expires_on", "澄清到期日期");
        List<Map<String, Object>> citations = verify(row, data.get("citations"), docs);
        change(id, integer(data, "expected_revision"),
                "status='draft',title=?,standard_question=?,answer=?,citations=?,expires_on=?,",
                title, question, answer, encode(citations), expiry.isEmpty() ? null : expiry);
        return staff(item(id));
    }

    @Transactional
    public Map<String, Object> merge(long id, Map<String, Object> data) {
        long sourceId = integer(data, "source_id");
        if (id == sourceId) {
            throw new ApiError(400, "不能将疑问合并到自身");
        }
        long expected = integer(data, "expected_revision");
        long sourceExpected = integer(data, "source_expected_revision");
        Map<String, Object> target = item(id);
        Map<String, Object> source = item(sourceId);
        if (source.get("merged_into_id") instanceof Number parent && parent.longValue() == id &&
                number(source, "revision") == sourceExpected + 1) {
            return staff(target);
        }
        if (number(target, "notice_id") != number(source, "notice_id") ||
                number(target, "notice_version") != number(source, "notice_version") ||
                !target.get("sources_signature").equals(source.get("sources_signature")) ||
                !conditionsOf(target).equals(conditionsOf(source))) {
            throw new ApiError(409, "仅可合并同一公告版本和办理条件的疑问");
        }
        requireEditable(target, "仅可合并待处理疑问或草稿");
        requireEditable(source, "仅可合并待处理疑问或草稿");
        requireEligible(target, "关联公告已变更，无法合并");
        change(id, expected, "");
        change(sourceId, sourceExpected, "status='merged',merged_into_id=?,", id);
        db.update("UPDATE " + TABLE + " SET merged_into_id=?,revision=revision+1 WHERE merged_into_id=?", id, sourceId);
        return staff(item(id));
    }

    @Transactional
    public Map<String, Object> publish(long id, long staffId, Map<String, Object> data) {
        long expected = integer(data, "expected_revision");
        Map<String, Object> row = item(id);
        Map<String, Object> disposition = disposition(id);
        boolean published = "published".equals(row.get("status"));
        if (!published && disposition != null && !"missing_rule".equals(disposition.get("category"))) {
            throw new ApiError(409, "请按所选类型修订解读或发起局部更正；缺少规定的疑问可以发布澄清");
        }
        List<Map<String, Object>> docs = requireEligible(row, "澄清已过期或关联公告已变更");
        if (expired(row)) {
            throw new ApiError(409, "澄清已过期或关联公告已变更");
        }
        boolean retry = published && number(row, "revision") == expected + 1;
        if (!retry && !"draft".equals(row.get("status"))) {
            throw new ApiError(409, "请先保存并核对公开澄清草稿");
        }
        validateSaved(row, docs);
        if (!retry) {
            change(id, expected, "status='published',approved_by=?,published_at=?,", staffId, now());
        }
        return staff(item(id));
    }

    @Transactional
    public Map<String, Object> withdraw(long id, Map<String, Object> data) {
        long expected = integer(data, "expected_revision");
        Map<String, Object> row = item(id);
        if ("withdrawn".equals(row.get("status")) && number(row, "revision") == expected + 1) {
            return staff(row);
        }
        if (!"published".equals(row.get("status"))) {
            throw new ApiError(409, "仅可撤下已发布澄清");
        }
        change(id, expected, "status='withdrawn',");
        return staff(item(id));
    }

    @Transactional
    public Map<String, Object> reissue(long id, Map<String, Object> data) {
        long expected = integer(data, "expected_revision");
        // MySQL serializes creation on the withdrawn row without changing its revision or archived content.
        Map<String, Object> original = item(id, writeLock());
        if (!"withdrawn".equals(original.get("status")) || number(original, "revision") != expected) {
            throw new ApiError(409, "仅可按当前记录重拟已撤回的澄清，请刷新后再操作");
        }
        Long replacement = reissueLink("replacement_id", "source_id", id);
        if (replacement != null) {
            return staff(item(replacement));
        }
        requireEligible(original, "关联公告已变更，请按当前公告处理");
        String question = safePublic(Objects.toString(original.get("standard_question"), ""), "公开标准问题");
        var scope = conditionsOf(original);
        String requestId = UUID.randomUUID().toString();
        db.update("INSERT INTO " + TABLE + """
                (request_id,notice_id,notice_version,sources_signature,question,building,target_date,created_at,status,revision)
                VALUES (?,?,?,?,?,?,?,?,'pending',1)
                """, requestId, original.get("notice_id"), original.get("notice_version"),
                original.get("sources_signature"), question, scope.building(), scope.date(), now());
        var created = byRequestId(requestId);
        db.update("INSERT INTO community_clarification_reissues(source_id,replacement_id) VALUES (?,?)",
                id, created.get("id"));
        return staff(created);
    }

    @Transactional
    public Map<String, Object> saveDisposition(long id, long staffId, Map<String, Object> data) {
        item(id);
        String category = text(data, "category", 32, "处置类别", true);
        if (!DISPOSITIONS.contains(category)) {
            throw new ApiError(400, "请选择有效的处置类别");
        }
        String basis = redacted(text(data, "basis", 1000, "采纳依据", false));
        String result = redacted(text(data, "result", 1000, "处置结果", false));
        if (basis.isEmpty() && result.isEmpty()) {
            throw new ApiError(400, "请记录采纳依据或处置结果");
        }
        change(id, integer(data, "expected_revision"), "");
        if (disposition(id) == null) {
            db.update("""
                    INSERT INTO community_clarification_dispositions(item_id,category,basis,result,updated_by,updated_at)
                    VALUES(?,?,?,?,?,?)
                    """, id, category, basis, result, staffId, now());
        } else {
            db.update("""
                    UPDATE community_clarification_dispositions SET category=?,basis=?,result=?,updated_by=?,updated_at=?
                    WHERE item_id=?
                    """, category, basis, result, staffId, now(), id);
        }
        return staff(item(id));
    }

    private List<Map<String, Object>> currentPublic(Scope scope, Long id) {
        String sql = "SELECT * FROM " + TABLE
                + " WHERE notice_id=? AND notice_version=? AND sources_signature=? AND status='published'";
        String order = " ORDER BY published_at DESC,id DESC";
        var rows = id == null ? db.queryForList(sql + order, scope.id(), scope.version(), scope.signature())
                : db.queryForList(sql + " AND id=?" + order, scope.id(), scope.version(), scope.signature(), id);
        return rows.stream().map(row -> checkedPublic(row, scope.documents())).filter(Objects::nonNull).toList();
    }

    private Map<String, Object> checkedPublic(Map<String, Object> row, List<Map<String, Object>> docs) {
        if (docs.isEmpty() || !"published".equals(row.get("status")) || expired(row)) {
            return null;
        }
        try {
            return publicRow(row, validateSaved(row, docs));
        } catch (ApiError invalid) {
            return null;
        }
    }

    private Map<String, Object> publicRow(Map<String, Object> row, Object citations) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (String key : List.of("id", "notice_id", "building", "target_date", "expires_on", "title",
                "standard_question", "answer", "published_at")) {
            result.put(key, row.get(key));
        }
        result.put("version", row.get("notice_version"));
        result.put("citations", citations);
        result.put("href", "/notices/" + row.get("notice_id") + "?version=" + row.get("notice_version")
                + "&clarification=" + row.get("id"));
        return result;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> staffItem(long id) {
        return staff(item(id));
    }

    private Map<String, Object> staff(Map<String, Object> row) {
        return staff(row, visibleScope(number(row, "notice_id")));
    }

    private Map<String, Object> staff(Map<String, Object> row, Scope scope) {
        Object citations = decoded(row.get("citations"));
        Map<String, Object> result = publicRow(row, citations == null ? List.of() : citations);
        for (String key : List.of("question", "status", "revision", "sources_signature", "created_at", "merged_into_id")) {
            result.put(key, row.get(key));
        }
        result.put("notice_title", db.queryForObject("""
                SELECT title FROM community_notice_versions WHERE notice_id=? AND version=?
                """, String.class, row.get("notice_id"), row.get("notice_version")));
        result.put("merged_count", db.queryForObject("SELECT COUNT(*) FROM " + TABLE + " WHERE merged_into_id=?",
                Long.class, row.get("id")));
        List<Map<String, Object>> docs = eligible(row, scope);
        result.put("eligible", !docs.isEmpty());
        result.put("disposition", disposition(number(row, "id")));
        result.put("reissued_from_id", reissueLink("source_id", "replacement_id", number(row, "id")));
        result.put("reissued_to_id", reissueLink("replacement_id", "source_id", number(row, "id")));
        result.put("expired", expired(row));
        result.put("is_public", checkedPublic(row, docs) != null);
        return result;
    }

    private Map<String, Object> disposition(long id) {
        return db.queryForList("""
                SELECT category,basis,result,updated_by,updated_at FROM community_clarification_dispositions WHERE item_id=?
                """, id).stream().findFirst().orElse(null);
    }

    private Map<String, Object> item(long id) {
        return item(id, "");
    }

    private Map<String, Object> item(long id, String lock) {
        return db.queryForList("SELECT * FROM " + TABLE + " WHERE id=?" + lock, id).stream().findFirst()
                .orElseThrow(() -> new ApiError(404, "疑问不存在"));
    }

    private Long reissueLink(String result, String key, long id) {
        return db.queryForList("SELECT " + result + " FROM community_clarification_reissues WHERE " + key + "=?",
                Long.class, id).stream().findFirst().orElse(null);
    }

    private Map<String, Object> byRequestId(String id) {
        return db.queryForList("SELECT * FROM " + TABLE + " WHERE request_id=?", id).stream().findFirst().orElse(null);
    }

    private Map<String, Object> concurrentSubmission(String id) {
        // MySQL default repeatable-read snapshots omit a request inserted by another transaction.
        // A locking read sees the winning row after the conflicting insert has completed.
        return db.queryForList("SELECT * FROM " + TABLE + " WHERE request_id=?" + writeLock(), id)
                .stream().findFirst().orElse(null);
    }

    private String writeLock() {
        boolean sqlite = Boolean.TRUE.equals(db.execute((ConnectionCallback<Boolean>) connection ->
                "SQLite".equalsIgnoreCase(connection.getMetaData().getDatabaseProductName())));
        return sqlite ? "" : " FOR UPDATE";
    }

    private void change(long id, long expected, String set, Object... values) {
        List<Object> params = new ArrayList<>(java.util.Arrays.asList(values));
        params.add(id);
        params.add(expected);
        if (db.update("UPDATE " + TABLE + " SET " + set + "revision=revision+1 WHERE id=? AND revision=?",
                params.toArray()) != 1) {
            throw new ApiError(409, "疑问已更新，请重新加载后操作");
        }
    }

    private Scope scope(long id) {
        Map<String, Object> notice = sources.notice(id);
        return new Scope(id, number(notice, "version"), (String) notice.get("sources_signature"), sources.documents(id));
    }

    private Scope visibleScope(long id) {
        try {
            return scope(id);
        } catch (ApiError error) {
            if (error.status() == 404) {
                return new Scope(id, -1, "", List.of());
            }
            throw error;
        }
    }

    private List<Map<String, Object>> eligible(Map<String, Object> row, Scope scope) {
        return number(row, "notice_version") == scope.version() && scope.signature().equals(row.get("sources_signature"))
                ? scope.documents() : List.of();
    }

    private List<Map<String, Object>> requireEligible(Map<String, Object> row, String message) {
        List<Map<String, Object>> docs = eligible(row, visibleScope(number(row, "notice_id")));
        if (docs.isEmpty()) {
            throw new ApiError(409, message);
        }
        return docs;
    }

    private List<Map<String, Object>> validateSaved(Map<String, Object> row, List<Map<String, Object>> docs) {
        safePublic(Objects.toString(row.get("title"), ""), "公开标题");
        safePublic(Objects.toString(row.get("standard_question"), ""), "公开标准问题");
        safePublic(Objects.toString(row.get("answer"), ""), "公开答复");
        redacted((String) row.get("building"));
        return verify(row, decoded(row.get("citations")), docs);
    }

    private List<Map<String, Object>> verify(Map<String, Object> row, Object raw, List<Map<String, Object>> docs) {
        Conditions conditions = conditionsOf(row);
        return ClarificationEvidence.verify(raw, docs, conditions.building(), conditions.date());
    }

    private static void requireEditable(Map<String, Object> row, String message) {
        if (!EDITABLE.contains(row.get("status"))) {
            throw new ApiError(409, message);
        }
    }

    private boolean expired(Map<String, Object> row) {
        String expiry = (String) row.get("expires_on");
        return expiry != null && !expiry.isEmpty() && expiry.compareTo(LocalDate.now(offset).toString()) < 0;
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JacksonException error) {
            throw new IllegalStateException("Unable to serialize clarification citations", error);
        }
    }

    private Object decoded(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return json.readValue((String) value, Object.class);
        } catch (JacksonException invalid) {
            throw new ApiError(400, "引文格式无效");
        }
    }

    private static Conditions conditions(Map<String, Object> data) {
        String building = redacted(text(data, "building", 40, "楼栋", false));
        var matcher = BUILDING.matcher(building);
        return new Conditions(matcher.matches() ? matcher.group(1) + "号楼" : building,
                date(data, "target_date", "办理日期"));
    }

    private static Conditions conditionsOf(Map<String, Object> row) {
        return new Conditions((String) row.get("building"), (String) row.get("target_date"));
    }

    static String text(Map<String, Object> data, String field, int size, String label, boolean required) {
        Object value = data.getOrDefault(field, "");
        if (!(value instanceof String text)) {
            throw new ApiError(400, label + "应为文字");
        }
        String trimmed = text.strip();
        if (trimmed.indexOf(0) >= 0 || trimmed.codePointCount(0, trimmed.length()) > size || (required && trimmed.isEmpty())) {
            throw new ApiError(400, required && trimmed.isEmpty() ? "请填写" + label : label + "过长");
        }
        return trimmed;
    }

    private static String date(Map<String, Object> data, String field, String label) {
        String value = text(data, field, 10, label, false);
        try {
            if (!value.isEmpty() && !LocalDate.parse(value).toString().equals(value)) {
                throw new DateTimeParseException("Not ISO date", value, 0);
            }
        } catch (DateTimeParseException invalid) {
            throw new ApiError(400, label + "应为 YYYY-MM-DD");
        }
        return value;
    }

    private static String safePublic(String value, String label) {
        if (value.isBlank()) {
            throw new ApiError(400, "请填写" + label);
        }
        if (RELATIVE.matcher(redacted(value)).find()) {
            throw new ApiError(400, label + "中的相对时间会随阅读日期变化，请改为明确日期");
        }
        return value;
    }

    private static String redacted(String value) {
        if (hasPrivateText(value)) {
            throw new ApiError(400, "请先移除联系方式、证件号码、姓名及详细住址等个人信息");
        }
        return value;
    }

    private static long integer(Map<String, Object> data, String key) {
        Object value = data.get(key);
        if (!(value instanceof Integer) && !(value instanceof Long)) {
            throw new ApiError(400, key + "应为整数");
        }
        long result = ((Number) value).longValue();
        if (result < 1 || result > Integer.MAX_VALUE) {
            throw new ApiError(400, key + " 应为正整数");
        }
        return result;
    }

    private static long number(Map<String, Object> row, String key) {
        return ((Number) row.get(key)).longValue();
    }

    private static String exactKey(String text) {
        return text.strip().replaceFirst("[?？]+$", "").stripTrailing();
    }

    private static String now() {
        return Instant.now().toString();
    }

    private record Scope(long id, long version, String signature, List<Map<String, Object>> documents) {}
    private record Conditions(String building, String date) {}
}
