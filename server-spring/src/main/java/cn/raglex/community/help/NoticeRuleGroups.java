package cn.raglex.community.help;

import cn.raglex.community.ai.QuestionLanguage;
import cn.raglex.community.clarify.Clarifications;
import cn.raglex.community.shared.ApiError;
import cn.raglex.community.shared.PublicSources;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import static cn.raglex.community.help.ResidentHelp.*;

@Service
public class NoticeRuleGroups {
    private static final String GROUPS = """
        select g.*, (select count(*) from community_help_rule_requests r where r.group_id=g.id) as member_count
        from community_help_rule_groups g where g.staff_id=?
        """;
    private final JdbcTemplate db;
    private final PublicSources sources;
    private final Clarifications clarifications;

    NoticeRuleGroups(JdbcTemplate db, PublicSources sources, Clarifications clarifications) {
        this.db = db;
        this.sources = sources;
        this.clarifications = clarifications;
    }

    List<Map<String, Object>> list(long staff) {
        return db.queryForList(GROUPS + " order by g.created_at desc, g.id desc", staff)
            .stream().map(NoticeRuleGroups::view).toList();
    }

    @Transactional(isolation = Isolation.SERIALIZABLE)
    public Map<String, Object> create(long staff, List<String> ids, String question) {
        String subject = ruleQuestion(question);
        if (ids == null || ids.size() < 2 || ids.size() > 10 || new HashSet<>(ids).size() != ids.size())
            throw new ApiError(400, "请选择 2 至 10 条不同居民的同规则求助");
        var members = ids.stream().map(ResidentHelp::checkedId).sorted().map(id -> eligibleMember(id, staff)).toList();
        var first = members.getFirst();
        if (members.stream().map(row -> row.get("resident_id")).distinct().count() != ids.size()
                || !members.stream().allMatch(row -> sameNotice(first, row)))
            throw new ApiError(409, "仅可合并不同居民围绕同一通知版本的同规则求助");
        checkScope(first);

        String groupId = UUID.randomUUID().toString();
        db.update("""
            insert into community_help_rule_groups
            (id,notice_id,notice_version,sources_signature,notice_title,staff_id,question,created_at)
            values (?,?,?,?,?,?,?,?)
            """, groupId, first.get("notice_id"), first.get("notice_version"), first.get("sources_signature"),
            first.get("notice_title"), staff, subject, now());
        for (var member : members) attach(staff, groupId, member.get("id"));
        return view(group(staff, groupId));
    }

    private Map<String, Object> eligibleMember(String id, long staff) {
        return db.queryForList("""
            select h.* from community_help h join community_help_rule_requests r on r.help_id=h.id
            where h.id=? and r.group_id is null and h.recipient='staff' and h.callback_phone is null
              and h.reply is null and (h.state='pending' or (h.state='claimed' and h.staff_id=?))
              and not exists (select 1 from community_help_exam_checks c where c.help_id=h.id)
            """, id, staff).stream().findFirst()
            .orElseThrow(() -> new ApiError(409, "所选求助已处理或不属于公开办理规则"));
    }

    private void attach(long staff, String groupId, Object helpId) {
        int assigned = db.update("""
            update community_help set staff_id=?,state='claimed',updated_at=?
            where id=? and reply is null and (state='pending' or (state='claimed' and staff_id=?))
            """, staff, now(), helpId, staff);
        int linked = db.update("""
            update community_help_rule_requests set group_id=? where help_id=? and group_id is null
            """, groupId, helpId);
        if (assigned != 1 || linked != 1) throw changed();
    }

