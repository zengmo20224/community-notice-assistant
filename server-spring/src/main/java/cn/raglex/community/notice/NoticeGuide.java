package cn.raglex.community.notice;

import java.util.*;
import java.util.regex.Pattern;
import static cn.raglex.community.notice.NoticeRules.*;

final class NoticeGuide {
    private static final Map<String, String> LABELS = Map.of("time", "时间", "place", "地点", "materials", "材料",
        "action", "要做的事", "exception", "重要条件");
    private static final Map<String, String> MESSAGES = Map.of(
        "matched", "",
        "select_building", "各楼栋的安排不同，请选择楼栋；不清楚时可查看各批安排。",
        "unknown", "对于所选楼栋，公开公告没有写明可用的安排。",
        "no_rules", "公开公告没有写明这项安排，可查看原文或请社区核实。",
        "conflict", "公开公告对这项安排有不同说法，请社区核实。",
        "partial", "还有安排需要核实，请留意下方提示。");
    private static final List<Map.Entry<Pattern, String>> MATERIAL_MODES = List.of(
        Map.entry(Pattern.compile("只有|仅限|仅在|如需|若|如果|情形|时须|时需|代办|除外"), "conditional"),
        Map.entry(Pattern.compile("无需|无须|毋须|毋需|不必|不须|不需|不用|免带|免于携带|免予携带"), "not_required"),
        Map.entry(Pattern.compile("任选其一|任[选取]一项|任一(?:项|种|即可)|二选一|其中之一"), "one_of"),
        Map.entry(Pattern.compile("可选|自愿|可携带|可以带"), "optional"),
        Map.entry(Pattern.compile("必须|须|需携带|应携带|请携带|必带"), "required"));

    private NoticeGuide() {}

    static Map<String, Object> build(List<Map<String, Object>> documents, String intent, String requested,
                                     String date, String fallback) {
        String normalized = buildingName(requested);
        String building = normalized.isEmpty() ? requested : normalized;
        var buildings = orderedBuildings(documents);
        if (reviewRequired(documents)) {
            return fields("status", "no_rules", "intent", intent, "building", building, "buildings", buildings,
                "target_date", date, "rows", List.of(), "conflicts", List.of(), "batches", List.of(), "changes", List.of(),
                "materials", List.of(), "message", REVIEW_MESSAGE, "speech_text", REVIEW_MESSAGE, "approved_overview", "",
                "correction_review_required", true, "check_points", checklist(List.of(), List.of(), Map.of()));
        }
        boolean overview = "overview".equals(intent);
        var related = overview ? FIELDS : List.of(intent, "action", "exception");
        var batches = buildings.stream().map(name -> batch(documents, name, date, related, intent)).toList();
        var selected = batches.stream().filter(batch -> building.equals(batch.get("building"))).findFirst().orElse(null);
        var result = select(batches, selected, building);
        String status = (String) result.get("status");
        var rows = rows(result, "rows");
        var conflicts = rows(result, "conflicts");
        var subjects = selected != null ? List.of(selected) : !rows.isEmpty() && !"select_building".equals(status) ? batches : List.<Map<String, Object>>of();
        var changes = changes(documents, subjects, date);
        var previous = buildPrevious(documents, building, date);
        String explained = buildings.isEmpty() && building.isEmpty() && overview ? fallback : "";
        String message = !explained.isEmpty() ? "" : MESSAGES.get(status);
        if (status.equals("select_building") && overview) message = "各楼栋的安排有差异，可按时间、地点或全部批次查看。";
        var scope = subjects.isEmpty() && !rows.isEmpty() ? batches : subjects;
        String prefixes = String.join("、", scope.stream().map(item -> (String) item.get("building")).toList());
        return fields("status", status, "intent", intent, "building", building, "buildings", buildings,
            "target_date", date, "rows", rows, "conflicts", conflicts, "batches", batches, "changes", changes,
            "materials", rows.stream().filter(row -> "materials".equals(row.get("field"))).map(NoticeGuide::material).toList(),
            "message", message, "speech_text", speech(rows, prefixes, message, conflicts, explained),
            "approved_overview", explained, "check_points", checklist(rows, conflicts, previous));
    }

