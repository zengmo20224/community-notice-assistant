package cn.raglex.community.voice;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Map;

public final class FreeVoiceCommand {
    private FreeVoiceCommand() {}

    public static void run(String[] args) {
        String identity = System.getenv().getOrDefault("TENCENTCLOUD_SECRET_ID", "").strip();
        Path policy = Path.of(System.getenv().getOrDefault("COMMUNITY_FREE_VOICE_FILE", ".run/free-voice.json"));
        record(args, identity, policy, LocalDate.now(ZoneOffset.ofHours(8)));
        System.out.println("已记录 " + args[1] + " 当日核验额度。");
    }

    static void record(String[] args, String identity, Path policy, LocalDate today) {
        if (args.length != 7 || !"free-voice".equals(args[0]) ||
                !("asr".equals(args[1]) || "tts".equals(args[1])) ||
                !"--verified-free-only".equals(args[6])) {
            throw invalid();
        }
        Map<String, String> options = new HashMap<>();
        options.put(args[2], args[3]);
        options.put(args[4], args[5]);
        if (!options.keySet().equals(java.util.Set.of("--through", "--units"))) {
            throw invalid();
        }
        String service = args[1];
        String through = options.get("--through");
        int units;
        try {
            LocalDate end = LocalDate.parse(through);
            units = Integer.parseInt(options.get("--units"));
            if (identity.isBlank() || units <= 0 || end.isBefore(today) || !end.toString().equals(through)) {
                throw invalid();
            }
        } catch (DateTimeParseException | NumberFormatException error) {
            throw invalid();
        }
        write(policy.toAbsolutePath(), VoiceQuota.digest(identity), service, today, through, units);
    }

    private static synchronized void write(Path policy, String account, String service, LocalDate today,
                                           String through, int units) {
        ObjectMapper json = new ObjectMapper();
        Path lockPath = policy.resolveSibling(policy.getFileName() + ".lock");
        try {
            Files.createDirectories(policy.getParent());
            try (FileChannel channel = FileChannel.open(lockPath, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                 var lock = channel.lock()) {
                ObjectNode next = previous(json, policy, account);
                next.put("account", account);
                next.putObject(service).put("through", through).put("checked", today.toString()).put("units", units);
                Path temporary = Files.createTempFile(policy.getParent(), "free-voice-", ".json");
                try {
                    json.writeValue(temporary.toFile(), next);
                    Files.move(temporary, policy, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } finally {
                    Files.deleteIfExists(temporary);
                }
            }
        } catch (IOException unavailable) {
            throw new IllegalStateException("无法保存语音免费额度记录，请检查配置路径与写入权限", unavailable);
        }
    }

    private static ObjectNode previous(ObjectMapper json, Path policy, String account) throws IOException {
        if (Files.isRegularFile(policy)) {
            JsonNode document = json.readTree(policy.toFile());
            if (document instanceof ObjectNode record && account.equals(record.path("account").asText())) {
                return record.deepCopy();
            }
        }
        return json.createObjectNode();
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException(
                "先核实腾讯云对应服务已关闭后付费、无适用付费包且赠送额度有效，并配置当前账号密钥。"
                + "用法：free-voice asr|tts --through YYYY-MM-DD --units 正整数 --verified-free-only");
    }
}
