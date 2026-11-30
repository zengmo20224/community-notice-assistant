package cn.raglex.community.help;

import cn.raglex.community.clarify.Clarifications;
import cn.raglex.community.ai.QuestionLanguage;
import cn.raglex.community.contacts.ResidentContacts;
import cn.raglex.community.shared.ApiError;
import cn.raglex.community.shared.PublicSources;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ResidentHelp {
    static final String NOTICE_RULE = "notice_rule";
    private final JdbcTemplate db;
    private final PublicSources sources;
    private final ResidentContacts contacts;
    private final ExamRegistration registration;
    private static final String EXAM_FIELDS = """
        case when exists (select 1 from community_exam_events e where e.notice_id=h.notice_id) then 1 else 0 end as exam_event,
        case when exists (select 1 from community_help_exam_checks c where c.help_id=h.id) then 1 else 0 end as exam_request
        """;


    public ResidentHelp(JdbcTemplate db, PublicSources sources, ResidentContacts contacts) {
        this.db = db;
        this.sources = sources;
        this.contacts = contacts;
        this.registration = new ExamRegistration(db);
    }

    public record Submission(String id, String recipient, String question, Boolean callback, Long familyId, String purpose) {
        public Submission(String id, String recipient, String question, Boolean callback, Long familyId) {
            this(id, recipient, question, callback, familyId, null);
        }
    }

    Map<String, Object> options(long user, long noticeId) {
        var notice = sources.notice(noticeId);
        var primary = contacts.primary(user);
        return Map.of("title", notice.get("title"), "family", primary == null ? Map.of() :
                Map.of("id", primary.userId(), "name", primary.name()), "callbackAvailable", !contacts.phone(user).isBlank(),
                "examRegistrationAvailable", registration.available(noticeId), "noticeRuleAvailable", true);
    }

    @Transactional
    public void submit(long user, long noticeId, Submission form) {
        String id = checkedId(form.id());
        String question = text(form.question(), 500, false);
        boolean family = "family".equals(form.recipient());
        if (!family && !"staff".equals(form.recipient())) throw new ApiError(400, "请选择求助接收人");
        if ((family && Boolean.TRUE.equals(form.callback())) || (!family && form.familyId() != null))
            throw new ApiError(400, "请核对求助接收人和回电授权");
        boolean examRequest = ExamRegistration.PURPOSE.equals(form.purpose());
        boolean ruleRequest = NOTICE_RULE.equals(form.purpose());
        if (form.purpose() != null && ((!examRequest && !ruleRequest) || family))
            throw new ApiError(400, "请选择有效的工作人员求助类型");
        if (ruleRequest && (question.isBlank() || question.indexOf(0) >= 0 || Boolean.TRUE.equals(form.callback())
                || Clarifications.hasPrivateText(question) || QuestionLanguage.personalStatus(question)))
            throw new ApiError(400, "办理规则求助请填写通用疑问，勿附个人情况或回电授权");
        contacts.lockResident(user);
        var previous = lookup(id);
        if (previous != null) {
            validateRepeat(previous, user, noticeId, question, form);
            return;
        }
        var notice = sources.notice(noticeId);
        if (examRequest && !registration.available(noticeId))
            throw new ApiError(400, "此通知暂无体检报名核实服务");
        var primary = family ? contacts.primary(user) : null;
        if (family && (primary == null || !Objects.equals(form.familyId(), primary.userId())))
            throw new ApiError(409, "主要家属已变更，请刷新确认接收人");
        String phone = Boolean.TRUE.equals(form.callback()) ? contacts.phone(user) : null;
        if (phone != null && phone.isBlank()) throw new ApiError(409, "请先在个人资料填写回电号码");
        try {
            db.update("""
                insert into community_help
                (id,resident_id,notice_id,notice_version,sources_signature,notice_title,recipient,family_id,family_name,question,
                 callback_phone,state,created_at,updated_at)
                values (?,?,?,?,?,?,?,?,?,?,?,'pending',?,?)
                """, id, user, noticeId, notice.get("version"), notice.get("sources_signature"), notice.get("title"), form.recipient(),
                primary == null ? null : primary.userId(), primary == null ? null : primary.name(),
                question, phone, now(), now());
        } catch (DuplicateKeyException duplicate) {
            validateRepeat(lookup(id), user, noticeId, question, form);
            return;
        }
        if (examRequest) registration.declare(id);
        if (ruleRequest) db.update("insert into community_help_rule_requests(help_id) values (?)", id);
    }

    private Map<String, Object> lookup(String id) {
        return db.queryForList("select h.*, r.help_id as rule_request, r.group_id, " + EXAM_FIELDS + " from community_help h left join community_help_rule_requests r on r.help_id=h.id where h.id=?", id).stream().findFirst().orElse(null);
    }

    private void validateRepeat(Map<String, Object> row, long user, long noticeId, String question, Submission form) {
        if (row == null || number(row.get("resident_id")) != user || number(row.get("notice_id")) != noticeId ||
                !Objects.equals(row.get("recipient"), form.recipient()) || !Objects.equals(row.get("question"), question) ||
                number(row.get("family_id")) != (form.familyId() == null ? -1 : form.familyId()) ||
                (row.get("rule_request") != null) != NOTICE_RULE.equals(form.purpose()) ||
                (ExamRegistration.PURPOSE.equals(form.purpose()) && !ExamRegistration.applies(row)) ||
                (row.get("callback_phone") != null) != Boolean.TRUE.equals(form.callback()))
            throw new ApiError(409, "此求助编号已使用，请重新填写提交");
    }

    List<Map<String, Object>> inbox(long user) {
        var rows = db.queryForList("""
            select h.id,h.notice_id,h.notice_title,h.recipient,h.family_name,h.question,h.state,h.reply,h.contacted_at,
                   h.read_at,l.heard_at,h.created_at,h.updated_at,
                   case when h.resident_id=? then 'sent' else 'received' end as direction,
            """ + EXAM_FIELDS + """
            from community_help h left join community_help_listening l on l.help_id=h.id
            where h.resident_id=? or (h.recipient='family' and h.family_id=?)
            order by case when h.resident_id=? and h.recipient='staff' and h.reply is not null and h.read_at is null
                          then 0 else 1 end,
                     case when h.resident_id=? and h.recipient='staff' and h.reply is not null and h.read_at is null
                          then h.updated_at else h.created_at end desc,h.id desc limit 100
            """, user, user, user, user, user);
        return rows.stream().map(ResidentHelp::withPurpose).toList();
    }

    long unreadStaff(long user) {
        return db.queryForObject("""
            select count(*) from community_help where resident_id=? and recipient='staff' and reply is not null and read_at is null
            """, Long.class, user);
    }

    List<Map<String, Object>> staff(long user) {
        var rows = db.queryForList("""
            select h.id,h.notice_id,h.notice_version,h.sources_signature,h.notice_title,h.state,h.recipient,h.contacted_at,
                   h.created_at,case when h.staff_id is null or h.staff_id=? then h.question else '' end as question,
                   case when h.staff_id=? then h.reply else null end as reply,
                   case when h.staff_id=? and h.state<>'completed' then h.callback_phone else null end as callback_phone,
                   case when h.staff_id=? then 1 else 0 end as assigned_to_me,
                   case when h.staff_id is null or h.staff_id=? then 1 else 0 end as can_view,
                   r.help_id as rule_request,r.group_id,
            """ + EXAM_FIELDS + """
            from community_help h left join community_help_rule_requests r on r.help_id=h.id where h.recipient='staff'
            order by case when h.staff_id=? and h.state='claimed' then 0 when h.state='pending' then 1
                          when h.state='claimed' then 2 else 3 end, h.created_at desc,h.id desc limit 100
            """, user, user, user, user, user, user);
        return rows.stream().map(ResidentHelp::withPurpose).toList();
    }

    private static Map<String, Object> withPurpose(Map<String, Object> row) {
        var result = new LinkedHashMap<>(row);
        boolean visible = !row.containsKey("can_view") || number(row.get("can_view")) == 1;
        boolean exam = visible && ExamRegistration.applies(row);
        boolean rule = result.remove("rule_request") != null && visible;
        if (!visible) result.remove("group_id");
        result.put("purpose", exam ? ExamRegistration.PURPOSE : rule ? NOTICE_RULE : null);
        if (exam && row.containsKey("can_view") && "pending".equals(row.get("state"))) result.put("question", "");
        result.remove("exam_event");
        result.remove("exam_request");
        result.remove("can_view");
        return result;
    }

    void claim(long staff, String id) {
        change("""
            update community_help set staff_id=?,state='claimed',updated_at=?
            where id=? and recipient='staff' and state='pending'
            """, staff, now(), checkedId(id));
    }

    @Transactional
    public void reply(long staff, String id, String body) {
        var row = lockForReply(staff, checkedId(id));
        if (ExamRegistration.applies(row)) throw new ApiError(409, "请先核实报名记录，再发送核实结果");
        String clean = text(body, 500, true);
        if (Clarifications.hasPrivateText(clean)) throw new ApiError(400, "请去除答复中的个人信息");
        change("""
            update community_help set reply=?,read_at=null,updated_at=?
            where id=? and recipient='staff' and staff_id=? and state='claimed' and reply is null
            """, clean, now(), checkedId(id), staff);
    }

    @Transactional
    public Map<String, Object> verifyRegistration(long staff, String id) {
        String key = checkedId(id);
        return registration.verify(key, lockForReply(staff, key));
    }

    // MySQL locking reads preserve the matched row or missing key until the private reply commits.
    @Transactional(isolation = Isolation.SERIALIZABLE)
    public void replyRegistration(long staff, String id, String verificationId) {
        String key = checkedId(id);
        String reply = registration.checkedReply(key, lockForReply(staff, key), verificationId);
        change("""
            update community_help set reply=?,read_at=null,updated_at=?
            where id=? and recipient='staff' and staff_id=? and state='claimed' and reply is null
            """, reply, now(), key, staff);
    }

    private Map<String, Object> lockForReply(long staff, String id) {
        change("""
            update community_help set updated_at=?
            where id=? and recipient='staff' and staff_id=? and state='claimed' and reply is null
            """, now(), id, staff);
        var row = lookup(id);
        if (row.get("group_id") != null) throw new ApiError(409, "请从同规则求助组回复");
        return row;
    }

    void contact(long staff, String id) {
        change("""
            update community_help set contacted_at=?,updated_at=?
            where id=? and recipient='staff' and staff_id=? and state='claimed'
                  and callback_phone is not null and contacted_at is null
            """, now(), now(), checkedId(id), staff);
    }

    @Transactional
    public void complete(long staff, String id) {
        String key = checkedId(id);
        var row = lookup(key);
        if (row != null && number(row.get("staff_id")) == staff && ExamRegistration.applies(row) && row.get("reply") == null)
            throw new ApiError(409, "请先向居民发送核实结果");
        change("""
            update community_help set state='completed',updated_at=?
            where id=? and recipient='staff' and staff_id=? and state='claimed'
                  and (contacted_at is not null or reply is not null)
            """, now(), key, staff);
    }

    void read(long user, String id) {
        String key = checkedId(id);
        int changed = db.update("""
            update community_help set read_at=coalesce(read_at,?)
            where id=? and ((recipient='family' and family_id=?) or (resident_id=? and reply is not null))
            """, now(), key, user, user);
        if (changed == 0) throw new ApiError(404, "消息不存在");
    }

    @Transactional
    public void heard(long user, String id) {
        String key = checkedId(id);
        int changed = db.update("""
            update community_help set read_at=coalesce(read_at,?)
            where id=? and resident_id=? and recipient='staff' and reply is not null
            """, now(), key, user);
        if (changed == 0) throw new ApiError(404, "答复不存在");
        if (db.queryForList("select 1 from community_help_listening where help_id=?", key).isEmpty())
            db.update("insert into community_help_listening(help_id,heard_at) values (?,?)", key, now());
    }

    public String speechText(long user, String id) {
        var row = replyForUser(user, id);
        if (ExamRegistration.applies(row))
            return "关于公告：" + row.get("notice_title") + "。工作人员回复：" + row.get("reply");
        String question = (String) row.get("question");
        String statement = question.isBlank() ? "这次求助没有附上问题。" :
                Clarifications.hasPrivateText(question) ? "原问题涉及个人信息，请在消息里查看文字。" :
                        "你问的是：" + question + (question.matches("(?s).*[。！？.!?]$") ? "" : "。");
        return "关于公告：" + row.get("notice_title") + "。" + statement + "社区回复：" + row.get("reply");
    }

    private Map<String, Object> replyForUser(long user, String id) {
        return db.queryForList("""
            select h.notice_title,h.question,h.reply,h.recipient,
            """ + EXAM_FIELDS + """
            from community_help h
            where h.id=? and h.resident_id=? and h.recipient='staff' and h.reply is not null
            """, checkedId(id), user).stream().findFirst()
                .orElseThrow(() -> new ApiError(404, "答复不存在"));
    }

    private void change(String sql, Object... params) {
        if (db.update(sql, params) != 1) throw new ApiError(409, "当前状态或处理人已变更，请刷新列表");
    }

    static String text(String value, int length, boolean required) {
        String cleaned = value == null ? "" : value.strip();
        if (cleaned.length() > length || (required && cleaned.isBlank()))
            throw new ApiError(400, "请核对文字内容和长度上限");
        return cleaned;
    }

    static String now() { return Instant.now().toString(); }

    static long number(Object value) { return value instanceof Number n ? n.longValue() : -1; }

    static String checkedId(String id) {
        try {
            if (id != null && UUID.fromString(id).toString().equals(id)) return id;
        } catch (IllegalArgumentException invalidId) {
            throw new ApiError(400, "消息编号无效");
        }
        throw new ApiError(400, "消息编号无效");
    }
}





