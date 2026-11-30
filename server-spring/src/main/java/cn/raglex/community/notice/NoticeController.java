package cn.raglex.community.notice;

import cn.raglex.community.ai.SpeechEvidence;
import cn.raglex.community.ai.NoticeTexts;
import cn.raglex.community.ai.SeniorBriefs;
import cn.raglex.community.lifecycle.ServiceLifecycle;
import cn.raglex.community.shared.ApiError;
import cn.raglex.community.shared.Limits;
import cn.raglex.community.shared.PublicSources;
import java.util.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import static cn.raglex.community.notice.NoticeRules.*;

@RestController
@RequestMapping("/api")
public class NoticeController {
    private static final Set<String> INTENTS = Set.of("overview", "place", "materials", "time");
    private final NoticeService service;
    private final PublicSources sources;
    private final SpeechEvidence speech;
    private final Limits limits;
    private final ServiceLifecycle lifecycle;
    private final SeniorBriefs briefs;
    private final int utcOffset;

    public NoticeController(NoticeService service, PublicSources sources, SpeechEvidence speech, Limits limits,
                            ServiceLifecycle lifecycle, SeniorBriefs briefs,
                            @Value("${COMMUNITY_UTC_OFFSET:8}") int utcOffset) {
        this.service = service;
        this.sources = sources;
        this.speech = speech;
        this.limits = limits;
        this.lifecycle = lifecycle;
        this.briefs = briefs;
        this.utcOffset = utcOffset;
    }

    @GetMapping("/staff/notices")
    public Map<String, Object> staffList() {
        return success(service.listStaff());
    }

    @GetMapping("/staff/notices/page")
    public Map<String,Object> staffPage(@ModelAttribute NoticePageReqVO request) {
        return success(service.pageStaff(request));
    }

    @PostMapping("/staff/notice-imports")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> upload(@RequestParam(required = false) MultipartFile file, @RequestAttribute long staffId,
                                      HttpServletRequest request) {
        if (request.getContentLengthLong() > 1_114_112 || file != null && file.getSize() > 1_114_112) {
            throw new ApiError(413, "请求体积超出限制");
        }
        limits.check("imports", Long.toString(staffId), 20);
        return success(service.importFile(file, staffId));
    }

    @PostMapping("/staff/notices")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> create(@RequestBody Map<String, Object> body, @RequestAttribute long staffId) {
        return success(service.create(body, staffId));
    }

    @GetMapping("/staff/notices/{id}/draft")
    public Map<String, Object> draft(@PathVariable long id) {
        return success(service.draft(id));
    }

    @PutMapping("/staff/notices/{id}/draft")
    public Map<String, Object> update(@PathVariable long id, @RequestBody Map<String, Object> body,
                                      @RequestAttribute long staffId) {
        return success(service.update(id, body, staffId));
    }

    @PostMapping("/staff/notices/{id}/impact-preview")
    public Map<String, Object> impact(@PathVariable long id, @RequestBody Map<String, Object> body) {
        return success(service.impact(id, integer(body, "expected_revision", true), targetDate("", utcOffset)));
    }

    @PostMapping("/staff/notices/{id}/publish")
    public Map<String, Object> publish(@PathVariable long id, @RequestBody Map<String, Object> body,
                                       @RequestAttribute long staffId) {
        return success(service.publish(id, body, staffId));
    }

    @PostMapping("/staff/notices/{id}/withdraw")
    public Map<String, Object> withdraw(@PathVariable long id, @RequestBody Map<String, Object> body) {
        return success(service.withdraw(id, integer(body, "expected_revision", true)));
    }

    @GetMapping("/notices")
    @Transactional(readOnly = true)
    public Map<String, Object> list(@RequestParam Map<String, String> query) {
        String audience = text(query, "audience", 80, "适用对象", false);
        String topic = text(query, "topic", 80, "主题", false);
        var cards = sources.list();
        var changed = new HashSet<>(lifecycle.noticeIdsWithEvents());
        for (var card : cards) {
            if (card.get("parent_notice_id") instanceof Number parent) changed.add(parent.longValue());
        }
        return success(cards.stream()
            .filter(doc -> audience.isEmpty() || audience.equals(doc.get("audience")))
            .filter(doc -> topic.isEmpty() || topic.equals(doc.get("topic")))
            .map(doc -> {
                Number group = (Number) (doc.get("parent_notice_id") == null ? doc.get("id") : doc.get("parent_notice_id"));
                if (!changed.contains(group.longValue())) return doc;
                var card = new LinkedHashMap<>(doc);
                card.put("summary", "请打开通知，查看适合您楼栋的当前办理安排。");
                return card;
            }).toList());
    }

