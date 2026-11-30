package cn.raglex.community.lifecycle;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

final class ServiceStatusView {
    private static final Map<String, String> LABELS = Map.of(
        "normal", "正常办理", "paused", "暂停办理", "rescheduled", "已改期", "resumed", "已恢复办理", "cancelled", "已取消");
    private ServiceStatusView() {}

    static Map<String, Object> resolve(List<ServiceEvent> events, List<Map<String, Object>> docs,
                                       String building, String item, String date) {
        var matching = events.stream().filter(e -> e.building().equals(building) && e.item().equals(item)).toList();
        var byDate = matching.stream().collect(Collectors.groupingBy(ServiceEvent::from, TreeMap::new, Collectors.toList()));
        var current = byDate.floorEntry(date);
        var result = current == null ? blank(building, item, date, "unconfirmed", "没有覆盖此日期的已核准办理状态。")
            : at(byDate.get(current.getKey()), docs, building, item, date);
        result.put("upcoming", byDate.tailMap(date, false).entrySet().stream()
            .map(entry -> at(entry.getValue(), docs, building, item, entry.getKey())).toList());
        return result;
    }

    private static Map<String, Object> at(List<ServiceEvent> candidates, List<Map<String, Object>> docs,
                                           String building, String item, String date) {
        String start = candidates.get(0).from();
        var visible = candidates.stream()
            .filter(e -> !e.withdrawn() && citation(e, docs) != null)
            .filter(e -> e.change().through().isEmpty() || e.change().through().compareTo(date) >= 0).toList();
        var newest = candidates.stream().mapToLong(ServiceEvent::id).max().orElseThrow();
        if (visible.stream().noneMatch(e -> e.id() == newest)) {
            return inactive(building, item, date, start, "unconfirmed", "原办理状态已撤回、已过期或所依据的通知已更新，请先向社区确认。");
        }
        long conclusions = visible.stream().map(e -> List.of(e.change().status(),
            e.change().through(), e.change().rescheduledTo())).distinct().count();
        if (conclusions > 1) {
            var result = inactive(building, item, date, start, "conflict", "同一日期有不一致的办理状态，请先向社区确认。");
            result.put("alternatives", visible.stream().map(e -> e.view(citation(e, docs))).toList());
            return result;
        }
        var winner = visible.stream().max(Comparator.comparingLong(ServiceEvent::id)).orElseThrow();
        var result = winner.view(citation(winner, docs));
        result.put("target_date", date);
        var change = winner.change();
        String changeDate = change.rescheduledTo().isEmpty() ? "" : "，新办理日期为" + spokenDate(change.rescheduledTo());
        result.put("message", "自" + spokenDate(change.from()) + "起，" + building + item + LABELS.get(change.status()) + changeDate + "。");
        return result;
    }

    private static String spokenDate(String isoDate) {
        var date = java.time.LocalDate.parse(isoDate);
        return date.getYear() + "年" + date.getMonthValue() + "月" + date.getDayOfMonth() + "日";
    }

    static Map<String, Object> citation(ServiceEvent event, List<Map<String, Object>> docs) {
        var change = event.change();
        return docs.stream()
            .filter(doc -> number(doc, "id") == change.sourceId() && number(doc, "version") == change.version())
            .findFirst().flatMap(doc -> paragraphs(doc).stream()
                .filter(p -> number(p, "number") == change.paragraph())
                .filter(p -> ((String) p.get("text")).contains(event.evidence()))
                .findFirst().map(p -> Map.of("notice_id", doc.get("id"), "version", doc.get("version"),
                    "paragraph", p.get("number"), "title", doc.get("title"), "text", p.get("text"))))
            .orElse(null);
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> paragraphs(Map<String, Object> doc) {
        return (List<Map<String, Object>>) doc.get("paragraphs");
    }

    static long number(Map<String, Object> doc, String key) {
        return ((Number) doc.get(key)).longValue();
    }

    private static Map<String, Object> inactive(String building, String item, String date, String start,
                                               String status, String message) {
        var result = blank(building, item, date, status, message);
        result.put("effective_from", start);
        result.put("review_required", true);
        return result;
    }

    static Map<String, Object> blank(String building, String item, String date, String status, String message) {
        var result = new LinkedHashMap<String, Object>();
        result.put("building", building);
        result.put("item", item);
        result.put("target_date", date);
        result.put("status", status);
        result.put("message", message);
        result.put("effective_from", "");
        result.put("effective_to", "");
        result.put("rescheduled_to", "");
        result.put("citation", null);
        result.put("upcoming", List.of());
        return result;
    }
}