    private static Map<String, Object> buildPrevious(List<Map<String, Object>> documents, String building, String date) {
        if (documents.size() == 1) return Map.of();
        var base = documents.subList(0, 1);
        var batches = orderedBuildings(base).stream().map(name -> batch(base, name, date, FIELDS, "overview")).toList();
        var selected = batches.stream().filter(item -> building.equals(item.get("building"))).findFirst().orElse(null);
        return select(batches, selected, building);
    }

    static List<Map<String, Object>> checklist(List<Map<String, Object>> current, List<Map<String, Object>> conflicts,
                                                Map<String, Object> previous) {
        return FIELDS.stream().map(field -> {
            var row = NoticeImpact.fieldRow(Map.of("rows", current), "rows", field);
            var conflict = NoticeImpact.fieldRow(Map.of("conflicts", conflicts), "conflicts", field);
            var old = NoticeImpact.fieldRow(previous, "rows", field);
            var oldConflict = NoticeImpact.fieldRow(previous, "conflicts", field);
            boolean corrected = row != null && !Boolean.TRUE.equals(row.get("from_base"));
            boolean changed = corrected && (oldConflict != null || old == null || !Objects.equals(meaning(old), meaning(row)));
            return fields("field", field, "status", row == null ? "pending" : changed ? "changed" : "confirmed",
                "current", row, "previous", changed ? old : null, "conflict", conflict);
        }).toList();
    }

    private static Map<String, Object> batch(List<Map<String, Object>> documents, String building, String date,
                                              List<String> fields, String intent) {
        var resolved = resolve(documents, building, date);
        var rows = rows(resolved, "rows").stream().filter(row -> fields.contains(row.get("field")))
            .map(row -> displayRow(row, documents.get(0).get("id"))).toList();
        var conflicts = rows(resolved, "conflicts").stream().filter(row -> fields.contains(row.get("field"))).toList();
        boolean primary = intent.equals("overview") ? !rows.isEmpty() : rows.stream().anyMatch(row -> intent.equals(row.get("field")));
        String status = (String) resolved.get("status");
        if (!Set.of("unknown", "no_rules").contains(status)) {
            status = conflicts.isEmpty() ? primary ? "matched" : "no_rules" : rows.isEmpty() ? "conflict" : "partial";
        }
        return fields("building", building, "status", status, "rows", rows, "conflicts", conflicts);
    }

    private static Map<String, Object> displayRow(Map<String, Object> row, Object baseId) {
        Map<String, Object> result = new LinkedHashMap<>(row);
        String evidence = (String) citation(row).get("text");
        result.put("display_value", "materials".equals(row.get("field")) || QUALIFYING.matcher(evidence).find()
            ? evidence : row.get("value"));
        result.put("from_base", Objects.equals(baseId, citation(row).get("notice_id")));
        return result;
    }

    private static Map<String, Object> select(List<Map<String, Object>> batches, Map<String, Object> chosen, String building) {
        if (chosen != null) return chosen;
        if (!building.isEmpty()) return fields("status", "unknown", "rows", List.of(), "conflicts", List.of());
        if (batches.isEmpty()) return fields("status", "no_rules", "rows", List.of(), "conflicts", List.of());
        if (batches.stream().map(NoticeGuide::batchMeaning).distinct().count() == 1) return batches.get(0);
        return fields("status", "select_building", "rows", common(batches), "conflicts", List.of());
    }

    static List<Object> meaning(Map<String, Object> row) {
        if (row == null) return null;
        String text = (String) citation(row).get("text");
        var leading = BUILDING_IN_TEXT.matcher(text);
        if (leading.lookingAt() && (leading.group(1) + "号楼").equals(row.get("building"))) {
            int end = leading.end();
            if (!BUILDING_IN_TEXT.matcher(text).find(end)) text = "某楼栋" + text.substring(end);
        }
        return List.of(row.get("value"), text);
    }

