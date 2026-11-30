package cn.raglex.community.storage;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

public final class PrimaryDatabase {
    private static final String MIGRATION = "legacy-community-sqlite-v1";
    private static final List<Table> TABLES = List.of(
            new Table("users", "id username email password_hash real_name phone department position is_active role created_at updated_at last_login"),
            new Table("community_voice_usage", "day calls"),
            new Table("community_notice_imports", "id owner_id filename content"),
            new Table("community_notices", "id owner_id revision draft_version published_version last_publish_revision withdrawn parent_notice_id", "parent_notice_id"),
            new Table("community_notice_versions", "notice_id version title category issuer effective_at audience topic body summary explanation rules source_file_id parent_version approved_by published_at preview"),
            new Table("community_clarification_requests", "id request_id notice_id notice_version sources_signature question building target_date created_at status revision merged_into_id title standard_question answer citations expires_on approved_by published_at", "merged_into_id"),
            new Table("community_clarification_reissues", "source_id replacement_id"),
            new Table("community_service_events", "id base_notice_id source_notice_id source_version paragraph item building status effective_from effective_to rescheduled_to evidence approved_by published_at withdrawn_by withdrawn_at"),
            new Table("community_senior_briefs", "notice_id version status attempt lease_until points approved_by"),
            new Table("community_senior_brief_approvals", "id notice_id version attempt points approved_by"),
            new Table("community_clarification_dispositions", "item_id category basis result updated_by updated_at"),
            new Table("community_qa_records", "id user_id notice_id version question answer status created_at"),
            new Table("community_qa_cache", "cache_key response valid_until"),
            new Table("community_exam_events", "notice_id"),
            new Table("community_exam_registrations", "notice_id resident_id registered_at")
    );
    private static final Set<String> REQUIRED_SOURCE = Set.of("users", "community_notices", "community_notice_versions");

    private PrimaryDatabase() {}

    public static Connection open() throws SQLException {
        String url = required("COMMUNITY_DB_URL");
        if (!url.startsWith("jdbc:mysql:")) {
            throw new IllegalStateException("COMMUNITY_DB_URL 应指向 MySQL 社区数据库");
        }
        return DriverManager.getConnection(url, required("COMMUNITY_DB_USER"), required("COMMUNITY_DB_PASSWORD"));
    }

    public static void prepare(boolean demo) throws Exception {
        try (Connection target = open()) {
            if (demo) {
                requireDemo(target);
            }
            withLock(target, () -> {
                new ResourceDatabasePopulator(new ClassPathResource("db/mysql.sql"),
                    new ClassPathResource("db/family-mysql.sql"), new ClassPathResource("db/resident-mysql.sql"),
                    new ClassPathResource("db/listening-mysql.sql"), new ClassPathResource("db/help-mysql.sql"),
                    new ClassPathResource("db/brief-review-mysql.sql")).populate(target);
                ensureCorrectionParagraph(target);
                ensureExamVerificationId(target);
                String configured = System.getenv("COMMUNITY_IMPORT_FROM");
                if (!demo && configured != null && !configured.isBlank()) {
                    Map<String, Long> imported = migrate(target, Path.of(configured).toAbsolutePath());
                    if (!imported.isEmpty()) {
                        System.out.println("已迁入历史社区数据 " + imported);
                    }
                }
            });
        }
        if (!demo) {
            DatabaseFiles.prepareAudio();
        }
    }

    static void ensureCorrectionParagraph(Connection target) throws SQLException {
        try (var columns = target.getMetaData().getColumns(target.getCatalog(), null,
                "community_brief_corrections", "source_paragraph")) {
            if (columns.next()) return;
        }
        // Earlier reminders had no verified paragraph. Keep them available for checking the latest arrangement.
        try (var statement = target.createStatement()) {
            statement.executeUpdate("ALTER TABLE community_brief_corrections ADD COLUMN source_paragraph INT NULL");
        }
    }

    static void ensureExamVerificationId(Connection target) throws SQLException {
        try (var columns = target.getMetaData().getColumns(target.getCatalog(), null,
                "community_help_exam_checks", "verification_id")) {
            if (columns.next()) return;
        }
        try (var statement = target.createStatement()) {
            statement.executeUpdate("ALTER TABLE community_help_exam_checks ADD COLUMN verification_id CHAR(36) NULL");
        }
    }

    static void requireDemo(Connection target) throws SQLException {
        String catalog = target.getCatalog();
        if (catalog == null || !catalog.matches("raglex_demo_[a-zA-Z0-9_]+")) {
            throw new IllegalStateException("答辩演示需要单独的 raglex_demo_ 数据库");
        }
    }

    static void requireEmpty(Connection target) throws SQLException {
        for (Table table : TABLES) {
            if (count(target, table.name()) != 0) {
                throw new IllegalStateException("目标 MySQL 库已有社区数据，请选择空库");
            }
        }
    }

    static void withLock(Connection target, Work operation) throws Exception {
        try (var statement = target.createStatement();
             var result = statement.executeQuery("SELECT GET_LOCK(SHA2(CONCAT('raglex-primary:', DATABASE()), 256), 20)")) {
            if (!result.next() || result.getInt(1) != 1) {
                throw new IllegalStateException("另一进程正在初始化社区数据库，请稍后重试");
            }
        }
        try {
            operation.run();
        } finally {
            try (var statement = target.createStatement()) {
                statement.executeQuery("SELECT RELEASE_LOCK(SHA2(CONCAT('raglex-primary:', DATABASE()), 256))").close();
            }
        }
    }

