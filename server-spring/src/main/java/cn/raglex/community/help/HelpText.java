package cn.raglex.community.help;

import cn.raglex.community.clarify.Clarifications;
import cn.raglex.community.shared.ApiError;
import cn.raglex.community.shared.PublicSources;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
class HelpText {
    private final JdbcTemplate db;
    private final PublicSources sources;

    HelpText(JdbcTemplate db, PublicSources sources) {
        this.db = db;
        this.sources = sources;
    }

    List<Map<String, Object>> templates(long staff) {
        return db.queryForList("select id,body from community_help_templates where staff_id=? order by body limit 30", staff);
    }

    void saveTemplate(long staff, String body) {
        String clean = reusable(body, 500);
        Long count = db.queryForObject("select count(*) from community_help_templates where staff_id=?", Long.class, staff);
        if (count != null && count >= 30) throw new ApiError(409, "最多保存 30 条常用答复");
        db.update("insert into community_help_templates (id,staff_id,body) values (?,?,?)", id(), staff, clean);
    }

    void deleteTemplate(long staff, String id) {
        db.update("delete from community_help_templates where id=? and staff_id=?", ResidentHelp.checkedId(id), staff);
    }

    List<Map<String, Object>> faq(long notice) {
        var current = sources.notice(notice);
        return db.queryForList("""
            select id,question,answer,published_at from community_help_faq
            where notice_id=? and notice_version=? and sources_signature=? order by published_at desc limit 50
            """, notice, current.get("version"), current.get("sources_signature"));
    }

    void publish(long staff, long notice, long version, String signature, String question, String answer) {
        var current = sources.notice(notice);
        if (ResidentHelp.number(current.get("version")) != version || !java.util.Objects.equals(current.get("sources_signature"), signature))
            throw new ApiError(409, "公告版本已更新，请根据最新安排重新编写");
        db.update("""
            insert into community_help_faq (id,notice_id,notice_version,sources_signature,staff_id,question,answer,published_at)
            values (?,?,?,?,?,?,?,?)
            """, id(), notice, version, current.get("sources_signature"), staff, reusable(question, 160),
                reusable(answer, 500), ResidentHelp.now());
    }

    void withdraw(long notice, String id) {
        db.update("delete from community_help_faq where id=? and notice_id=?", ResidentHelp.checkedId(id), notice);
    }

    private static String id() { return UUID.randomUUID().toString(); }

    private static String reusable(String body, int length) {
        String clean = ResidentHelp.text(body, length, true);
        if (Clarifications.hasPrivateText(clean)) throw new ApiError(400, "请先去除个人信息");
        return clean;
    }
}

