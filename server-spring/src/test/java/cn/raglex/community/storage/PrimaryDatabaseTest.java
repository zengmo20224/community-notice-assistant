package cn.raglex.community.storage;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import static org.assertj.core.api.Assertions.*;

class PrimaryDatabaseTest {
    @Test
    void upgradesUnreferencedCorrectionsWithoutInventingAnOriginalParagraph() throws Exception {
        try (var connection = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            var database = template(connection);
            database.execute("CREATE TABLE community_brief_corrections (old_text TEXT)");
            database.update("INSERT INTO community_brief_corrections(old_text) VALUES(?)","待核对");
            PrimaryDatabase.ensureCorrectionParagraph(connection);
            PrimaryDatabase.ensureCorrectionParagraph(connection);
            assertThat(database.queryForObject("SELECT old_text FROM community_brief_corrections", String.class)).isEqualTo("待核对");
            assertThat(database.queryForObject("SELECT source_paragraph FROM community_brief_corrections", Integer.class)).isNull();
        }
    }

    @TempDir
    Path temporary;

    @Test
    @EnabledIfEnvironmentVariable(named = "RAGLEX_MYSQL_MIGRATION_TEST", matches = "1")
    void rollsBackBadImportThenMigratesLegacyRowsAndReferencesExactlyOnce() throws Exception {
        Path source = temporary.resolve("legacy.sqlite3");
        populateSource(source);
        byte[] before = Files.readAllBytes(source);
        try (Connection target = PrimaryDatabase.open()) {
            PrimaryDatabase.requireDemo(target);
            new ResourceDatabasePopulator(new ClassPathResource("db/mysql.sql")).populate(target);
            JdbcTemplate mysql = template(target);
            assertThatThrownBy(() -> PrimaryDatabase.withLock(target, () -> PrimaryDatabase.migrate(target, source)))
                    .isInstanceOf(SQLException.class);
            assertThat(mysql.queryForObject("SELECT count(*) FROM users", Long.class)).isZero();
            assertThat(mysql.queryForObject("SELECT count(*) FROM community_migrations", Long.class)).isZero();
            assertThat(Files.readAllBytes(source)).isEqualTo(before);

            try (var connection = DriverManager.getConnection("jdbc:sqlite:" + source)) {
                template(connection).update("UPDATE community_notice_versions SET rules='[]' WHERE notice_id=9 AND version=1");
            }
            byte[] valid = Files.readAllBytes(source);
            PrimaryDatabase.withLock(target, () -> {
                Map<String, Long> counts = PrimaryDatabase.migrate(target, source);
                assertThat(counts).containsEntry("community_notices", 2L)
                        .containsEntry("community_clarification_requests", 2L)
                        .containsEntry("community_senior_briefs", 1L);
                assertThat(PrimaryDatabase.migrate(target, temporary.resolve("no-source.sqlite3"))).isEmpty();
            });
            assertThat(Files.readAllBytes(source)).isEqualTo(valid);
            assertThat(mysql.queryForObject("SELECT parent_notice_id FROM community_notices WHERE id=1", Integer.class))
                    .isEqualTo(9);
            assertThat(mysql.queryForObject("SELECT merged_into_id FROM community_clarification_requests WHERE id=5", Integer.class))
                    .isEqualTo(20);
            assertThat(mysql.queryForObject("SELECT username FROM users WHERE id=4", String.class)).isEqualTo("迁移账号");
            assertThat(mysql.queryForObject("SELECT issuer FROM community_notice_versions WHERE notice_id=9 AND version=1", String.class))
                    .isNull();
            assertThat(mysql.queryForObject("SELECT count(*) FROM community_migrations", Long.class)).isEqualTo(1);
        }
    }

    private static void populateSource(Path source) throws Exception {
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + source)) {
            new ResourceDatabasePopulator(new ClassPathResource("db/schema.sql")).populate(connection);
            JdbcTemplate sqlite = template(connection);
            sqlite.execute("ALTER TABLE community_notice_versions DROP COLUMN issuer");
            sqlite.execute("ALTER TABLE community_notice_versions DROP COLUMN effective_at");
            sqlite.update("""
                    INSERT INTO users(id,username,email,password_hash,is_active,role,created_at)
                    VALUES(4,'迁移账号','migration@example.invalid','fixture',1,'admin','2026-11-23')
                    """);
            sqlite.update("""
                    INSERT INTO community_notices(id,owner_id,revision,draft_version,published_version,withdrawn,parent_notice_id)
                    VALUES(9,4,1,1,1,0,NULL),(1,4,1,1,1,0,9)
                    """);
            sqlite.update("""
                    INSERT INTO community_notice_versions(notice_id,version,title,category,body,summary,explanation,rules,published_at,parent_version)
                    VALUES(9,1,'原通知','活动','正文','','','invalid json','2026-11-23',NULL),
                          (1,1,'更正','活动','更正正文','','','[]','2026-11-24',1)
                    """);
            sqlite.update("""
                    INSERT INTO community_clarification_requests(id,request_id,notice_id,notice_version,sources_signature,question,
                    building,target_date,created_at,status,revision,merged_into_id)
                    VALUES(20,'primary',9,1,'scope','在哪里？','','','2026-11-23','pending',1,NULL),
                          (5,'alias',9,1,'scope','地点在哪？','','','2026-11-23','merged',1,20)
                    """);
            sqlite.update("""
                    INSERT INTO community_senior_briefs(notice_id,version,status,attempt,points,approved_by)
                    VALUES(9,1,'approved','test-attempt','[]',4)
                    """);
        }
    }

    private static JdbcTemplate template(Connection connection) {
        return new JdbcTemplate(new SingleConnectionDataSource(connection, true));
    }
}