    static Map<String, Long> migrate(Connection target, Path source) throws Exception {
        if (alreadyImported(target)) {
            return Map.of();
        }
        if (!Files.isRegularFile(source)) {
            throw new IllegalStateException("找不到配置的 SQLite 历史文件");
        }
        requireEmpty(target);
        try (Connection input = DatabaseFiles.readOnly(source)) {
            input.setAutoCommit(false);
            DatabaseFiles.verify(input);
            Set<String> tables = sourceTables(input);
            if (!tables.containsAll(REQUIRED_SOURCE)) {
                throw new IllegalStateException("SQLite 文件缺少社区业务表，无法确认可迁移的数据来源");
            }
            Map<String, Long> rowCounts = new LinkedHashMap<>();
            try (var statement = target.createStatement()) {
                statement.execute("SET SESSION sql_mode=CONCAT_WS(',',NULLIF(@@SESSION.sql_mode,''),'NO_AUTO_VALUE_ON_ZERO')");
            }
            target.setAutoCommit(false);
            try {
                for (Table table : TABLES) {
                    long expected = tables.contains(table.name()) ? copy(input, target, table) : 0;
                    if (count(target, table.name()) != expected) {
                        throw new SQLException("迁移行数校验失败：" + table.name());
                    }
                    rowCounts.put(table.name(), expected);
                }
                try (var mark = target.prepareStatement("""
                        INSERT INTO community_migrations(migration_key,imported_at,row_counts) VALUES (?,?,?)
                        """)) {
                    mark.setString(1, MIGRATION);
                    mark.setString(2, Instant.now().toString());
                    mark.setString(3, new ObjectMapper().writeValueAsString(rowCounts));
                    mark.executeUpdate();
                }
                target.commit();
                return rowCounts;
            } catch (Exception failure) {
                target.rollback();
                throw failure;
            } finally {
                target.setAutoCommit(true);
            }
        }
    }

    private static boolean alreadyImported(Connection target) throws SQLException {
        try (var query = target.prepareStatement("SELECT 1 FROM community_migrations WHERE migration_key=?")) {
            query.setString(1, MIGRATION);
            try (var result = query.executeQuery()) {
                return result.next();
            }
        }
    }

    private static Set<String> sourceTables(Connection source) throws SQLException {
        Set<String> tables = new HashSet<>();
        try (var statement = source.createStatement();
             var result = statement.executeQuery("SELECT name FROM sqlite_master WHERE type='table'")) {
            while (result.next()) {
                tables.add(result.getString(1));
            }
        }
        return tables;
    }

    private static long count(Connection connection, String table) throws SQLException {
        try (var statement = connection.createStatement();
             var result = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
            result.next();
            return result.getLong(1);
        }
    }

    private static long copy(Connection input, Connection target, Table table) throws SQLException {
        try (var read = input.createStatement();
             var rows = read.executeQuery("SELECT * FROM " + table.name())) {
            List<String> fields = presentFields(table, rows);
            List<String> initial = fields.stream().filter(field -> !field.equals(table.selfReference())).toList();
            long count = insert(target, table.name(), initial, rows);
            if (fields.contains(table.selfReference())) {
                restoreReferences(input, target, table);
            }
            return count;
        }
    }

    private static List<String> presentFields(Table table, ResultSet rows) throws SQLException {
        Set<String> sourceFields = new HashSet<>();
        var metadata = rows.getMetaData();
        for (int index = 1; index <= metadata.getColumnCount(); index++) {
            sourceFields.add(metadata.getColumnName(index));
        }
        List<String> fields = Arrays.stream(table.columns().split(" ")).filter(sourceFields::contains).toList();
        if (fields.isEmpty()) {
            throw new SQLException("历史业务表字段无法匹配：" + table.name());
        }
        return fields;
    }

    private static long insert(Connection target, String table, List<String> fields, ResultSet rows) throws SQLException {
        StringJoiner parameters = new StringJoiner(",");
        for (String ignored : fields) {
            parameters.add("?");
        }
        String sql = "INSERT INTO " + table + "(" + String.join(",", fields) + ") VALUES(" + parameters + ")";
        long copied = 0;
        try (var insert = target.prepareStatement(sql)) {
            while (rows.next()) {
                for (int i = 0; i < fields.size(); i++) {
                    insert.setObject(i + 1, rows.getObject(fields.get(i)));
                }
                insert.addBatch();
                if (++copied % 128 == 0) {
                    insert.executeBatch();
                }
            }
            insert.executeBatch();
        }
        return copied;
    }

    private static void restoreReferences(Connection input, Connection target, Table table) throws SQLException {
        String field = table.selfReference();
        try (var query = input.createStatement();
             var rows = query.executeQuery("SELECT id," + field + " FROM " + table.name() + " WHERE " + field + " IS NOT NULL");
             PreparedStatement update = target.prepareStatement("UPDATE " + table.name() + " SET " + field + "=? WHERE id=?")) {
            while (rows.next()) {
                update.setObject(1, rows.getObject(2));
                update.setObject(2, rows.getObject(1));
                if (update.executeUpdate() != 1) {
                    throw new SQLException("无法恢复历史行关联：" + table.name());
                }
            }
        }
    }

    private static String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("请配置 " + name + " 后再启动 MySQL 社区服务");
        }
        return value;
    }

    @FunctionalInterface
    interface Work {
        void run() throws Exception;
    }

    private record Table(String name, String columns, String selfReference) {
        Table(String name, String columns) {
            this(name, columns, "");
        }
    }
}
