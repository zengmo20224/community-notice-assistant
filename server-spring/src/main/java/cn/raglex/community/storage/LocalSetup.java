package cn.raglex.community.storage;

import cn.raglex.community.auth.StaffAuth;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.Console;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/** Local console tools. Staff passwords never go through HTTP setup endpoints or command-line parameters. */
public final class LocalSetup {
    private LocalSetup() {}

    public static void run(String task) throws Exception {
        Console terminal = System.console();
        if (terminal == null) {
            throw new IllegalStateException("请在本机交互终端设置工作人员账号或运行答辩演示");
        }
        if ("setup-admin".equals(task)) {
            setupAdmin(terminal);
            return;
        }

        byte[] random = new byte[18];
        new SecureRandom().nextBytes(random);
        String password = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        Arrays.fill(random, (byte) 0);
        try (Connection target = PrimaryDatabase.open()) {
            seedDemo(target, DatabaseFiles.configured("COMMUNITY_AUDIO_DATABASE", "./data/approved-brief-audio.sqlite3"), password);
        }
        terminal.printf("本次独立演示账号 demo%n临时密码 %s%n", password);
    }

    private static void setupAdmin(Console terminal) throws Exception {
        String entry = terminal.readLine("工作人员账号 [staff]：");
        if (entry == null) {
            return;
        }
        String username = entry.isBlank() ? "staff" : entry.strip();
        if (!username.matches("[\\p{L}\\p{N}_.-]{1,80}")) {
            throw new IllegalArgumentException("账号格式不正确");
        }
        char[] password = terminal.readPassword("新密码（12～128位）：");
        char[] confirmation = terminal.readPassword("再输入一次：");
        try {
            if (password == null || confirmation == null || password.length < 12 || password.length > 128 ||
                    !Arrays.equals(password, confirmation)) {
                throw new IllegalArgumentException("密码长度或确认不符合要求");
            }
            try (Connection target = PrimaryDatabase.open()) {
                PrimaryDatabase.withLock(target, () -> saveAccount(template(target), username, new String(password)));
            }
        } finally {
            if (password != null) {
                Arrays.fill(password, '\0');
            }
            if (confirmation != null) {
                Arrays.fill(confirmation, '\0');
            }
        }
        terminal.printf("工作人员账号已设置。%n");
    }

    static void seedDemo(Connection target, Path audioPath, String password) throws Exception {
        PrimaryDatabase.requireDemo(target);
        PrimaryDatabase.withLock(target, () -> {
            PrimaryDatabase.requireEmpty(target);
            target.setAutoCommit(false);
            try {
                JdbcTemplate db = template(target);
                int admin = saveAccount(db, "demo", password);
                JsonNode fixture;
                try (var input = new ClassPathResource("demo/health.json").getInputStream()) {
                    fixture = new ObjectMapper().readTree(input);
                }
                seedNotice(db, fixture, admin);
                db.update("INSERT INTO community_exam_events(notice_id) VALUES (6)");
                seedAudio(audioPath, fixture.path("cache_keys"));
                target.commit();
            } catch (Exception failure) {
                target.rollback();
                throw failure;
            } finally {
                target.setAutoCommit(true);
            }
        });
    }

    private static JdbcTemplate template(Connection connection) {
        return new JdbcTemplate(new SingleConnectionDataSource(connection, true));
    }

    private static int saveAccount(JdbcTemplate db, String username, String password) {
        String hash = StaffAuth.createPasswordHash(password);
        int changed = db.update("""
                UPDATE users SET password_hash=? WHERE username=? AND is_active=1 AND role='admin'
                """, hash, username);
        if (changed == 0) {
            var existing = db.queryForList("SELECT id FROM users WHERE username=?", username);
            if (!existing.isEmpty()) {
                throw new IllegalStateException("已有账号不能通过此入口重设");
            }
            db.update("""
                    INSERT INTO users(username,email,password_hash,is_active,role,created_at) VALUES(?,?,?,1,'admin',?)
                    """, username, username + "@local.invalid", hash, Instant.now().toString());
        }
        Integer id = db.queryForObject("SELECT id FROM users WHERE username=?", Integer.class, username);
        if (id == null) {
            throw new IllegalStateException("工作人员账号保存失败");
        }
        return id;
    }

    private static void seedNotice(JdbcTemplate db, JsonNode fixture, int admin) {
        db.update("""
                INSERT INTO community_notices(id,owner_id,revision,draft_version,published_version,withdrawn)
                VALUES(6,?,3,2,2,0)
                """, admin);
        db.update("""
                INSERT INTO community_notice_versions(notice_id,version,title,category,audience,topic,body,
                  summary,explanation,rules,published_at,approved_by)
                VALUES(6,2,?,'健康服务','长者','健康体检',?,'','','[]',?,?)
                """, fixture.path("title").asText(), fixture.path("body").asText(), Instant.now().toString(), admin);
        db.update("""
                INSERT INTO community_senior_briefs(notice_id,version,status,attempt,points,approved_by)
                VALUES(6,2,'approved',?,?,?)
                """, UUID.randomUUID().toString().replace("-", ""), fixture.path("points").toString(), admin);
    }

    private static void seedAudio(Path path, JsonNode keys) throws Exception {
        Files.createDirectories(path.toAbsolutePath().getParent());
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + path + "?busy_timeout=4000");
             var audio = new SingleConnectionDataSource(connection, true)) {
            JdbcTemplate clips = new JdbcTemplate(audio);
            clips.execute("CREATE TABLE IF NOT EXISTS clips(digest TEXT UNIQUE,audio TEXT NOT NULL)");
            for (JsonNode key : keys) {
                String digest = key.asText();
                try (var stream = new ClassPathResource("demo/" + digest + ".mp3").getInputStream()) {
                    clips.update("INSERT OR IGNORE INTO clips(digest,audio) VALUES(?,?)",
                            digest, Base64.getEncoder().encodeToString(stream.readAllBytes()));
                }
            }
        }
    }
}
