package cn.raglex.community.storage;

import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import static org.assertj.core.api.Assertions.*;

class CoverageStorageTest {
    @TempDir Path temp;

    @Test
    void readOnlyBackupIncludesWalAndNeverOverwritesExistingAudio() throws Exception {
        Path source = temp.resolve("voice.sqlite3");
        Path copy = temp.resolve("migration").resolve("copy.sqlite3");
        try (var writer = DriverManager.getConnection("jdbc:sqlite:" + source);
             var setup = writer.createStatement()) {
            setup.execute("PRAGMA journal_mode=WAL");
            setup.execute("PRAGMA wal_autocheckpoint=0");
            setup.execute("CREATE TABLE clips(digest TEXT PRIMARY KEY,audio TEXT NOT NULL)");
            setup.execute("INSERT INTO clips VALUES ('approved','SUQz')");
            DatabaseFiles.snapshot(source, copy);
            setup.execute("INSERT INTO clips VALUES ('later','SUQ4')");
            assertThatThrownBy(() -> DatabaseFiles.snapshot(source, copy)).isInstanceOf(FileAlreadyExistsException.class);
            try (var reader = DatabaseFiles.readOnly(copy);
                 var rows = reader.createStatement().executeQuery("SELECT digest,audio FROM clips")) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getString("audio")).isEqualTo("SUQz");
                assertThat(rows.next()).isFalse();
            }
        }
        assertThat(Files.isRegularFile(copy)).isTrue();
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "RAGLEX_MYSQL_MIGRATION_TEST", matches = "1")
    void demoSeedsIndependentMysqlAndTwoApprovedCacheClips() throws Exception {
        PrimaryDatabase.prepare(true);
        String configured = System.getenv("COMMUNITY_DB_URL");
        String catalog = "raglex_demo_" + UUID.randomUUID().toString().replace("-", "");
        String url = configured.replaceFirst("/raglex_demo_[a-zA-Z0-9_]+(?=\\?|$)", "/" + catalog);
        assertThat(url).isNotEqualTo(configured);
        try (var target = DriverManager.getConnection(url, System.getenv("COMMUNITY_DB_USER"),
                System.getenv("COMMUNITY_DB_PASSWORD"))) {
            new ResourceDatabasePopulator(new ClassPathResource("db/mysql.sql"),
                    new ClassPathResource("db/help-mysql.sql")).populate(target);
            var db = new JdbcTemplate(new SingleConnectionDataSource(target, true));
            Path path = temp.resolve("approved").resolve("audio.db");
            LocalSetup.seedDemo(target, path, UUID.randomUUID().toString());
            assertThat(db.queryForObject("SELECT username FROM users WHERE role='admin'", String.class)).isEqualTo("demo");
            assertThat(db.queryForObject("SELECT status FROM community_senior_briefs WHERE notice_id=6 AND version=2",
                    String.class)).isEqualTo("approved");
            assertThat(db.queryForObject("SELECT notice_id FROM community_exam_events", Integer.class)).isEqualTo(6);
            try (var cache = DatabaseFiles.readOnly(path);
                 var result = cache.createStatement().executeQuery("SELECT COUNT(*),MIN(LENGTH(audio)) FROM clips")) {
                assertThat(result.next()).isTrue();
                assertThat(result.getInt(1)).isEqualTo(2);
                assertThat(result.getInt(2)).isGreaterThan(50000);
            }
            assertThatThrownBy(() -> LocalSetup.seedDemo(target, path, UUID.randomUUID().toString()))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("已有社区数据");
        }
    }
}
