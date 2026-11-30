package cn.raglex.community.help;

import cn.raglex.community.ai.QuestionLanguage;
import cn.raglex.community.shared.ApiError;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

final class ExamRegistration {
    static final String PURPOSE = "exam_registration";

    private final JdbcTemplate db;

    ExamRegistration(JdbcTemplate db) {
        this.db = db;
    }

    boolean available(long noticeId) {
        return !db.queryForList("select notice_id from community_exam_events where notice_id=?", noticeId).isEmpty();
    }

    void declare(String helpId) {
        db.update("insert into community_help_exam_checks(help_id) values (?)", helpId);
    }

    static boolean applies(Map<String, Object> row) {
        return "staff".equals(row.get("recipient")) && (ResidentHelp.number(row.get("exam_request")) == 1
            || ResidentHelp.number(row.get("exam_event")) == 1
                && QuestionLanguage.registrationStatus((String) row.get("question")));
    }

    Map<String, Object> verify(String id, Map<String, Object> row) {
        if (!applies(row)) throw new ApiError(409, "这条求助不属于体检报名核实");
        String status = currentStatus(row);
        if (ResidentHelp.number(row.get("exam_request")) != 1) declare(id);
        String verifiedAt = ResidentHelp.now();
        String verificationId = UUID.randomUUID().toString();
        db.update("""
            update community_help_exam_checks set status=?,verified_at=?,verification_id=? where help_id=?
            """, status, verifiedAt, verificationId, id);
        return formatted(status, verifiedAt, verificationId);
    }

    String checkedReply(String id, Map<String, Object> row, String verificationId) {
        var result = result(id);
        if (result.isEmpty() || !result.get("verification_id").equals(verificationId))
            throw new ApiError(409, "核实结果已更新或尚未核实，请重新核实后再回复");
        if (!result.get("status").equals(currentStatus(row)))
            throw new ApiError(409, "报名记录有变动，请重新核实后再回复");
        return (String) result.get("reply_preview");
    }

    private String currentStatus(Map<String, Object> row) {
        boolean registered = !db.queryForList("""
            select 1 from community_exam_registrations where notice_id=? and resident_id=?
            """, row.get("notice_id"), row.get("resident_id")).isEmpty();
        return registered ? "registered" : "no_record";
    }

    Map<String, Object> result(String id) {
        return db.query("""
            select status,verified_at,verification_id from community_help_exam_checks
            where help_id=? and status is not null and verification_id is not null
            """, (rs, index) -> formatted(rs.getString("status"), rs.getString("verified_at"), rs.getString("verification_id")), id)
            .stream().findFirst().orElse(Map.of());
    }

    private static Map<String, Object> formatted(String status, String verifiedAt, String verificationId) {
        String reply = switch (status) {
            case "registered" -> "工作人员已查到您的本次体检报名记录，确认您已报名。";
            case "no_record" -> "目前没有查到您的本次体检报名记录，还需要工作人员进一步核实。";
            default -> throw new IllegalStateException("无效的体检报名核实状态");
        };
        return Map.of("status", status, "verified_at", verifiedAt, "verification_id", verificationId, "reply_preview", reply);
    }
}
