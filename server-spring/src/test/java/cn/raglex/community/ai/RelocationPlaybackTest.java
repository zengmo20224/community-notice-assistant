package cn.raglex.community.ai;

import cn.raglex.community.shared.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.sqlite.SQLiteDataSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RelocationPlaybackTest {
    @Test void sameEvidenceForFallbackApprovedAndQueueWithoutEditingHistory() throws Exception {
        var sqlite=new SQLiteDataSource();
        sqlite.setUrl("jdbc:sqlite::memory:");
        try(var connection=new SingleConnectionDataSource(sqlite.getConnection(),true)) {
            new ResourceDatabasePopulator(new ClassPathResource("db/schema.sql"),
                new ClassPathResource("db/brief-review-schema.sql")).execute(connection);
            var db=new JdbcTemplate(connection);
            var json=new ObjectMapper();
            var tokens=new Tokens(json);
            var sources=new PublicSources(db,json);
            var model=mock(DeepSeek.class);
            var briefs=new SeniorBriefs(db,json,sources,tokens,model,new Limits(),
                new TransactionTemplate(new DataSourceTransactionManager(connection)),new NoticeTexts(db,model));
            var speech=new SpeechEvidence(tokens,sources,briefs,null);
            db.update("insert into users(id,username,email,password_hash,is_active,role) values(1,'admin','a@b','x',1,'admin')");
            db.update("insert into community_notices(id,owner_id,revision,draft_version,published_version,withdrawn) values(5,1,2,1,1,0)");
            String body="""
                新城社区工作站将搬迁至新址办公。
                新办公地址：
                1. 幸福花园5栋2楼（便民服务站；业务包括：民政、装修报备等）
                2. 幸福花园3栋1楼（社区网格组，业务包括：人口信息登记、出租屋管理等）
                启用日期：2026年9月28日
                办公时间：周一至周五9:00-12:00；14:00-18:00（法定节假日除外）
                """;
            db.update("insert into community_notice_versions(notice_id,version,title,category,body,summary,explanation,rules,published_at) "
                +"values(5,1,'历史公告：办公地址搬迁','社区服务',?,'','','[]','2026-10-20T00:00:00Z')",body);
            var fallback=briefs.payload(5,false);
            assertEquals("not_generated",fallback.get("status"));
            assertEquals("source_extract",fallback.get("intro_mode"));
            assertFalse(fallback.containsKey("brief_hash"));
            assertEquals(fallback.get("intro_text"),speech.validate(5,(String)fallback.get("intro_token")));
            assertEquals(fallback.get("speech_text"),speech.validate(5,(String)fallback.get("speech_token")));
            var doc=sources.notice(5);
            var approvedPoints=BriefEvidence.sentences(doc).stream().map(sentence -> Map.of(
                "quote",sentence.quote(),"text",sentence.quote(),
                "citations",List.of(Evidence.citation(doc,sentence.paragraph(),sentence.full())))).toList();
            String stored=json.writeValueAsString(approvedPoints);
            db.update("insert into community_senior_briefs(notice_id,version,status,attempt,points,approved_by) values(5,1,'approved',?,?,1)",
                "01234567890123456789012345678901",stored);
            var approved=briefs.payload(5,false);
            assertEquals("approved",approved.get("status"));
            assertEquals("source_extract",approved.get("intro_mode"));
            assertEquals(fallback.get("intro_text"),approved.get("intro_text"));
            assertEquals(approved.get("intro_text"),speech.validate(5,(String)approved.get("intro_token")));
            assertFalse(speech.isApprovedBrief((String)approved.get("intro_token")));
            assertTrue(speech.isApprovedBrief((String)approved.get("speech_token")));
            assertEquals(approved.get("speech_text"),speech.validate(5,(String)approved.get("speech_token")));
            var queue=speech.approvedCurrentBrief(5,1);
            assertEquals(approved.get("intro_text"),queue.get("speech_text"));
            assertEquals(queue.get("speech_text"),speech.validate(5,(String)queue.get("speech_token")));
            assertFalse(speech.isApprovedBrief((String)queue.get("speech_token")));
            assertEquals(stored,db.queryForObject("select points from community_senior_briefs where notice_id=5",String.class));
            assertEquals(body,db.queryForObject("select body from community_notice_versions where notice_id=5",String.class));
            assertEquals(0,db.queryForObject("select count(*) from community_senior_brief_approvals",Integer.class));
        }
    }
}
