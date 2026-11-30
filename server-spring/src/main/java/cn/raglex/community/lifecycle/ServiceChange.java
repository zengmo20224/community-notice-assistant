package cn.raglex.community.lifecycle;

import cn.raglex.community.notice.NoticeRules;
import cn.raglex.community.shared.ApiError;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

record ServiceChange(long sourceId, int version, int paragraph, String item, String building, String status,
                     String from, String through, String rescheduledTo) {
    private static final Pattern BUILDING = Pattern.compile("(?<![0-9０-９])([0-9]{1,4})[ \\t\\u3000]*号[ \\t\\u3000]*楼");
    private static final Map<String, List<String>> EVIDENCE = Map.of(
        "normal", List.of("正常办理", "正常受理", "照常办理", "照常受理", "按原安排办理"),
        "paused", List.of("暂停", "暂缓", "停止受理", "停办"),
        "rescheduled", List.of("改期", "延期", "调整至", "推迟至", "提前至"),
        "resumed", List.of("恢复", "重新开放", "重新受理"),
        "cancelled", List.of("取消", "取消办理", "不再办理", "不再受理"));

    static ServiceChange parse(Map<String, Object> body) {
        String status = field(body, "status", 20, true);
        if (!EVIDENCE.containsKey(status)) throw new ApiError(400, "请选择办理状态");
        String from = NoticeRules.targetDate(field(body, "effective_from", 10, true), 8);
        String through = field(body, "effective_to", 10, false);
        if (!through.isEmpty() && NoticeRules.targetDate(through, 8).compareTo(from) < 0) {
            throw new ApiError(400, "有效期末日须在生效日期当天或之后");
        }
        String next = field(body, "rescheduled_to", 10, status.equals("rescheduled"));
        if (!next.isEmpty()) {
            if (!status.equals("rescheduled")) throw new ApiError(400, "新办理日期仅用于改期");
            NoticeRules.targetDate(next, 8);
            if (next.equals(from)) throw new ApiError(400, "新办理日期须与改期生效日期不同");
        }
        return new ServiceChange(positive(body, "source_notice_id"), Math.toIntExact(positive(body, "source_version")),
            Math.toIntExact(positive(body, "paragraph")), field(body, "item", 100, true),
            building(field(body, "building", 40, true)), status, from, through, next);
    }

    void verifyEvidence(String evidence, String approvedPhrase) {
        var asserted = EVIDENCE.entrySet().stream().filter(entry -> entry.getValue().stream()
            .anyMatch(word -> affirmative(approvedPhrase, word))).map(Map.Entry::getKey).toList();
        var buildings = BUILDING.matcher(approvedPhrase).results().map(m -> m.group(1) + "号楼").distinct().toList();
        if (!evidence.equals(approvedPhrase) || !approvedPhrase.contains(item) || hasQualifier(approvedPhrase)
            || !buildings.equals(List.of(building)) || !asserted.equals(List.of(status))
            || !mentionsDate(approvedPhrase, from) || !mentionsDate(approvedPhrase, through)
            || !newDateIsSupported(approvedPhrase)) {
            throw new ApiError(422, "请选用完整公开原文段落，明确写明所选楼栋、事项、状态和日期。如有例外，请先发布写清适用范围的正式更正");
        }
    }

    private static boolean hasQualifier(String text) {
        return Pattern.compile("如果|如遇|仅限|限于|只限|除外|例外|另有安排|视情况|暂定|拟于|或将|待定|但不|但仅|(?:^|[，。；])若")
            .matcher(text).find();
    }

    private boolean newDateIsSupported(String text) {
        if (rescheduledTo.isEmpty()) return true;
        return Pattern.compile("(?:至|到|为|改期日[是为：:]?)\\s*" + datePattern(rescheduledTo)).matcher(text).find();
    }

    private static boolean affirmative(String text, String word) {
        var pattern = Pattern.compile("(?<!不)(?<!未)(?<!无需)(?<!无须)(?<!避免)(?<!尚未)(?<!不再)(?<!不会)(?<!没有)(?<!是否)" + Pattern.quote(word));
        return pattern.matcher(text).find();
    }

    private static boolean mentionsDate(String text, String date) {
        return date.isEmpty() || Pattern.compile(datePattern(date)).matcher(text).find();
    }

    private static String datePattern(String date) {
        var parts = date.split("-");
        String chinese = parts[0] + "年0?" + Integer.parseInt(parts[1]) + "月0?" + Integer.parseInt(parts[2]) + "[日号]";
        return "(?<![0-9])(?:" + Pattern.quote(date) + "|" + chinese + ")(?![0-9])";
    }

    static String building(String value) {
        if (value.isEmpty()) return "";
        var matcher = BUILDING.matcher(value);
        if (!matcher.matches()) throw new ApiError(400, "楼栋须填写具体楼栋，例如 3号楼");
        return matcher.group(1) + "号楼";
    }

    static String field(Map<String, ?> body, String key, int max, boolean required) {
        Object value = body.containsKey(key) ? body.get(key) : "";
        if (!(value instanceof String text)) throw new ApiError(400, key + " 应为文字");
        var clean = text.strip();
        if ((required && clean.isEmpty()) || clean.codePointCount(0, clean.length()) > max || clean.indexOf(0) >= 0) {
            throw new ApiError(400, "请检查 " + key + "，长度上限为 " + max + " 字");
        }
        return clean;
    }

    private static long positive(Map<String, Object> body, String key) {
        if (!(body.get(key) instanceof Integer value) || value <= 0) throw new ApiError(400, key + " 应为正整数");
        return value;
    }
}
