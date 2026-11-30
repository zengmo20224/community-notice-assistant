package cn.raglex.community.shared;

import cn.raglex.community.clarify.Clarifications;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.DriverManager;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import static org.junit.jupiter.api.Assertions.*;

class QuestionHistoryTest {
    private SingleConnectionDataSource data;
    private JdbcTemplate db;
    private QuestionHistory history;
    private Map<String,Object> reply;
    @BeforeEach void setup() throws Exception {
        data=new SingleConnectionDataSource(DriverManager.getConnection("jdbc:sqlite::memory:"),true);
        db=new JdbcTemplate(data);
        db.execute("create table community_qa_evidence(record_id integer primary key,citations text)");
        db.execute("create table community_qa_cache(cache_key text primary key,response text,valid_until integer)");
        db.execute("create table community_qa_records(id integer primary key,user_id integer,notice_id integer,version integer,question text,answer text,status text,created_at text)");
        db.execute("create table community_notice_versions(notice_id integer,version integer,title text)");
        db.execute("create table community_clarification_requests(id integer,notice_id integer,notice_version integer)");
        db.update("insert into community_notice_versions values(1,2,'公开通知')");
        var json = new ObjectMapper();
        history=new QuestionHistory(db,json,new Clarifications(db,new PublicSources(db,json),json,8));
        reply=Map.of("status","answered","answer","到社区大厅。","citations",List.of(Map.of("notice_id",1,"version",2,"paragraph",4)),"speech_token","private-token");
    }
    @AfterEach void close(){ data.destroy(); }
    @Test void recordsBelongToResidentAndStaffSeesCounts(){
        history.record(7L,1,2,"sig","去哪里","1号楼","2026-11-23",reply);
        history.record(8L,1,2,"sig","去哪里","1号楼","2026-11-23",reply);
        assertEquals(1,history.mine(7).size());
        assertTrue(history.mine(9).isEmpty());
        assertTrue(history.mine(7).get(0).get("citations").toString().contains("paragraph=4"));
        assertEquals(2,((List<?>)history.staff(1L).get("records")).size());
        assertEquals(0,((List<?>)history.staff(2L).get("records")).size());
        assertTrue(history.staff(null).get("frequent").toString().contains("occurrences=2"));
        var hit=history.cached(1,2,"sig","去哪里","1号楼","2026-11-23");
        assertFalse(hit.containsKey("speech_token"));
        assertNull(history.cached(1,2,"changed","去哪里","1号楼","2026-11-23"));
    }
    @Test void storesFormalSourceSeparatelyFromNoticeBackground(){
        var clarification=Map.of("id",9,"notice_id",1,"version",2,"title","正式补充说明",
            "standard_question","家属能代领登记表吗？","answer","家属可以代领登记表。");
        var clarified=new HashMap<>(reply);
        clarified.put("basis","staff_clarification");
        clarified.put("clarification_id",9);
        clarified.put("clarification",clarification);
        clarified.put("answer",clarification.get("answer"));
        history.record(7L,1,2,"sig","家属能代领登记表吗？","","",clarified);
        var record=history.mine(7).getFirst();
        assertEquals(List.of(),record.get("citations"));
        assertTrue(record.get("background_citations").toString().contains("paragraph=4"));
        var official=(Map<?,?>)record.get("clarification");
        assertEquals("/notices/1?version=2&clarification=9",official.get("href"));
        assertEquals(clarification.get("answer"),official.get("answer"));
        assertEquals("unavailable",record.get("clarification_status"));
        assertNull(history.cached(1,2,"sig","家属能代领登记表吗？","",""));
    }

    @Test void privateQuestionAndWithdrawableRepliesAreNeverCached(){
        history.record(7L,1,2,"sig","我叫张三，去哪","1号楼","",reply);
        assertTrue(history.mine(7).isEmpty());
        var clarified=new HashMap<>(reply);
        clarified.put("basis","staff_clarification");
        history.record(7L,1,2,"sig","去哪","1号楼","",clarified);
        assertNull(history.cached(1,2,"sig","去哪","1号楼",""));
    }

    @Test void olderCacheEntriesWithFormalEvidenceAreIgnored() throws Exception {
        String question = "去哪里";
        history.record(7L, 1, 2, "sig", question, "", "", reply);
        var json = new ObjectMapper();
        for (var formalFields : List.<Map<String,Object>>of(
                Map.of("basis", "staff_clarification"),
                Map.of("clarification_id", 9),
                Map.of("citations", List.of(Map.of("notice_id", 1, "version", 2, "clarification_id", 9))))) {
            var legacy = new HashMap<>(reply);
            legacy.putAll(formalFields);
            db.update("update community_qa_cache set response=?", json.writeValueAsString(legacy));
            assertNull(history.cached(1, 2, "sig", question, "", ""), formalFields.toString());
        }
    }
}
