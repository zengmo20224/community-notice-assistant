package cn.raglex.community.listening;

import cn.raglex.community.lifecycle.ServiceLifecycle;
import cn.raglex.community.notice.NoticeController;
import cn.raglex.community.notice.NoticeRules;
import cn.raglex.community.ai.SpeechEvidence;
import cn.raglex.community.shared.ApiError;
import cn.raglex.community.shared.PublicSources;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import static cn.raglex.community.listening.ListeningRepository.Event;

@Service
class ListeningEvidence {
    private final ServiceLifecycle lifecycle;
    private final NoticeController notices;
    private final SpeechEvidence speech;
    private final PublicSources sources;
    private final int offset;

    ListeningEvidence(ServiceLifecycle lifecycle, NoticeController notices, SpeechEvidence speech, PublicSources sources,
                      @Value("${COMMUNITY_UTC_OFFSET:8}") int offset) {
        this.lifecycle = lifecycle;
        this.notices = notices;
        this.speech = speech;
        this.sources = sources;
        this.offset = offset;
    }

    record State(String stamp, List<Map<String,Object>> results) {
        boolean active() { return !results.isEmpty(); }
    }

    State state(Event event, String building, Set<Long> lifecycleNoticeIds) {
        List<Map<String,Object>> results = List.of();
        if (lifecycleNoticeIds.contains(event.baseId())) {
            var snapshot = lifecycle.snapshot(event.baseId(), building, "");
            results = rows(snapshot, "results").stream()
                .filter(row -> ListeningOrder.applies(event.buildings(), string(row, "building")))
                .filter(row -> row.containsKey("id") || restricted(row)).toList();
        }
        String scope = !building.isEmpty() ? building : event.buildings().isEmpty() ? "" : "all";
        return new State(stamp(scope, results), results);
    }

    private static String stamp(String scope, List<Map<String,Object>> results) {
        if (scope.isEmpty() && results.isEmpty()) return "";
        var markers = results.stream().map(row -> List.of(
            string(row, "id"), string(row, "building"), string(row, "item"), string(row, "status"),
            string(row, "effective_from"), string(row, "effective_to"), string(row, "rescheduled_to"),
            string(row, "alternatives"))).map(Object::toString).sorted().toList();
        return digest(scope + "|" + String.join("|", markers));
    }

    static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    Set<Long> lifecycleNoticeIds() {
        return lifecycle.noticeIdsWithEvents();
    }

    SpeechEvidence.BriefPlayback confirmedBriefPlayback(long id, String speechToken) {
        return speech.confirmedBriefPlayback(id, speechToken);
    }

    boolean matchesCurrentBriefStart(Event base, java.util.function.Predicate<String> containsAttempt) {
        var proof = speech.approvedCurrentBrief(base.id(), base.version());
        if (!(proof.get("speech_token") instanceof String token)) return false;
        return containsAttempt.test(speech.confirmedBriefPlayback(base.id(), token).attempt());
    }

    Map<String,Object> recall(Event base, String building, ListeningRepository.Recall recall,
                              State state, List<Event> current) {
        var citations = new LinkedHashSet<Map<String,Object>>();
        String scope = building.isEmpty() ? "" : building + "，";
        String message = "请留意，您先前听过的适老简版有误。";
        var source = sources.notice(base.id());
        boolean stillCurrent = recall.version() == base.version() && recall.current()
            && rows(source, "corrections").isEmpty() && Objects.toString(lifecycle.lifecycleSignature(base.id()), "").isEmpty();
        if (stillCurrent) {
            addSource(base, citations, recall.paragraph());
            if (!citations.isEmpty()) {
                return fields(base, scope + message + recall.wrong().replaceFirst("[。！？]+$", "") + "。"
                    + recall.instruction(), citations);
            }
        }
        var replacement = arrangement(base, base, building, state, "current_arrangement", current, Set.of(), Map.of(), List.of(), false);
        citations.addAll(rows(replacement, "citations"));
        return fields(base, scope + message + string(replacement, "speech_text"), citations);
    }
    Map<String,Object> arrangement(Event base, Event selected, String building, State state, String mode,
                                   List<Event> current, Set<Long> changed, Map<String,Object> previous, List<String> restored,
                                   boolean allowBrief) {
        boolean full = "current_arrangement".equals(mode);
        var citations = new LinkedHashSet<Map<String,Object>>();
        var statements = new LinkedHashSet<String>();
        var scopes = building.isEmpty() ? new TreeSet<>(base.buildings()) : new TreeSet<>(Set.of(building));
        if (building.isEmpty()) {
            current.forEach(event -> scopes.addAll(event.buildings()));
            state.results().forEach(row -> scopes.add(string(row, "building")));
        }
        if (scopes.isEmpty()) scopes.add("");
        String signature = sources.signature(base.id());
        boolean distinguish = scopes.size() > 1;
        boolean briefSafe = allowBrief;
        for (String affected : scopes) {
            var statuses = state.results().stream().filter(row -> affected.equals(row.get("building"))).toList();
            statuses.forEach(row -> addStatus(row, citations, statements));
            if (statuses.stream().noneMatch(ListeningEvidence::restricted)) {
                briefSafe &= addArrangement(base, current, affected, "", signature, full, changed, previous, restored, distinguish, citations, statements);
                addFuture(base, current, affected, signature, full, changed, previous, restored, distinguish, citations, statements);
            }
        }
        if (statements.isEmpty()) {
            if (briefSafe) {
                var brief = speech.approvedCurrentBrief(base.id(), base.version());
                if (!brief.isEmpty()) return brief;
            }
            addSource(selected, citations);
            statements.add("请查看当前通知原文，或向社区核实适用安排。");
        }
        String prefix = full ? "现在的办理安排。" : "办理安排有更新。";
        if (!distinguish && !scopes.getFirst().isEmpty() && state.results().isEmpty()) {
            prefix += "本条涉及" + scopes.getFirst() + "。";
        }
        return fields(base, join(prefix, statements), citations);
    }

