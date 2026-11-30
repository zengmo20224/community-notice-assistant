package cn.raglex.community.shared;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.sqlite.SQLiteDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.core.io.ClassPathResource;
import static org.junit.jupiter.api.Assertions.*;

class PublicSourcesTest {
    @Test void correctionsAndWithdrawalInvalidatePreviouslyPublishedSources() throws Exception {
        var sqlite = new SQLiteDataSource();
        sqlite.setUrl("jdbc:sqlite::memory:");
        try (var ds = new SingleConnectionDataSource(sqlite.getConnection(), true)) {
            new ResourceDatabasePopulator(new ClassPathResource("db/schema.sql")).execute(ds);
            var db = new JdbcTemplate(ds);
            db.update("insert into users(id,username,email,password_hash,role,is_active,created_at) values(1,'a','a@b','x','admin',1,'now')");
            for(int id=1;id<=2;id++){
                db.update("insert into community_notices(id,owner_id,revision,draft_version,published_version,withdrawn,parent_notice_id) values(?,1,1,1,1,0,?)",id,id==1?null:1);
                db.update("insert into community_notice_versions(notice_id,version,title,category,body,summary,explanation,rules,published_at,parent_version) values(?,1,'公告','健康','第一段\n\n第二段','','','[]','2026-11-20',?)",id,id==1?null:1);
            }
            var sources=new PublicSources(db,new ObjectMapper());
            assertEquals(2,sources.documents(2).size());
            assertEquals(sources.signature(1),sources.signature(2));
            String before=sources.signature(1);
            db.update("update community_notices set withdrawn=1 where id=2");
            assertNotEquals(before,sources.signature(1));
            assertThrows(ApiError.class,()->sources.notice(2));
            assertEquals(1,sources.documents(1).size());
        }
    }
}
