package cn.raglex.community.voice;

import cn.raglex.community.shared.ApiError;
import cn.raglex.community.shared.Limits;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.HexFormat;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
class VoiceQuota {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final Limits limits;
    private final Path policy;
    private final int dailyLimit;

    VoiceQuota(JdbcTemplate db, ObjectMapper json, Limits limits,
               @Value("${COMMUNITY_FREE_VOICE_FILE:.run/free-voice.json}") String policy,
               @Value("${COMMUNITY_VOICE_DAILY_LIMIT:100}") int dailyLimit) {
        this.db = db;
        this.json = json;
        this.limits = limits;
        this.policy = Path.of(policy);
        this.dailyLimit = dailyLimit;
    }

    void reserve(String identity, String service, int units) {
        if (dailyLimit <= 0) {
            throw new ApiError(503, "语音服务尚未启用，请使用文字提问");
        }
        String account = digest(identity);
        LocalDate today = LocalDate.now(ZoneOffset.ofHours(8));
        int maximum = verifiedMaximum(account, service, today);
        if (units <= 0 || units > maximum) {
            throw new ApiError(429, "本次语音超过已核实的免费用量，请先查看文字。");
        }
        limits.check("voice_provider", "all", 24);
        reserveDailyCall(LocalDate.now(ZoneOffset.UTC).toString());
        reserveUnits(account, today.toString(), service, units, maximum);
    }

    private void reserveDailyCall(String day) {
        String increment = "UPDATE community_voice_usage SET calls=calls+1 WHERE day=? AND calls < ?";
        if (db.update(increment, day, dailyLimit) == 1) {
            return;
        }
        try {
            db.update("INSERT INTO community_voice_usage(day,calls) VALUES(?,1)", day);
        } catch (org.springframework.dao.DataAccessException existingDay) {
            boolean sqliteDuplicate=existingDay.getMostSpecificCause() instanceof java.sql.SQLException sql
                && sql.getErrorCode()==19 && sql.getMessage().contains("community_voice_usage.day");
            if (!(existingDay instanceof DuplicateKeyException) && !sqliteDuplicate) throw existingDay;
            if (db.update(increment, day, dailyLimit) != 1) {
                throw new ApiError(429, "今日语音服务额度已用完，请使用文字提问");
            }
        }
    }

    private int verifiedMaximum(String account, String service, LocalDate today) {
        try {
            JsonNode approved = json.readTree(policy.toFile());
            JsonNode grant = approved.path(service);
            JsonNode units = grant.path("units");
            LocalDate through = LocalDate.parse(grant.path("through").asText());
            if (approved.path("account").asText().equals(account) && !today.isAfter(through) &&
                    today.toString().equals(grant.path("checked").asText()) &&
                    units.isIntegralNumber() && units.canConvertToInt() && units.intValue() > 0) {
                return units.intValue();
            }
        } catch (IOException | DateTimeParseException invalid) {
            throw unverified();
        }
        throw unverified();
    }

    private void reserveUnits(String account, String day, String service, int units, int maximum) {
        String name = policy.getFileName().toString();
        int suffix = name.lastIndexOf('.');
        String usage = (suffix > 0 ? name.substring(0, suffix) : name) + ".usage.sqlite3";
        Path ledger = policy.resolveSibling(usage).toAbsolutePath();
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + ledger);
             var setup = connection.createStatement()) {
            setup.execute("PRAGMA busy_timeout=4000");
            setup.execute("""
                    CREATE TABLE IF NOT EXISTS usage(account TEXT, day TEXT, service TEXT,
                    units INTEGER NOT NULL, PRIMARY KEY(account,day,service))
                    """);
            try (var insert = connection.prepareStatement("""
                    INSERT INTO usage(account,day,service,units) VALUES(?,?,?,?)
                    ON CONFLICT(account,day,service) DO UPDATE SET units=usage.units+excluded.units
                    WHERE usage.units+excluded.units <= ?
                    """)) {
                insert.setString(1, account);
                insert.setString(2, day);
                insert.setString(3, service);
                insert.setInt(4, units);
                insert.setInt(5, maximum);
                if (insert.executeUpdate() != 1) {
                    throw new ApiError(429, "本机已用完本次核实的免费用量，请先查看文字。");
                }
            }
        } catch (SQLException unavailable) {
            throw unverified();
        }
    }

    static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    private static ApiError unverified() {
        return new ApiError(503, "语音免费资源包尚未核实或已到期。请先查看文字，或联系工作人员。");
    }
}
