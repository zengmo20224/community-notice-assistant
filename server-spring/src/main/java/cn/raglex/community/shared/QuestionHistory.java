package cn.raglex.community.shared;

import cn.raglex.community.clarify.Clarifications;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class QuestionHistory {
    private static final String RESIDENT_RECORDS = """
        select q.id,q.notice_id,q.version,v.title,q.question,q.answer,q.status,q.created_at,e.citations as stored_citations
        from community_qa_records q left join community_qa_evidence e on q.id=e.record_id
        left join community_notice_versions v on v.notice_id=q.notice_id and v.version=q.version
        where q.user_id=?
        """;
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final Clarifications clarifications;

    public QuestionHistory(JdbcTemplate db, ObjectMapper json, Clarifications clarifications) {
        this.db = db;
        this.json = json;
        this.clarifications = clarifications;
    }

    private String key(long id, int version, String signature, String question, String building, String date) {
        try {
            byte[] input = json.writeValueAsBytes(List.of(id, version, signature, question.strip(), building, date));
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input));
        } catch (Exception e) { throw new IllegalStateException("无法标记问答版本", e); }
    }

    public Map<String,Object> cached(long id, int version, String signature, String question, String building, String date) {
        String key = key(id,version,signature,question,building,date);
        var rows = db.queryForList("select response from community_qa_cache where cache_key=? and valid_until>?",
            String.class,key,Instant.now().getEpochSecond());
        if (rows.isEmpty()) return null;
        try {
            Map<String,Object> response = json.readValue(rows.get(0), new TypeReference<>() {});
            return response != null && !hasFormalEvidence(response) ? response : null;
        }
        catch (java.io.IOException invalid) { return null; }
    }

    private static boolean hasFormalEvidence(Map<?,?> response) {
        return formalSource(response) || response.get("citations") instanceof List<?> refs
                && refs.stream().anyMatch(ref -> ref instanceof Map<?,?> citation && formalSource(citation));
    }

    private static boolean formalSource(Map<?,?> evidence) {
        return "staff_clarification".equals(evidence.get("basis"))
                || evidence.containsKey("clarification_id") || evidence.containsKey("clarification");
    }

    @org.springframework.transaction.annotation.Transactional
    public void record(Long userId, long id, int version, String signature, String question, String building, String date, Map<String,Object> response) {
        String answer = Objects.toString(response.getOrDefault("answer",response.get("message")), "");
        String status = Objects.toString(response.get("status"), "");
        if (Clarifications.hasPrivateText(question) || Clarifications.hasPrivateText(answer) || Clarifications.hasPrivateText(building)) return;
        if (question.length() > 500 || status.length() > 40) return;
        var keys = new org.springframework.jdbc.support.GeneratedKeyHolder();
        db.update(connection -> {
            var st=connection.prepareStatement("insert into community_qa_records(user_id,notice_id,version,question,answer,status,created_at) values(?,?,?,?,?,?,?)",java.sql.Statement.RETURN_GENERATED_KEYS);
            st.setObject(1,userId); st.setLong(2,id); st.setInt(3,version);
            st.setString(4,question); st.setString(5,answer); st.setString(6,status);
            st.setString(7,Instant.now().toString());
            return st;
        },keys);
        storeEvidence(keys.getKey().longValue(), id, version, response);
        if ("service_status".equals(response.get("basis")) || hasFormalEvidence(response) || !status.equals("answered") || !(response.get("citations") instanceof List<?> refs) || refs.isEmpty()) return;
        if (refs.stream().anyMatch(obj -> !(obj instanceof Map<?,?> ref) || !String.valueOf(id).equals(String.valueOf(ref.get("notice_id")))
            || !String.valueOf(version).equals(String.valueOf(ref.get("version"))))) return;
        var safe = new LinkedHashMap<String,Object>();
        for (String field : List.of("status","message","answer","citations","basis"))
            if (response.containsKey(field)) safe.put(field,response.get(field));
        try {
            String cacheKey = key(id,version,signature,question,building,date);
            long now = Instant.now().getEpochSecond();
            String result = json.writeValueAsString(safe);
            db.update("delete from community_qa_cache where cache_key=? and valid_until<=?",cacheKey,now);
            db.update("insert into community_qa_cache(cache_key,response,valid_until) select ?,?,? where not exists(select 1 from community_qa_cache where cache_key=?)",cacheKey,result,now+86400,cacheKey);
        } catch (DuplicateKeyException alreadyCached) { /* Parallel requests may share one validated answer. */ }
        catch (com.fasterxml.jackson.core.JsonProcessingException invalid) { throw new IllegalStateException(invalid); }
    }

    private void storeEvidence(long recordId, long id, int version, Map<String,Object> response) {
        List<?> citations = response.get("citations") instanceof List<?> refs ? refs : List.of();
        var paragraphs = citations.stream().filter(Map.class::isInstance).map(item -> (Map<?,?>) item)
            .filter(item -> sameNumber(item.get("notice_id"), id) && sameNumber(item.get("version"), version))
            .map(item -> Map.of("notice_id",id,"version",version,"paragraph",Objects.toString(item.get("paragraph"),""),
                "text",Objects.toString(item.get("text"),""))).toList();

        Object evidence = paragraphs;
        if ("staff_clarification".equals(response.get("basis")) || response.containsKey("clarification_id")) {
            var official = clarificationEvidence(id, version, response);
            if (official.isEmpty()) return;
            evidence = Map.of("basis","staff_clarification","clarification",official,"background_citations",paragraphs);
        } else if (paragraphs.isEmpty()) {
            return;
        }
        try {
            db.update("insert into community_qa_evidence(record_id,citations) values(?,?)",
                recordId, json.writeValueAsString(evidence));
        } catch (com.fasterxml.jackson.core.JsonProcessingException invalid) {
            throw new IllegalStateException("问答出处保存失败", invalid);
        }
    }

    private static Map<String,Object> clarificationEvidence(long id, int version, Map<String,Object> response) {
        if (!(response.get("clarification") instanceof Map<?,?> source)
                || !(source.get("id") instanceof Number sourceId) || sourceId.longValue() <= 0
                || !sameNumber(response.get("clarification_id"), sourceId.longValue())
                || !sameNumber(source.get("notice_id"), id) || !sameNumber(source.get("version"), version))
            return Map.of();
        return Map.of("id",sourceId.longValue(),"notice_id",id,"version",version,
            "title",Objects.toString(source.get("title"),""),
            "standard_question",Objects.toString(source.get("standard_question"),""),
            "answer",Objects.toString(source.get("answer"),""),
            "href","/notices/"+id+"?version="+version+"&clarification="+sourceId.longValue());
    }

    private static boolean sameNumber(Object value, long expected) {
        return value instanceof Number number && number.longValue() == expected;
    }

    public List<Map<String,Object>> mine(long user) {
        return residentEvidence(db.queryForList(RESIDENT_RECORDS + " order by q.id desc limit 100", user));
    }

    public Map<String,Object> mine(long user, long id) {
        return residentEvidence(db.queryForList(RESIDENT_RECORDS + " and q.id=?", user, id)).stream()
                .findFirst().orElseThrow(() -> new ApiError(404, "问答记录不存在"));
    }

    private List<Map<String,Object>> residentEvidence(List<Map<String,Object>> rows) {
        var statuses = new HashMap<Map<?,?>,String>();
        return withEvidence(rows).stream().map(row -> {
            if (!(row.get("clarification") instanceof Map<?,?> snapshot)) return row;
            var result = new LinkedHashMap<>(row);
            result.put("clarification_status", statuses.computeIfAbsent(snapshot, this::clarificationStatus));
            return result;
        }).toList();
    }

    private String clarificationStatus(Map<?,?> snapshot) {
        if (!(snapshot.get("notice_id") instanceof Number notice)
                || !(snapshot.get("version") instanceof Number version)
                || !(snapshot.get("id") instanceof Number id)) return "unavailable";
        return clarifications.historicalStatus(notice.longValue(), version.longValue(), id.longValue(),
                Objects.toString(snapshot.get("title"), ""), Objects.toString(snapshot.get("standard_question"), ""),
                Objects.toString(snapshot.get("answer"), ""));
    }

    private List<Map<String,Object>> withEvidence(List<Map<String,Object>> rows) {
        return rows.stream().map(row -> {
            Map<String,Object> result=new LinkedHashMap<>(row);
            Object raw=result.remove("stored_citations");
            try {
                Object evidence = raw==null ? List.of() : json.readValue(raw.toString(), Object.class);
                result.put("citations", evidence instanceof List<?> paragraphs ? paragraphs : List.of());
                if (evidence instanceof Map<?,?> official && "staff_clarification".equals(official.get("basis"))) {
                    result.put("basis", official.get("basis"));
                    result.put("clarification", official.get("clarification"));
                    result.put("background_citations", official.get("background_citations"));
                }
            }
            catch(java.io.IOException invalid){throw new IllegalStateException("问答出处读取失败",invalid);}
            return result;
        }).toList();
    }
    public Map<String,Object> staff(Long noticeId) {
        String scope = noticeId==null ? "" : " where q.notice_id=?";
        Object[] args = noticeId==null ? new Object[]{} : new Object[]{noticeId};
        var records=withEvidence(db.queryForList("select q.id,q.notice_id,q.version,v.title,q.question,q.answer,q.status,q.created_at,e.citations as stored_citations from community_qa_records q left join community_qa_evidence e on q.id=e.record_id join community_notice_versions v on v.notice_id=q.notice_id and v.version=q.version"+scope+" order by q.id desc limit 100",args));
        var frequent=db.queryForList("select q.notice_id,q.version,q.question,count(*) as occurrences from community_qa_records q"+scope+" group by q.notice_id,q.version,q.question order by occurrences desc,q.notice_id,q.question limit 20",args);
        return Map.of("records",records,"frequent",frequent);
    }
}