    private Map<String,Object> fields(Event base, String text, Set<Map<String,Object>> citations) {
        var result = new LinkedHashMap<String,Object>();
        result.put("speech_text", text);
        result.put("citations", List.copyOf(citations));
        result.putAll(speech.guideFields(base.id(), base.version(), sources.signature(base.id()),
            lifecycle.lifecycleSignature(base.id()), text, List.copyOf(citations)));
        return result;
    }

    private static String join(String prefix, Set<String> statements) {
        var spoken = new StringBuilder(prefix);
        for (String line : statements) {
            if (spoken.codePointCount(0, spoken.length()) + line.codePointCount(0, line.length()) > 570) {
                return spoken.append("其余内容请查询当前办理指引。").toString();
            }
            spoken.append(line);
        }
        return spoken.toString();
    }

    private void addFuture(Event base, List<Event> current, String building, String signature,
                           boolean full, Set<Long> changed, Map<String,Object> previous, List<String> restored, boolean distinguish, Set<Map<String,Object>> citations, Set<String> statements) {
        String today = NoticeRules.targetDate("", offset);
        var documents = new ArrayList<>(current);
        if (full || base.revised()) documents.add(base);
        documents.stream().flatMap(event -> rows(sources.notice(event.id()), "rules").stream())
            .filter(row -> building.equals(row.get("building"))).map(row -> string(row, "effective_from"))
            .filter(date -> date.compareTo(today) > 0).distinct().sorted().limit(4)
            .forEach(date -> addArrangement(base, current, building, date, signature, full, changed, previous, restored, distinguish, citations, statements));
    }

