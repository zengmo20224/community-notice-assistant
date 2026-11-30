package cn.raglex.community.notice;

import cn.raglex.community.shared.ApiError;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.regex.Pattern;

public final class NoticeRules {
    public static final List<String> FIELDS = List.of("time", "place", "materials", "action", "exception");
    static final String REVIEW_MESSAGE = "这条通知有更正，请查看更正原文或向社区核实当前安排。";
    static final Pattern BUILDING = Pattern.compile("([0-9]{1,4})[ \\t\\u3000]*号[ \\t\\u3000]*楼");
    static final Pattern BUILDING_IN_TEXT = Pattern.compile("(?<![0-9０-９])" + BUILDING.pattern());
    static final Pattern QUALIFYING = Pattern.compile("仅|只限|除外|例外|如需|如果|若|时须|时需|代办|暂停|取消|延期|无需|无须|毋须|毋需|不必|不须|不需|不用|免带|不得|不能|必须|须携带|任选|二选一|自愿|可携带");
    static final Comparator<String> BUILDING_ORDER = Comparator
        .<String>comparingInt(name -> Integer.parseInt(name.substring(0, name.length() - 2))).thenComparing(name -> name);

    private NoticeRules() {}

    static ApiError invalid(String message) {
        return new ApiError(400, message);
    }

    static String text(Map<?, ?> data, String name, int max, String label, boolean required) {
        Object value = data.containsKey(name) ? data.get(name) : "";
        if (!(value instanceof String string)) throw invalid(label + "应为文字");
        string = strip(string);
        if ((required && string.isEmpty()) || string.codePointCount(0, string.length()) > max || string.indexOf('\0') >= 0) {
            throw invalid("请检查" + label + "，长度上限为 " + max + " 字");
        }
        return string;
    }

    static Integer integer(Map<String, Object> data, String name, boolean required) {
        Object value = data.get(name);
        if (value == null && !required) return null;
        if (!(value instanceof Integer number) || number <= 0) throw invalid(name + " 应为正整数");
        return number;
    }

    static Map<String, Object> fields(Object... entries) {
        var result = new LinkedHashMap<String, Object>();
        for (int i = 0; i < entries.length; i += 2) result.put((String) entries[i], entries[i + 1]);
        return result;
    }

    static String strip(String value) {
        int start = 0, end = value.length();
        while (start < end && whitespace(value.charAt(start))) start++;
        while (start < end && whitespace(value.charAt(end - 1))) end--;
        return value.substring(start, end);
    }

    private static boolean whitespace(char character) {
        return Character.isWhitespace(character) || Character.isSpaceChar(character) || character == 0x85;
    }


