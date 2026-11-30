package cn.raglex.community.voice;

import cn.raglex.community.shared.ApiError;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
class SpeechAudio {
    private static final int CACHE_SIZE = 128;
    private static final String BREAKS = "。！？；，、\n.!?;, ";
    private static final Logger log = LoggerFactory.getLogger(SpeechAudio.class);
    private final Path database;
    private final TencentSpeech provider;
    private final OfflineSpeech offline;
    private final Object[] locks = new Object[16];
    private final Map<String, String> memory = Collections.synchronizedMap(
            new LinkedHashMap<>(CACHE_SIZE, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> entry) {
                    return size() > CACHE_SIZE;
                }
            });

    SpeechAudio(TencentSpeech provider, String database) {
        this(provider, database, new OfflineSpeech());
    }

    @Autowired
    SpeechAudio(TencentSpeech provider,
                @Value("${COMMUNITY_AUDIO_DATABASE:./data/approved-brief-audio.sqlite3}") String database,
                OfflineSpeech offline) {
        this.offline = offline;
        this.provider = provider;
        this.database = Path.of(database).toAbsolutePath();
        for (int i = 0; i < locks.length; i++) {
            locks[i] = new Object();
        }
    }

    String render(String text, boolean approvedBrief) {
        String digest = VoiceQuota.digest("zh-cn-1001-mp3-v1:" + text);
        synchronized (locks[Math.floorMod(digest.hashCode(), locks.length)]) {
            String cached = memory.get(digest);
            if (cached == null && approvedBrief) {
                cached = read(digest);
            }
            if (cached != null) {
                memory.put(digest, cached);
                if (approvedBrief && read(digest) == null) {
                    save(digest, cached);
                }
                return cached;
            }
            String audio;
            try {
                audio = provider.speak(text);
                log.info("Notice speech generated: provider=tencent");
            } catch (ApiError unavailable) {
                if (!List.of(429, 502, 503).contains(unavailable.status())) {
                    throw unavailable;
                }
                try {
                    audio = offline.speak(text);
                    log.info("Notice speech generated: provider=windows-offline");
                } catch (ApiError localUnavailable) {
                    throw unavailable;
                }
            }
            if (approvedBrief) {
                save(digest, audio);
            }
            memory.put(digest, audio);
            return audio;
        }
    }

    private String read(String digest) {
        if (!Files.isRegularFile(database)) {
            return null;
        }
        try (Connection conn = connect();
             var query = conn.prepareStatement("SELECT audio FROM clips WHERE digest=?")) {
            query.setString(1, digest);
            try (var rows = query.executeQuery()) {
                if (rows.next()) {
                    String audio = rows.getString(1);
                    return TencentSpeech.validAudio(audio) ? audio : null;
                }
            }
        } catch (SQLException unavailable) {
            log.warn("Approved speech cache could not be read");
        }
        return null;
    }

    private void save(String digest, String audio) {
        try {
            Files.createDirectories(database.getParent());
            try (Connection conn = connect(); var sql = conn.createStatement()) {
                sql.execute("CREATE TABLE IF NOT EXISTS clips(digest TEXT UNIQUE, audio TEXT NOT NULL)");
                try (var insert = conn.prepareStatement("""
                        INSERT INTO clips(digest,audio) VALUES(?,?)
                        ON CONFLICT(digest) DO UPDATE SET audio=excluded.audio
                        """)) {
                    insert.setString(1, digest);
                    insert.setString(2, audio);
                    insert.executeUpdate();
                }
                sql.executeUpdate("DELETE FROM clips WHERE rowid < "
                        + "(SELECT rowid FROM clips ORDER BY rowid DESC LIMIT 1 OFFSET 127)");
            }
        } catch (SQLException | IOException unavailable) {
            log.warn("Approved speech cache could not be saved");
        }
    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection("jdbc:sqlite:" + database + "?busy_timeout=4000");
    }

    static List<String> parts(String text) {
        List<String> parts = new ArrayList<>();
        int start = 0;
        while (text.codePointCount(start, text.length()) > 150) {
            int end = text.offsetByCodePoints(start, 150);
            int minimum = text.offsetByCodePoints(start, 75);
            for (int index = end; index >= minimum; index--) {
                if (BREAKS.indexOf(text.charAt(index - 1)) >= 0) {
                    end = index;
                    break;
                }
            }
            parts.add(text.substring(start, end));
            start = end;
        }
        if (start < text.length()) {
            parts.add(text.substring(start));
        }
        return parts;
    }
}
