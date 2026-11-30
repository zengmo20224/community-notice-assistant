package cn.raglex.community.notice;

import java.time.LocalDate;
import java.util.*;
import static cn.raglex.community.notice.NoticeRules.*;

final class NoticeImpact {
    private NoticeImpact() {}

    static Map<String, Object> preview(NoticeService.Impact impact, String token, String today) {
        var before = new ArrayList<>(impact.documents());
        var draft = impact.candidate();
        var projected = new ArrayList<>(before.stream().filter(doc -> !sameNotice(doc, draft)).toList());
        projected.add(draft);
        var after = ApprovedGuideRules.enrich(projected, impact.approvedPoints());
        if (after != projected) before.set(0, after.get(0));
        else before = new ArrayList<>(ApprovedGuideRules.enrich(before, impact.approvedPoints()));
        var all = new ArrayList<>(before);
        all.addAll(after);
        boolean review = reviewRequired(after);
        var dates = dates(all, draft, today);
        var buildings = buildings(all, draft, review != reviewRequired(before));
        if (buildings.isEmpty() && review) buildings = List.of("");
        if ((long) dates.size() * buildings.size() > 250) throw invalid("更正规则涉及过多楼栋和日期，请分批保存并发布");
        var scenarios = new ArrayList<Map<String, Object>>();
        var affected = new LinkedHashSet<String>();
        for (String building : buildings) {
            for (String date : dates) {
                var scenario = scenario(before, after, building, date);
                scenarios.add(scenario);
                if (Boolean.TRUE.equals(scenario.get("affected"))) affected.add(building);
            }
        }
        var result = new LinkedHashMap<>(impact.scope());
        result.putAll(fields("token", token, "scenarios", scenarios, "correction_review_required", review,
            "message", review ? "发布后暂不提供可能已变化的结构化办理指引，请对照更正原文做人工核实。" : "",
            "affected_buildings", affected));
        return result;
    }

    private static boolean sameNotice(Map<String, Object> first, Map<String, Object> second) {
        return ((Number) first.get("id")).longValue() == ((Number) second.get("id")).longValue();
    }

    private static List<String> dates(List<Map<String, Object>> all, Map<String, Object> draft, String today) {
        var scopes = new HashSet<List<Object>>();
        for (var doc : all) {
            if (sameNotice(doc, draft)) rows(doc, "rules").forEach(rule -> scopes.add(scope(rule)));
        }
        var dates = new TreeSet<String>();
        for (var doc : all) {
            for (var rule : rows(doc, "rules")) {
                String start = (String) rule.get("effective_from");
                if (start == null || start.isEmpty() || !scopes.contains(scope(rule))) continue;
                var day = LocalDate.parse(start);
                dates.add(start);
                if (day.isAfter(LocalDate.of(1, 1, 1))) dates.add(day.minusDays(1).toString());
            }
        }
        return dates.isEmpty() ? List.of(today) : List.copyOf(dates);
    }

    private static List<Object> scope(Map<String, Object> rule) {
        return List.of(rule.get("building"), rule.get("field"));
    }

    private static List<String> buildings(List<Map<String, Object>> all, Map<String, Object> draft, boolean global) {
        var ordered = orderedBuildings(all);
        if (global) return ordered;
        var targets = new HashSet<>(orderedBuildings(all.stream().filter(doc -> sameNotice(doc, draft)).toList()));
        var result = new HashSet<>(targets);
        for (String building : targets) {
            int index = ordered.indexOf(building);
            for (int direction : new int[]{-1, 1}) {
                for (int i = index + direction; i >= 0 && i < ordered.size(); i += direction) {
                    String neighbor = ordered.get(i);
                    if (!targets.contains(neighbor)) {
                        result.add(neighbor);
                        break;
                    }
                }
            }
        }
        return ordered.stream().filter(result::contains).toList();
    }

    static Map<String, Object> fieldRow(Map<String, Object> result, String key, String field) {
        return rows(result, key).stream().filter(row -> field.equals(row.get("field"))).findFirst().orElse(null);
    }

    private static Map<String, Object> scenario(List<Map<String, Object>> before, List<Map<String, Object>> after,
                                                String building, String date) {
        var previous = resolve(before, building, date);
        var projected = resolve(after, building, date);
        var fields = new ArrayList<Map<String, Object>>();
        boolean affected = !Objects.equals(previous.get("status"), projected.get("status"))
            || !Objects.equals(previous.get("correction_review_required"), projected.get("correction_review_required"));
        for (String field : FIELDS) {
            var oldRow = fieldRow(previous, "rows", field);
            var newRow = fieldRow(projected, "rows", field);
            var oldConflict = fieldRow(previous, "conflicts", field);
            var newConflict = fieldRow(projected, "conflicts", field);
            boolean changed = !Objects.equals(oldConflict, newConflict)
                || !Objects.equals(NoticeGuide.meaning(oldRow), NoticeGuide.meaning(newRow));
            String status = newRow == null ? "pending" : changed ? "changed" : "unchanged";
            fields.add(fields("field", field, "status", status, "before", oldRow, "after", newRow,
                "before_conflict", oldConflict, "after_conflict", newConflict));
            affected |= changed;
        }
        return fields("building", building, "target_date", date, "before_status", previous.get("status"),
            "after_status", projected.get("status"), "fields", fields, "affected", affected);
    }
}