    @GetMapping("/notices/{id}")
    @Transactional(readOnly = true)
    public Map<String, Object> detail(@PathVariable long id) {
        var result = new LinkedHashMap<>(sources.notice(id));
        var documents = sources.documents(id);
        var base = documents.get(0);
        var snapshot = fields("base_id", base.get("id"), "base_version", base.get("version"),
            "sources_signature", result.get("sources_signature"), "as_of", targetDate("", utcOffset),
            "sources", documents.stream().map(NoticeController::changeSource).toList());
        result.put("change_snapshot", snapshot);
        result.put("has_service_status", lifecycle.hasPublishedEvents(id));
        result.put("explanation", NoticeTexts.explainRelative(Objects.toString(result.get("explanation"), ""), utcOffset));
        return success(result);
    }

    private record RuleScope(String building, String field, String start) {}

    private static Map<String, Object> changeSource(Map<String, Object> doc) {
        var scopes = rows(doc, "rules").stream().map(rule -> new RuleScope((String) rule.get("building"),
            (String) rule.get("field"), Objects.toString(rule.get("effective_from"), "")))
            .distinct().sorted(Comparator.comparing(RuleScope::building).thenComparing(RuleScope::field)
                .thenComparing(RuleScope::start)).toList();
        String kind = doc.get("parent_notice_id") == null ? "base" : scopes.isEmpty() ? "text" : "structured";
        var starts = scopes.stream().map(RuleScope::start).filter(start -> !start.isEmpty()).distinct().sorted().toList();
        return fields("id", doc.get("id"), "version", doc.get("version"), "title", doc.get("title"), "kind", kind,
            "effective_from", starts, "has_immediate_rules", scopes.stream().anyMatch(scope -> scope.start().isEmpty()),
            "fields", scopes.stream().map(scope -> fields("field", scope.field(), "building", scope.building(),
                "effective_from", scope.start().isEmpty() ? null : scope.start())).toList());
    }

    @GetMapping("/notices/{id}/arrangements")
    @Transactional(readOnly = true)
    public Map<String, Object> arrangements(@PathVariable long id, @RequestParam Map<String, String> query) {
        String date = targetDate(text(query, "date", 10, "办理日期", false), utcOffset);
        String building = text(query, "building", 40, "楼栋", false);
        if ((building.isEmpty() || !buildingName(building).isEmpty()) && lifecycle.restrictsGuidance(id, building, date)) {
            var response = guide(id, query);
            @SuppressWarnings("unchecked") var blocked = new LinkedHashMap<>((Map<String, Object>) response.get("data"));
            blocked.put("basis", "service_status");
            return success(blocked);
        }
        var result = new LinkedHashMap<>(resolve(sources.documents(id), building, date));
        result.putAll(fields("target_date", date, "basis", "staff_approved", "sources_signature", sources.signature(id)));
        return success(result);
    }

    @GetMapping("/notices/{id}/guide")
    @Transactional(readOnly = true)
    public Map<String, Object> guide(@PathVariable long id, @RequestParam Map<String, String> query) {
        return guide(id, query, null);
    }

    public Map<String, Object> listeningGuide(long id, Map<String, String> query, Set<Long> corrections) {
        return guide(id, query, corrections);
    }