    private boolean addArrangement(Event base, List<Event> current, String building, String date, String signature,
                                boolean full, Set<Long> changed, Map<String,Object> previous, List<String> restored, boolean distinguish, Set<Map<String,Object>> citations, Set<String> statements) {
        var request = new HashMap<String,String>(Map.of("building", building, "date", date,
            "version", Integer.toString(base.baseVersion()), "sources_signature", signature));
        var active = new HashSet<>(current.stream().map(Event::id).toList());
        var guide = map(notices.listeningGuide(base.id(), request, Set.copyOf(active)).get("data"));
        if (Boolean.TRUE.equals(guide.get("lifecycle_restricted"))) {
            rows(map(guide.get("lifecycle")), "results").forEach(row -> addStatus(row, citations, statements));
            return false;
        }
        if (!full && !current.isEmpty()) active.retainAll(changed);
        if (full || base.revised() && (current.isEmpty() || !previous.isEmpty())) active.add(base.id());
        String effectiveDate = NoticeRules.targetDate(date, offset);
        var previousRows = previous.isEmpty() ? List.<Map<String,Object>>of()
            : rows(NoticeRules.resolve(List.of(previous), building, effectiveDate), "rows");
        for (var conflict : rows(guide, "conflicts")) {
            var alternatives = rows(conflict, "alternatives");
            if (!full && alternatives.stream().noneMatch(row -> map(row.get("citation")).get("notice_id") instanceof Number id &&
                active.contains(id.longValue())) && !restored.contains(building + ":" + string(conflict, "field"))) continue;
            String label = switch (string(conflict, "field")) {
                case "time" -> "时间";
                case "place" -> "地点";
                case "materials" -> "材料";
                default -> "办理条件";
            };
            statements.add((building.isEmpty() ? "" : building + "，") + label + "有不同说法，请向社区核实。");
            alternatives.stream().map(row -> map(row.get("citation"))).filter(row -> !row.isEmpty()).forEach(citations::add);
        }
        for (var row : rows(guide, "rows")) {
            var citation = map(row.get("citation"));
            boolean reinstated = restored.contains(building + ":" + string(row, "field"));
            if (!(citation.get("notice_id") instanceof Number id) || !active.contains(id.longValue()) && !reinstated) continue;
            if (!date.isEmpty() && !date.equals(string(row, "effective_from"))) continue;
            if (!reinstated && id.longValue() == base.id() && previousRows.stream().anyMatch(old -> sameField(old, row))) continue;
            String spoken = string(row, "playback_value");
            String value = spoken.isBlank() ? string(row, "display_value") : spoken;
            if (!distinguish && !building.isEmpty() && value.startsWith(building + "，")) {
                value = value.substring(building.length() + 1);
            }
            if (java.util.regex.Pattern.compile("[1-9][0-9]{0,3}号楼").matcher(value).results()
                .anyMatch(match -> !match.group().equals(building))) {
                statements.add(building + "，该事项涉及多个楼栋，请查看原文或向社区核实。");
            } else {
                String when = date.isEmpty() ? "" : "自" + spokenDate(date) + "起，";
                statements.add(when + (!distinguish || building.isEmpty() ? "" : building + "，") + value.replaceFirst("。+$", "") + "。");
            }
            citations.add(citation);
        }
        if ((!previousRows.isEmpty() || !restored.isEmpty()) && date.isEmpty() && !Boolean.TRUE.equals(guide.get("correction_review_required"))) {
            var currentFields = java.util.stream.Stream.concat(rows(guide, "rows").stream(), rows(guide, "conflicts").stream())
                .map(row -> string(row, "field")).collect(java.util.stream.Collectors.toSet());
            var oldFields = previousRows.stream().map(row -> string(row, "field"));
            var restoredFields = restored.stream().filter(field -> field.startsWith(building + ":"))
                .map(field -> field.substring(building.length() + 1));
            java.util.stream.Stream.concat(oldFields, restoredFields).filter(field -> !currentFields.contains(field)).distinct()
                .forEach(field -> statements.add((building.isEmpty() ? "" : building + "，")
                    + "当前通知未确认原先的" + fieldLabel(field) + "，请向社区核实。"));
            if (!statements.isEmpty() && citations.isEmpty()) addSource(base, citations);
        }
        if (full && building.isEmpty() && statements.isEmpty()) {
            String overview = string(guide, "approved_overview");
            if (!overview.isBlank()) {
                statements.add(overview);
                addSource(base, citations);
            }
        }
        return guide.containsKey("rows") && guide.containsKey("conflicts")
            && rows(guide, "rows").isEmpty() && rows(guide, "conflicts").isEmpty()
            && !Boolean.TRUE.equals(guide.get("correction_review_required"));
    }
    private static boolean sameField(Map<String,Object> before, Map<String,Object> current) {
        return Objects.equals(before.get("field"), current.get("field"))
            && Objects.equals(before.get("value"), current.get("value"))
            && Objects.equals(before.get("effective_from"), current.get("effective_from"))
            && Objects.equals(map(before.get("citation")).get("text"), map(current.get("citation")).get("text"));
    }

    private static String fieldLabel(String field) {
        return switch (field) {
            case "time" -> "时间";
            case "place" -> "地点";
            case "materials" -> "材料";
            default -> "办理条件";
        };
    }
    private void addSource(Event event, Set<Map<String,Object>> citations) {
        addSource(event, citations, 1);
    }

    private void addSource(Event event, Set<Map<String,Object>> citations, int paragraph) {
        var doc = sources.notice(event.id());
        if (!String.valueOf(event.version()).equals(string(doc, "version"))) throw new ApiError(409, "通知已更新，请刷新收听队列");
        rows(doc, "paragraphs").stream().filter(p -> Objects.equals(p.get("number"), paragraph)).findFirst().ifPresent(p -> citations.add(Map.of(
            "notice_id", event.id(), "version", event.version(), "paragraph", p.get("number"),
            "title", event.title(), "text", p.get("text"))));
    }

    private static String spokenDate(String value) {
        var date = java.time.LocalDate.parse(value);
        return date.getYear() + "年" + date.getMonthValue() + "月" + date.getDayOfMonth() + "日";
    }

    private static void addStatus(Map<String,Object> row, Set<Map<String,Object>> citations, Set<String> statements) {
        if (!row.containsKey("id") && !restricted(row)) return;
        var citation = map(row.get("citation"));
        if (!citation.isEmpty()) citations.add(citation);
        rows(row, "alternatives").stream().map(option -> map(option.get("citation")))
            .filter(option -> !option.isEmpty()).forEach(citations::add);
        String message = string(row, "message");
        if ("rescheduled".equals(row.get("status"))) message += "请向社区核实办理地点和材料。";
        statements.add(message);
    }

    private static boolean restricted(Map<String,Object> row) {
        return Boolean.TRUE.equals(row.get("review_required"))
            || Set.of("paused", "rescheduled", "cancelled").contains(row.get("status"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String,Object> map(Object value) {
        return value instanceof Map<?,?> row ? (Map<String,Object>) row : Map.of();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String,Object>> rows(Map<String,Object> row, String key) {
        return (List<Map<String,Object>>) row.getOrDefault(key, List.of());
    }

    private static String string(Map<String,Object> row, String key) {
        return Objects.toString(row.get(key), "");
    }
}