    @Transactional(isolation = Isolation.SERIALIZABLE)
    public Map<String, Object> reply(long staff, String id, String body) {
        String clean = publicText(body);
        var group = group(staff, id);
        if (clean.equals(group.get("reply"))) return view(group);
        if (group.get("reply") != null) throw changed();
        checkScope(group);
        if (db.update("update community_help_rule_groups set reply=? where id=? and staff_id=? and reply is null",
                clean, id, staff) != 1) throw changed();
        int replies = db.update("""
            update community_help set reply=?,state='completed',read_at=null,updated_at=?
            where id in (select help_id from community_help_rule_requests where group_id=?)
              and staff_id=? and state='claimed' and reply is null
            """, clean, now(), id, staff);
        if (replies != number(group.get("member_count"))) throw changed();
        return view(group(staff, id));
    }

    @Transactional(isolation = Isolation.SERIALIZABLE)
    public Map<String, Object> clarification(long staff, String id) {
        var group = group(staff, id);
        if (group.get("reply") == null) throw new ApiError(409, "请先向居民发送合并回复");
        if (group.get("clarification_id") instanceof Number existing) return clarifications.staffItem(existing.longValue());
        checkScope(group);
        long rootId = clarificationRequest(group, id, ruleQuestion((String) group.get("question")));
        Map<String, Object> root = clarifications.staffItem(rootId);
        var aliases = db.queryForList("""
            select h.id,h.question from community_help h
            join community_help_rule_requests r on r.help_id=h.id where r.group_id=? order by h.id
            """, id);
        for (var alias : aliases) root = attachAlias(group, root, alias);
        if (db.update("update community_help_rule_groups set clarification_id=? where id=? and clarification_id is null",
                rootId, id) != 1) throw changed();
        return root;
    }

    private Map<String, Object> attachAlias(Map<String, Object> group, Map<String, Object> root, Map<String, Object> alias) {
        String requestId = UUID.nameUUIDFromBytes(("community-rule-alias:" + alias.get("id"))
            .getBytes(StandardCharsets.UTF_8)).toString();
        long id = clarificationRequest(group, requestId, ruleQuestion((String) alias.get("question")));
        return clarifications.merge(number(root.get("id")), Map.of("source_id", id,
            "expected_revision", root.get("revision"), "source_expected_revision", 1));
    }

    private long clarificationRequest(Map<String, Object> group, String requestId, String question) {
        return number(clarifications.submit(number(group.get("notice_id")), Map.of(
            "request_id", requestId, "version", group.get("notice_version"), "question", question,
            "sources_signature", group.get("sources_signature"), "confirmed_redacted", true)).get("id"));
    }

    private void checkScope(Map<String, Object> row) {
        var notice = sources.notice(number(row.get("notice_id")));
        if (number(notice.get("version")) != number(row.get("notice_version"))
            || !row.get("sources_signature").equals(notice.get("sources_signature")))
            throw new ApiError(409, "通知或更正已更新，请核对后处理");
    }

    private Map<String, Object> group(long staff, String id) {
        return db.queryForList(GROUPS + " and g.id=?", staff, checkedId(id)).stream().findFirst()
            .orElseThrow(() -> new ApiError(404, "同规则求助组不存在"));
    }

    private static Map<String, Object> view(Map<String, Object> row) {
        var view = new LinkedHashMap<>(row);
        view.remove("staff_id");
        view.put("assigned_to_me", 1);
        view.put("state", row.get("reply") == null ? "pending" : "replied");
        return view;
    }

    private static boolean sameNotice(Map<String, Object> first, Map<String, Object> row) {
        return first.get("notice_id").equals(row.get("notice_id"))
            && first.get("notice_version").equals(row.get("notice_version"))
            && first.get("sources_signature").equals(row.get("sources_signature"));
    }

    private static String ruleQuestion(String value) {
        String clean = publicText(value);
        if (QuestionLanguage.personalStatus(clean)) throw new ApiError(400, "请填写通用办理问题");
        return clean;
    }

    private static String publicText(String value) {
        String clean = text(value, 500, true);
        if (Clarifications.hasPrivateText(clean) || clean.indexOf(0) >= 0)
            throw new ApiError(400, "请移除个人信息并核对内容");
        return clean;
    }

    private static ApiError changed() {
        return new ApiError(409, "同规则求助组已处理，请刷新列表");
    }
}