    private Map<String, Object> guide(long id, Map<String, String> query, Set<Long> corrections) {
        var notice = sources.notice(id);
        String intent = text(query, "intent", 20, "指引类型", false);
        if (intent.isEmpty()) intent = "overview";
        if (!INTENTS.contains(intent)) throw invalid("请选择有效的指引类型");
        String version = text(query, "version", 10, "公告版本", false);
        String signature = text(query, "sources_signature", 64, "来源版本", false);
        int currentVersion = ((Number) notice.get("version")).intValue();
        String currentSignature = (String) notice.get("sources_signature");
        if ((!version.isEmpty() && !version.equals(Integer.toString(currentVersion)))
            || (!signature.isEmpty() && !signature.equals(currentSignature))) {
            throw new ApiError(409, "公告或补充说明已更新，请刷新后查看指引");
        }
        String date = targetDate(text(query, "date", 10, "办理日期", false), utcOffset);
        String building = text(query, "building", 40, "楼栋", false);
        var original = sources.documents(id);
        String lifecycleSignature = lifecycle.lifecycleSignature(id);
        boolean validBuilding = building.isEmpty() || !buildingName(building).isEmpty();
        var snapshot = new LinkedHashMap<>(lifecycle.snapshot(id, validBuilding ? building : "", date));
        if (!validBuilding) snapshot.put("results", List.of());
        boolean restricted = validBuilding && lifecycle.restrictsGuidance(id, building, date);
        var lifecycleBuildings = (List<?>) snapshot.get("buildings");
        var candidateBuildings = new ArrayList<Object>(lifecycleBuildings);
        if (validBuilding && !building.isEmpty()) candidateBuildings.add(building);
        var documents = original.size() > 1 || !lifecycleSignature.isEmpty()
            ? ApprovedGuideRules.enrich(original, briefs.approvedPoints(original.get(0)), candidateBuildings) : original;
        if (corrections != null) documents = NoticeRules.playbackDocuments(documents, corrections, date);
        String fallback = documents.size() == 1 && lifecycleSignature.isEmpty() ? (String) notice.get("explanation") : "";
        var result = new LinkedHashMap<>(NoticeGuide.build(documents, intent, building, date, fallback));
        var knownBuildings = new TreeSet<>(BUILDING_ORDER);
        for (var name : (List<?>) result.get("buildings")) addBuilding(knownBuildings, name);
        for (var name : lifecycleBuildings) addBuilding(knownBuildings, name);
        boolean localCorrectionWithGeneralEvidence = documents.size() > 1
            && rows(documents.get(0), "rules").stream().anyMatch(rule -> Boolean.TRUE.equals(rule.get("general_evidence")));
        boolean selectBuilding = restricted && building.isEmpty() && (knownBuildings.size() > 1 || localCorrectionWithGeneralEvidence);
        var statusView = lifecycleView(snapshot, restricted, selectBuilding);
        result.putAll(fields("buildings", knownBuildings, "lifecycle", statusView,
            "lifecycle_restricted", restricted, "lifecycle_signature", lifecycleSignature));
        if (!restricted && building.isEmpty() && localCorrectionWithGeneralEvidence) {
            String requestBuilding = "局部更正按楼栋适用，请选定楼栋后查看。";
            result.putAll(fields("status", "select_building", "rows", List.of(), "conflicts", List.of(), "batches", List.of(),
                "changes", List.of(), "materials", List.of(), "check_points", NoticeGuide.checklist(List.of(), List.of(), Map.of()),
                "message", requestBuilding, "speech_text", requestBuilding));
        }
        if (restricted) {
            result.putAll(fields("status", selectBuilding ? "select_building" : "service_status", "rows", List.of(),
                "conflicts", List.of(), "batches", List.of(), "changes", List.of(), "materials", List.of(),
                "approved_overview", "", "check_points", NoticeGuide.checklist(List.of(), List.of(), Map.of()),
                "message", statusView.get("message"), "speech_text", statusView.get("message")));
        }
        if (!lifecycleSignature.equals(lifecycle.lifecycleSignature(id)))
            throw new ApiError(409, "事项状态已更新，请刷新后查看指引");
        String answer = (String) result.get("speech_text");
        if (answer.codePointCount(0, answer.length()) <= 600) {
            var citations = restricted ? rows(statusView, "results").stream()
                .filter(item -> item.get("citation") instanceof Map<?, ?>).map(NoticeRules::citation).toList()
                : ((String) result.get("approved_overview")).isEmpty()
                    ? rows(result, "rows").stream().map(NoticeRules::citation).toList()
                    : rows(documents.get(0), "paragraphs");
            result.putAll(speech.guideFields(id, currentVersion, currentSignature, lifecycleSignature, answer, citations));
        }
        result.put("version", currentVersion);
        result.put("sources_signature", currentSignature);
        return success(result);
    }

    private static void addBuilding(Set<String> buildings, Object value) {
        String name = buildingName(value);
        if (!name.isEmpty()) buildings.add(name);
    }

    private static Map<String, Object> lifecycleView(Map<String, Object> snapshot, boolean restricted, boolean selectBuilding) {
        var view = new LinkedHashMap<>(snapshot);
        var present = rows(snapshot, "results").stream().map(NoticeController::statusText).filter(line -> !line.isEmpty()).toList();
        String message = selectBuilding ? "各楼栋的事项状态可能不同，请先选择楼栋，再查看能否办理。"
            : present.isEmpty() && restricted ? "当前事项状态待核实，请向社区确认后再前往。" : String.join("。", present);
        view.put("message", message);
        return view;
    }

    private static String statusText(Map<String, Object> item) {
        String status = Objects.toString(item.get("status"), "");
        if ("unconfirmed".equals(status) && !Boolean.TRUE.equals(item.get("review_required"))) return "";
        String message = Objects.toString(item.get("message"), "").replaceFirst("。$", "");
        return "rescheduled".equals(status) ? message + "。请向社区核实办理地点和材料" : message;
    }

    private static Map<String, Object> success(Object data) {
        return Map.of("success", true, "data", data);
    }
}

