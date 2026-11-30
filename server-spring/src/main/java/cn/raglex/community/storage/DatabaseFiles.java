package cn.raglex.community.storage;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

/** SQLite remains a read-only import source and the local approved audio cache. */
public final class DatabaseFiles {
    private DatabaseFiles() {}

    public static Path configured(String name, String fallback) {
        return Path.of(System.getenv().getOrDefault(name, fallback)).toAbsolutePath().normalize();
    }

    static Connection readOnly(Path file) throws SQLException {
        return DriverManager.getConnection("jdbc:sqlite:" + file.toUri() + "?mode=ro&busy_timeout=10000");
    }

    static void snapshot(Path source, Path target) throws IOException, SQLException {
        if (!Files.isRegularFile(source)) {
            throw new IOException("缺少用于迁移的数据文件");
        }
        if (Files.exists(target)) {
            throw new FileAlreadyExistsException(target.toString());
        }
        Files.createDirectories(target.getParent());
        Path staging = Files.createTempFile(target.getParent(), "snapshot-", ".db");
        try {
            try (var input = readOnly(source); var backup = input.prepareStatement("VACUUM INTO ?")) {
                backup.setString(1, staging.toString());
                backup.execute();
            }
            try (Connection copied = readOnly(staging)) {
                verify(copied);
            }
            Files.move(staging, target);
        } finally {
            Files.deleteIfExists(staging);
        }
    }

    static void verify(Connection connection) throws SQLException {
        try (var statement = connection.createStatement()) {
            try (var integrity = statement.executeQuery("PRAGMA integrity_check")) {
                if (!integrity.next() || !"ok".equals(integrity.getString(1))) {
                    throw new SQLException("SQLite 数据库完整性检查失败");
                }
            }
            try (var references = statement.executeQuery("PRAGMA foreign_key_check")) {
                if (references.next()) {
                    throw new SQLException("SQLite 数据库存在无效的外键引用");
                }
            }
        }
    }

    static void prepareAudio() throws IOException, SQLException {
        String previous = System.getenv("COMMUNITY_IMPORT_AUDIO_FROM");
        Path audio = configured("COMMUNITY_AUDIO_DATABASE", "./data/approved-brief-audio.sqlite3");
        if (previous == null || previous.isBlank() || Files.exists(audio)) {
            return;
        }
        Path source = Path.of(previous).toAbsolutePath().normalize();
        if (!Files.isRegularFile(source)) {
            return;
        }
        try {
            snapshot(source, audio);
        } catch (FileAlreadyExistsException concurrentCopy) {
            try (Connection copied = readOnly(audio)) {
                verify(copied);
            }
        }
    }
}