    private static List<Object> batchMeaning(Map<String, Object> batch) {
        return List.of(batch.get("status"),
            rows(batch, "rows").stream().map(row -> List.of(row.get("field"), meaning(row))).toList(),
            rows(batch, "conflicts").stream().map(row -> List.of(row.get("field"),
                rows(row, "alternatives").stream().map(NoticeGuide::meaning)
                    .sorted(Comparator.comparing((List<Object> item) -> item.get(0).toString()).thenComparing(item -> item.get(1).toString()))
                    .toList())).toList());
    }

    private static List<Map<String, Object>> common(List<Map<String, Object>> batches) {
        Set<String> conditions = Set.of("exception", "action");
        if (batches.stream().flatMap(batch -> rows(batch, "conflicts").stream()).anyMatch(row -> conditions.contains(row.get("field")))) {
            return List.of();
        }
        var common = rows(batches.get(0), "rows").stream().filter(row -> batches.stream().allMatch(batch ->
            Objects.equals(meaning(row), meaning(NoticeImpact.fieldRow(batch, "rows", (String) row.get("field")))))).toList();
        boolean missingCondition = batches.stream().flatMap(batch -> rows(batch, "rows").stream())
            .map(row -> row.get("field")).filter(conditions::contains)
            .anyMatch(field -> common.stream().noneMatch(row -> field.equals(row.get("field"))));
        return missingCondition ? List.of() : common;
    }

    private static List<Map<String, Object>> changes(List<Map<String, Object>> docs, List<Map<String, Object>> batches, String date) {
        List<Map<String, Object>> changes = new ArrayList<>();
        long base = ((Number) docs.get(0).get("id")).longValue();
        for (var batch : batches) {
            String building = (String) batch.get("building");
            var old = resolve(docs.subList(0, 1), building, date);
            for (var row : rows(batch, "rows")) {
                if (((Number) citation(row).get("notice_id")).longValue() == base) continue;
                String field = (String) row.get("field");
                var previous = NoticeImpact.fieldRow(old, "rows", field);
                if (previous != null && !Objects.equals(previous.get("value"), row.get("value"))) {
                    changes.add(fields("building", building, "field", field, "previous", previous,
                        "current", row, "effective_from", row.get("effective_from")));
                }
            }
        }
        return changes;
    }

    private static Map<String, Object> material(Map<String, Object> row) {
        String paragraph = (String) citation(row).get("text");
        String clause = Arrays.stream(paragraph.split("[。！？；]")).filter(part -> part.contains(row.get("value").toString()))
            .findFirst().orElse(paragraph);
        String mode = "unspecified";
        for (var entry : MATERIAL_MODES) {
            String kind = entry.getValue();
            if (kind.equals("required") && clause.contains("或")) continue;
            if (entry.getKey().matcher(kind.equals("conditional") ? paragraph : clause).find()) {
                mode = kind;
                break;
            }
        }
        return fields("mode", mode, "text", paragraph, "citation", row.get("citation"));
    }

    private static String speech(List<Map<String, Object>> rows, String scope, String message,
                                  List<Map<String, Object>> conflicts, String fallback) {
        List<String> content = new ArrayList<>();
        content.add(scope);
        conflicts.forEach(item -> content.add(LABELS.get(item.get("field")) + "有不同说法，请社区核实"));
        rows.stream().sorted(Comparator.comparing(row -> !"exception".equals(row.get("field")))).forEach(row -> {
            String date = (String) row.get("effective_from");
            String value = (String) row.get("display_value");
            if (BUILDING_IN_TEXT.matcher(value).results().anyMatch(match -> !(match.group(1) + "号楼").equals(row.get("building")))) {
                content.add(LABELS.get(row.get("field")) + "涉及多个楼栋，请查看原文或向社区核实");
                return;
            }
            content.add(LABELS.get(row.get("field")) + "：" + (date.isEmpty() ? value : "自 " + date + " 起，" + value));
        });
        content.add(fallback);
        if (conflicts.isEmpty()) content.add(message);
        return String.join("。", content.stream().filter(text -> !text.isEmpty()).map(text -> text.replaceFirst("。+$", "")).toList()) + "。";
    }
}

