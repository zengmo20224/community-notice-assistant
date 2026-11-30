package cn.raglex.community.family;

import cn.raglex.community.ai.SeniorBriefs;
import cn.raglex.community.notice.ApprovedGuideRules;
import cn.raglex.community.lifecycle.ServiceLifecycle;
import cn.raglex.community.notice.NoticeRules;
import cn.raglex.community.shared.ApiError;
import cn.raglex.community.shared.PublicSources;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import java.time.LocalDate;
import java.text.Normalizer;
import java.util.*;
import java.util.stream.Stream;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class FamilySnapshot {
    private static final Pattern BUILDINGS = Pattern.compile("(?<![0-9])([0-9]{1,4})\\s*号\\s*楼");
    private final PublicSources sources;
    private final ServiceLifecycle lifecycle;
    private final SeniorBriefs briefs;
    private final ObjectMapper json;
    private final int utcOffset;

    FamilySnapshot(PublicSources sources, ServiceLifecycle lifecycle, SeniorBriefs briefs, ObjectMapper json,
                   @Value("${COMMUNITY_UTC_OFFSET:8}") int utcOffset) {
        this.sources = sources;
        this.lifecycle = lifecycle;
        this.briefs = briefs;
        this.json = json;
        this.utcOffset = utcOffset;
    }

    record Snapshot(String title, String availability, String signature, Map<String,Object> current,
                    List<Map<String,Object>> upcoming, List<Map<String,Object>> serviceStatuses) {}

    boolean canFollow(long id, String building) {
        var docs = sources.documents(id);
        if (((Number) docs.get(0).get("id")).longValue() != id) return false;
        var structured = docs.stream().filter(doc -> doc == docs.get(0) || !rows(doc, "rules").isEmpty()).toList();
        if (withApprovedRules(structured, building).stream().flatMap(doc -> rows(doc, "rules").stream())
            .anyMatch(rule -> building.equals(rule.get("building")))) return true;
        return rows(lifecycle.snapshot(id, building, ""), "results").stream()
            .anyMatch(row -> !Objects.equals("unconfirmed", row.get("status")) || !rows(row, "upcoming").isEmpty());
    }

    Snapshot read(long id, String building, String previousTitle) {
        List<Map<String,Object>> docs;
        try {
            docs = sources.documents(id);
        } catch (ApiError error) {
            if (error.status() != 404) throw error;
            return new Snapshot(previousTitle, "withdrawn", "withdrawn", Map.of(), List.of(), List.of());
        }
        String today = NoticeRules.targetDate("", utcOffset);
        var scoped = docs.stream().filter(doc -> doc == docs.get(0) || !rows(doc, "rules").isEmpty()
            || mentionedBuildings(doc).contains(building)).toList();
        var arrangements = withApprovedRules(scoped, building);
        var states = states(id, building, today);
        var current = arrangement(arrangements, building, today, states);
        var timeline = future(id, arrangements, building, today, current, states);
        var signature = hash(List.of(meaning(current), timeline.stream().map(stage ->
            List.of(stage.get("date"), meaning(stage))).toList(), states.stream().map(FamilySnapshot::stateMeaning).toList()));
        boolean unscopedText = docs.stream().skip(1)
            .anyMatch(doc -> rows(doc, "rules").isEmpty() && mentionedBuildings(doc).isEmpty());
        if (unscopedText) {
            var needsReview = Map.<String,Object>of("unscoped_text_review", true, "status", "needs_review",
                "rows", List.of(), "conflicts", List.of());
            var updates = docs.stream().skip(1).filter(doc -> rows(doc,"rules").isEmpty() && mentionedBuildings(doc).isEmpty())
                    .map(doc -> List.of(string(doc,"id"),string(doc,"version"))).toList();
            return new Snapshot(string(docs.get(0), "title"), "published", hash(List.of(signature,updates)), needsReview, List.of(), states);
        }
        return new Snapshot(string(docs.get(0), "title"), "published", signature, current, timeline, states);
    }

    private List<Map<String,Object>> withApprovedRules(List<Map<String,Object>> documents, String building) {
        return ApprovedGuideRules.enrich(documents, briefs.approvedPoints(documents.get(0)), List.of(building));
    }

    private static List<String> mentionedBuildings(Map<String,Object> doc) {
        return rows(doc, "paragraphs").stream().flatMap(row -> buildingsIn(string(row, "text"))).distinct().toList();
    }

    private static Stream<String> buildingsIn(String text) {
        return BUILDINGS.matcher(Normalizer.normalize(text, Normalizer.Form.NFKC)).results()
            .map(result -> result.group(1) + "号楼");
    }

    private List<Map<String,Object>> states(long id, String building, String date) {
        return rows(lifecycle.snapshot(id, building, date), "results").stream()
            .filter(row -> !"unconfirmed".equals(row.get("status")) || !rows(row, "upcoming").isEmpty()
                || Boolean.TRUE.equals(row.get("review_required")))
            .sorted(Comparator.comparing(row -> string(row, "item"))).toList();
    }

    private static Map<String,Object> arrangement(List<Map<String,Object>> docs, String building, String date,
                                                   List<Map<String,Object>> states) {
        var resolved = NoticeRules.resolve(docs, building, date);
        if (states.stream().noneMatch(FamilySnapshot::blocksSchedule)) return resolved;
        var safeRows = rows(resolved, "rows").stream().filter(FamilySnapshot::nonScheduleField).toList();
        var safeConflicts = rows(resolved, "conflicts").stream().filter(FamilySnapshot::nonScheduleField).toList();
        var result = new LinkedHashMap<>(resolved);
        result.put("rows", safeRows);
        result.put("conflicts", safeConflicts);
        result.put("schedule_restricted", true);
        return Collections.unmodifiableMap(result);
    }

    private static boolean blocksSchedule(Map<String,Object> state) {
        return Boolean.TRUE.equals(state.get("review_required")) || Set.of("paused", "rescheduled", "cancelled", "conflict")
            .contains(string(state, "status"));
    }

    private static boolean nonScheduleField(Map<String,Object> row) {
        return !Set.of("time", "place").contains(string(row, "field"));
    }

    private List<Map<String,Object>> future(long id, List<Map<String,Object>> docs, String building, String today,
                                            Map<String,Object> current, List<Map<String,Object>> states) {
        var ruleDates = docs.stream().flatMap(doc -> rows(doc, "rules").stream())
            .filter(rule -> building.equals(rule.get("building"))).map(rule -> string(rule, "effective_from"));
        var dates = Stream.concat(ruleDates, states.stream().flatMap(FamilySnapshot::transitionDates))
            .filter(date -> date.length() == 10 && date.compareTo(today) > 0).distinct().sorted().toList();
        List<Map<String,Object>> changes = new ArrayList<>();
        Object previous = meaning(current);
        for (String date : dates) {
            var next = arrangement(docs, building, date, states(id, building, date));
            Object meaning = meaning(next);
            if (!previous.equals(meaning)) changes.add(Map.of("date", date, "status", next.get("status"),
                "rows", next.get("rows"), "conflicts", next.get("conflicts"),
                "schedule_restricted", Boolean.TRUE.equals(next.get("schedule_restricted"))));
            previous = meaning;
        }
        return List.copyOf(changes);
    }

    private static Stream<String> transitionDates(Map<String,Object> state) {
        return Stream.concat(Stream.of(state), rows(state, "upcoming").stream()).flatMap(entry -> {
            String from = string(entry, "effective_from");
            String through = string(entry, "effective_to");
            return through.isEmpty() ? Stream.of(from) : Stream.of(from, LocalDate.parse(through).plusDays(1).toString());
        });
    }

    private static List<?> meaning(Map<String,Object> arrangement) {
        String status = string(arrangement, "status");
        if (Set.of("no_rules", "unknown").contains(status)) {
            status = Boolean.TRUE.equals(arrangement.get("correction_review_required")) ? "review_required" : "unconfirmed";
        }
        return List.of(status, Boolean.TRUE.equals(arrangement.get("schedule_restricted")),
            rows(arrangement, "rows").stream().map(FamilySnapshot::rowMeaning).toList(),
            rows(arrangement, "conflicts").stream().map(row -> List.of(row.get("field"), rows(row, "alternatives")
                .stream().map(FamilySnapshot::rowMeaning).distinct().sorted(Comparator.comparing(Object::toString)).toList())).toList());
    }

    private static List<?> rowMeaning(Map<String,Object> row) {
        var citation = (Map<?,?>) row.get("citation");
        String evidence = Objects.toString(citation.get("text"), "");
        String[] clauses = evidence.split("[。！？；]");
        List<String> conditions = Arrays.stream(clauses)
            .filter(clause -> clause.matches(".*(?:仅|只限|除外|例外|如需|如果|若|需|须|代办|暂停|取消|延期|不得|不能|任选|二选一|自愿).*"))
            .filter(clause -> appliesTo(clause, string(row, "building")))
            .map(String::strip).distinct().sorted().toList();
        return List.of(row.get("field"), row.get("value"), conditions);
    }

    private static boolean appliesTo(String clause, String building) {
        var names = buildingsIn(clause).toList();
        return names.isEmpty() || names.contains(building);
    }

    private static List<?> stateMeaning(Map<String,Object> row) {
        var previous = stateConclusion(row);
        var changes = new ArrayList<List<?>>();
        for (var next : rows(row, "upcoming")) {
            var conclusion = stateConclusion(next);
            if (!previous.equals(conclusion)) changes.add(List.of(string(next, "effective_from"), conclusion));
            previous = conclusion;
        }
        return List.of(string(row, "item"), stateConclusion(row), changes);
    }

    private static List<?> stateConclusion(Map<String,Object> row) {
        return List.of(string(row, "status"), string(row, "rescheduled_to"), string(row, "effective_to"),
            rows(row, "alternatives").stream().map(alternative -> List.of(string(alternative, "status"),
                string(alternative, "rescheduled_to"), string(alternative, "effective_to")))
                .distinct().sorted(Comparator.comparing(Object::toString)).toList());
    }

    private String hash(Object value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(value)));
        } catch (JsonProcessingException | NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    @SuppressWarnings("unchecked")
    static List<Map<String,Object>> rows(Map<String,Object> row, String key) {
        return (List<Map<String,Object>>) row.getOrDefault(key, List.of());
    }

    static String string(Map<String,Object> row, String key) {
        return Objects.toString(row.get(key), "");
    }
}