    public static List<Map<String, Object>> paragraphs(String body) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (String line : body.split("[\\r\\n\\u000B\\u000C\\u001C-\\u001E\\u0085\\u2028\\u2029]+")) {
            String trimmed = strip(line);
            if (!trimmed.isEmpty()) result.add(Map.of("number", result.size() + 1, "text", trimmed));
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> rows(Map<String, Object> data, String field) {
        return (List<Map<String, Object>>) data.getOrDefault(field, List.of());
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> citation(Map<String, Object> row) {
        return (Map<String, Object>) row.get("citation");
    }

    static String buildingName(Object value) {
        if (!(value instanceof String text)) return "";
        var match = BUILDING.matcher(strip(text));
        return match.matches() ? match.group(1) + "号楼" : "";
    }

    static String parseDate(Object date, String message) {
        if (!(date instanceof String text) || !text.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}") || text.startsWith("0000")) {
            throw invalid(message);
        }
        try {
            return LocalDate.parse(text).toString();
        } catch (DateTimeParseException ex) {
            throw invalid(message);
        }
    }

    public static String targetDate(String date, int offset) {
        return date.isEmpty() ? LocalDate.now(ZoneOffset.ofHours(offset)).toString()
            : parseDate(date, "办理日期应为 YYYY-MM-DD");
    }

    static List<Map<String, Object>> validate(Object input, List<Map<String, Object>> paragraphs, boolean correction) {
        if (!(input instanceof List<?> items)) throw invalid("办理规则须为列表");
        List<Map<String, Object>> normalized = new ArrayList<>();
        for (Object item : items) {
            String label = "第 " + (normalized.size() + 1) + " 条办理规则";
            if (!(item instanceof Map<?, ?> rule)) throw invalid(label + "须为对象");
            String building = buildingName(rule.get("building"));
            if (building.isEmpty()) throw invalid(label + "须填写具体楼栋，例如 3号楼");
            String field = rule.get("field") instanceof String value ? strip(value) : "";
            if (!FIELDS.contains(field)) throw invalid(label + "的办理字段无效");
            if (!(rule.get("paragraph") instanceof Integer number) || number <= 0 || number > paragraphs.size()) {
                throw invalid(label + "引用的公告段落不存在");
            }
            String evidence = (String) paragraphs.get(number - 1).get("text");
            String value = rule.get("value") instanceof String raw ? strip(raw) : "";
            boolean supported = BUILDING_IN_TEXT.matcher(evidence).results()
                .anyMatch(match -> (match.group(1) + "号楼").equals(building));
            if (!supported || value.isEmpty() || !evidence.contains(value)) {
                throw invalid(label + "的楼栋和填写值须逐字出现在引用段落中");
            }
            Object start = rule.containsKey("effective_from") ? rule.get("effective_from") : "";
            if (correction || !"".equals(start)) start = parseDate(start, "日期须为 YYYY-MM-DD");
            normalized.add(Map.of("building", building, "field", field, "value", value,
                "paragraph", number, "effective_from", start));
        }
        return normalized;
    }

    static List<String> orderedBuildings(List<Map<String, Object>> documents) {
        return documents.stream().flatMap(doc -> rows(doc, "rules").stream()).map(rule -> (String) rule.get("building"))
            .distinct().sorted(BUILDING_ORDER).toList();
    }

    static boolean reviewRequired(List<Map<String, Object>> documents) {
        return documents.stream().skip(1).anyMatch(doc -> rows(doc, "rules").isEmpty());
    }

    static List<Map<String, Object>> playbackDocuments(List<Map<String, Object>> documents, Set<Long> corrections,
                                                        String date) {
        record Effective(String date, String publication) {}
        var priorities = Comparator.comparing(Effective::date).thenComparing(Effective::publication);
        Map<Scope, Effective> latest = new HashMap<>();
        var activeDocuments = documents.stream().filter(doc -> doc == documents.getFirst()
            || corrections.contains(((Number) doc.get("id")).longValue())).toList();
        for (var doc : activeDocuments.subList(1, activeDocuments.size())) {
            for (var rule : rows(doc, "rules")) {
                String start = Objects.toString(rule.get("effective_from"), "");
                if (start.compareTo(date) > 0) continue;
                var key = new Scope((String) rule.get("building"), (String) rule.get("field"));
                var value = new Effective(start, Objects.toString(doc.get("published_at"), ""));
                latest.merge(key, value, (left, right) -> priorities.compare(left, right) >= 0 ? left : right);
            }
        }
        var filtered = new ArrayList<Map<String, Object>>();
        filtered.add(activeDocuments.getFirst());
        for (var doc : activeDocuments.subList(1, activeDocuments.size())) {
            var original = rows(doc, "rules");
            if (original.isEmpty()) {
                filtered.add(doc);
                continue;
            }
            var rules = original.stream().filter(rule -> {
                var scope = new Scope((String) rule.get("building"), (String) rule.get("field"));
                var timestamp = new Effective(Objects.toString(rule.get("effective_from"), ""),
                    Objects.toString(doc.get("published_at"), ""));
                return timestamp.equals(latest.get(scope));
            }).toList();
            if (!rules.isEmpty()) {
                var revised = new LinkedHashMap<>(doc);
                revised.put("rules", rules);
                filtered.add(revised);
            }
        }
        return List.copyOf(filtered);
    }
    private record Scope(String building, String field) {}
    private record Candidate(boolean correction, Map<String, Object> row) {}

    private static Map<Scope, List<Candidate>> active(List<Map<String, Object>> documents, String date) {
        Map<Scope, List<Candidate>> candidates = new HashMap<>();
        for (int index = 0; index < documents.size(); index++) {
            Map<String, Object> doc = documents.get(index);
            List<Map<String, Object>> paragraphs = rows(doc, "paragraphs");
            for (Map<String, Object> rule : rows(doc, "rules")) {
                String start = (String) rule.get("effective_from");
                if (start != null && start.compareTo(date) > 0) continue;
                String building = (String) rule.get("building");
                String field = (String) rule.get("field");
                int paragraph = ((Number) rule.get("paragraph")).intValue();
                var citation = fields("notice_id", doc.get("id"), "version", doc.get("version"),
                    "paragraph", paragraph, "text", paragraphs.get(paragraph - 1).get("text"), "title", doc.get("title"));
                var row = fields("building", building, "field", field, "value", rule.get("value"),
                    "citation", citation, "effective_from", start == null ? "" : start);
                if (rule.get("playback_value") instanceof String playback && !playback.isBlank()) row.put("playback_value", playback);
                candidates.computeIfAbsent(new Scope(building, field), ignored -> new ArrayList<>())
                    .add(new Candidate(index > 0, row));
            }
        }
        return candidates;
    }

    public static Map<String, Object> resolve(List<Map<String, Object>> documents, String requested, String date) {
        parseDate(date, "办理日期应为 YYYY-MM-DD");
        var candidates = active(documents, date);
        var buildings = candidates.keySet().stream().map(Scope::building).distinct().sorted(BUILDING_ORDER).toList();
        List<Map<String, Object>> rows = new ArrayList<>();
        List<Map<String, Object>> conflicts = new ArrayList<>();
        var result = fields("status", "no_rules", "buildings", buildings, "rows", rows, "conflicts", conflicts);
        if (reviewRequired(documents)) {
            result.put("correction_review_required", true);
            result.put("message", REVIEW_MESSAGE);
            return result;
        }
        if (buildings.isEmpty()) return result;
        String building = buildingName(requested);
        if (!requested.isBlank() && !buildings.contains(building)) {
            result.put("status", "unknown");
            return result;
        }
        if (building.isEmpty() && buildings.size() > 1) {
            result.put("status", "select_building");
            return result;
        }
        building = building.isEmpty() ? buildings.get(0) : building;
        for (String field : FIELDS) {
            var options = candidates.getOrDefault(new Scope(building, field), List.of());
            if (options.isEmpty()) continue;
            boolean correction = options.stream().anyMatch(Candidate::correction);
            var alternatives = options.stream().filter(item -> item.correction() == correction).map(Candidate::row).toList();
            if (alternatives.stream().map(NoticeRules::conclusion).distinct().count() == 1) {
                rows.add(alternatives.get(0));
            } else {
                conflicts.add(Map.of("building", building, "field", field, "alternatives", alternatives));
            }
        }
        result.put("status", conflicts.isEmpty() ? "matched" : "conflict");
        return result;
    }

    private static List<Object> conclusion(Map<String, Object> row) {
        String evidence = (String) citation(row).get("text");
        return List.of(row.get("value"), QUALIFYING.matcher(evidence).find() ? evidence : "");
    }
}



