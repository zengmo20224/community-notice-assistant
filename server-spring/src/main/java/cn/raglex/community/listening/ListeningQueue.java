package cn.raglex.community.listening;

import cn.raglex.community.contacts.ResidentContacts;
import cn.raglex.community.shared.ApiError;
import cn.raglex.community.shared.Tokens;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static cn.raglex.community.listening.ListeningRepository.Event;
import static cn.raglex.community.listening.ListeningRepository.Pending;
import static cn.raglex.community.listening.ListeningEvidence.State;

@Service
class ListeningQueue {
    private static final String PURPOSE = "community-listening-item-v1";
    private final ListeningRepository repository;
    private final ListeningEvidence evidence;
    private final ResidentContacts contacts;
    private final Tokens tokens;
    private final ZoneOffset zone;

    ListeningQueue(ListeningRepository repository, ListeningEvidence evidence, ResidentContacts contacts,
                   Tokens tokens, @Value("${COMMUNITY_UTC_OFFSET:8}") int offset) {
        this.repository = repository;
        this.evidence = evidence;
        this.contacts = contacts;
        this.tokens = tokens;
        this.zone = ZoneOffset.ofHours(offset);
    }

    private record Item(Event event, String kind, int order, long pendingId, State state) {
        String receipt() { return event.key() + ":" + state.stamp(); }
        String id() { return event.baseId() + ":" + event.baseVersion() + ":" + receipt() + ":" + pendingId; }
    }

    @Transactional(readOnly = true)
    public List<Map<String,Object>> queue(Long user, String building, boolean includeCompleted) {
        return queue(user, building, includeCompleted, Set.of(), Set.of(), false);
    }

    @Transactional(readOnly = true)
    public List<Map<String,Object>> queue(Long user, String requestedBuilding, boolean includeCompleted,
                                          Set<String> guestReceipts, Set<String> guestStarts, boolean replayFull) {
        String building = effectiveBuilding(user, requestedBuilding);
        Map<Long, Pending> pending = user == null ? Map.of() : repository.pending(user).stream()
            .collect(Collectors.toUnmodifiableMap(Pending::baseId, Function.identity()));
        var completed = user == null ? guestReceipts : Set.copyOf(repository.receipts(user));
        var started = user == null ? guestStarts : Set.copyOf(repository.starts(user));
        var events = repository.events();
        var byBase = events.stream().collect(Collectors.groupingBy(Event::baseId, LinkedHashMap::new, Collectors.toList()));
        var lifecycleNoticeIds = evidence.lifecycleNoticeIds();
        var candidates = new ArrayList<Item>();
        var now = Instant.now();
        var today = LocalDate.ofInstant(now, zone);
        var recalls = replayFull || started.isEmpty() ? List.<ListeningRepository.Recall>of() : repository.recalls();
        for (var group : byBase.values()) {
            Event base = group.stream().filter(event -> !event.correction()).findFirst().orElseThrow();
            if (!base.open(today) || !ListeningOrder.applies(base.buildings(), building)) continue;
            long familyId = Optional.ofNullable(pending.get(base.id())).map(Pending::id).orElse(0L);
            Item item = selection(base, group, building, lifecycleNoticeIds, now, familyId, Set.of());
            boolean partial = partial(base, building, started, completed);
            if (!replayFull && partial && resumable(item) && completed.contains(item.receipt())) {
                item = resume(item);
            }
            if (!replayFull && !includeCompleted && familyId == 0 && item != null && completed.contains(item.receipt())) item = null;
            var restored = restoredFields(base, building, completed);
            if (!replayFull && !restored.isEmpty()) {
                var restoration = restoredItem(base, building, familyId, lifecycleNoticeIds, restored);
                if (!completed.contains(restoration.receipt())) item = restoration;
            }
            var recall = recalls.stream().filter(row -> row.noticeId() == base.id()
                && started.contains(briefKey(row.noticeId(), row.version(), building, row.prior())))
                .filter(row -> completed.stream().noneMatch(key -> key.startsWith(base.id() + ":")
                    && key.endsWith(":" + recallItem(base, building, row).state().stamp()))).findFirst().orElse(null);
            if (recall != null) candidates.add(recallItem(base, building, recall));
            else if (item != null) candidates.add(item);
        }
        candidates.sort(Comparator.comparingInt(Item::order)
            .thenComparingLong(item -> item.order() == 3 ? item.pendingId() : 0));
        return views(candidates, user, building, events, lifecycleNoticeIds, started, completed, replayFull);
    }

    private List<String> restoredFields(Event base, String building, Set<String> completed) {
        if (completed.isEmpty()) return List.of();
        var active = activeRelated(base.id(), building).stream().map(Event::key).collect(Collectors.toSet());
        String today = LocalDate.now(zone).toString();
        return repository.relatedEditions(base.id(), base.version()).stream()
            .filter(previous -> !active.contains(previous.id() + ":" + previous.version())
                && completed.contains(coveredKey(previous.id(), previous.version(), building)))
            .flatMap(previous -> previous.rules().stream())
            .filter(rule -> building.isEmpty() || building.equals(rule.get("building")))
            .filter(rule -> Objects.toString(rule.get("effective_from"), "").compareTo(today) <= 0)
            .filter(rule -> rule.get("building") instanceof String && rule.get("field") instanceof String)
            .map(rule -> rule.get("building") + ":" + rule.get("field")).distinct().sorted().toList();
    }

    private Item restoredItem(Event base, String building, long family, Set<Long> lifecycleIds, List<String> restored) {
        var state = evidence.state(base, building, lifecycleIds);
        String stamp = ListeningEvidence.digest("restored|" + state.stamp() + "|" + scopedPublication(base.id(), building)
            + "|" + String.join("|", restored));
        return new Item(base, "correction_restored", 0, family, new State(stamp, state.results()));
    }
    private Item selection(Event base, List<Event> group, String building, Set<Long> lifecycleIds,
                           Instant now, long family, Set<String> completed) {
        var current = group.stream().filter(Event::correction).filter(event -> event.open(LocalDate.ofInstant(now, zone)))
            .filter(event -> ListeningOrder.applies(event.buildings(), building)).toList();
        var state = evidence.state(base, building, lifecycleIds);
        if (current.isEmpty()) return candidate(base, family, state, now, completed);
        var latest = current.getFirst();
        var version = ListeningEvidence.digest(state.stamp() + "|" + building + "|" + current.stream()
            .map(Event::key).collect(Collectors.joining("|")));
        var item = new Item(latest, "correction", 0, family, new State(version, state.results()));
        return family > 0 || !completed.contains(item.receipt()) ? item : null;
    }

    private static Item recallItem(Event base, String building, ListeningRepository.Recall recall) {
        var stamp = ListeningEvidence.digest("recall|" + building + "|" + recall.version() + "|" + recall.prior());
        return new Item(base, "brief_recall", -1, 0, new State(stamp, List.of()));
    }

    private String effectiveBuilding(Long user, String input) {
        String value = ListeningOrder.building(input);
        return value.isEmpty() && user != null ? contacts.building(user) : value;
    }

    private static String briefKey(long notice, int version, String building, String brief) {
        return notice + ":" + version + ":" + ListeningEvidence.digest("brief|" + building + "|" + brief);
    }

    private static String playbackKey(Event base, String building) {
        return playbackKey(base.id(), base.version(), building);
    }

    private static String playbackKey(long notice, int version, String building) {
        return notice + ":" + version + ":" + ListeningEvidence.digest("start|" + building);
    }

    private static String versionReceipt(Event base, String building) {
        return base.id() + ":" + base.version() + ":" + ListeningEvidence.digest("finished|" + building);
    }

    private static boolean partial(Event base, String building, Set<String> started, Set<String> completed) {
        int lastStarted = lastVersion(base, started, ListeningEvidence.digest("start|" + building));
        int lastFinished = lastVersion(base, completed, ListeningEvidence.digest("finished|" + building));
        return lastStarted > lastFinished;
    }

    private static int lastVersion(Event base, Set<String> keys, String stamp) {
        String prefix = base.id() + ":";
        return keys.stream().filter(key -> key.startsWith(prefix) && key.endsWith(":" + stamp))
            .mapToInt(key -> parseVersion(key, prefix)).filter(version -> version <= base.version()).max().orElse(0);
    }
    private static int priorVersion(Event base, String building, Set<String> started, Set<String> completed) {
        String prefix = base.id() + ":";
        var candidate = java.util.stream.Stream.concat(started.stream().filter(key -> key.endsWith(
            ":" + ListeningEvidence.digest("start|" + building))), completed.stream().filter(key -> key.endsWith(
            ":" + ListeningEvidence.digest("finished|" + building))));
        return candidate.filter(key -> key.startsWith(prefix))
            .mapToInt(key -> parseVersion(key, prefix)).filter(version -> version < base.version()).max().orElse(0);
    }

    private static int parseVersion(String key, String prefix) {
        try {
            return Integer.parseInt(key.substring(prefix.length(), key.lastIndexOf(':')));
        } catch (NumberFormatException invalidGuestVersion) {
            return 0;
        }
    }
    private static boolean resumable(Item item) {
        return item != null && (item.event().correction() || item.event().revised() || item.state().active());
    }

    private static Item resume(Item item) {
        String stamp = ListeningEvidence.digest("resume|" + item.state().stamp());
        return new Item(item.event(), "arrangement_resume", 6, item.pendingId(), new State(stamp, item.state().results()));
    }
    private boolean heardBefore(Event base, String building, Set<String> starts, Set<String> completed,
                                List<Event> events, Set<Long> lifecycleIds) {
        String scopedStart = ":" + ListeningEvidence.digest("start|" + building);
        String prefix = base.id() + ":";
        if (starts.stream().anyMatch(key -> key.startsWith(prefix) && key.endsWith(scopedStart))) return true;
        var state = evidence.state(base, building, lifecycleIds);
        if (completed.contains(base.key() + ":" + state.stamp())) return true;
        return events.stream().filter(event -> event.baseId() == base.id() && event.correction() &&
            ListeningOrder.applies(event.buildings(), building))
            .anyMatch(event -> completed.contains(standalone(event, building).receipt()));
    }
    private static Item candidate(Event event, long family, State state,
                                  Instant now, Set<String> completed) {
        boolean recent = ListeningOrder.recent(event.publishedAt(), now);
        boolean unread = !completed.contains(event.key() + ":" + state.stamp());
        if (event.correction()) return unread ? new Item(event, "correction", 0, family, state) : null;
        if (unread && state.active()) return new Item(event, "status", 1, family, state);
        if (unread && event.revised()) return new Item(event, "version", 2, family, state);
        if (family > 0) return new Item(event, "family", 3, family, state);
        if (!unread) return null;
        if (recent && event.policy().priority()) return new Item(event, "priority", 4, 0, state);
        if (recent && event.policy().senior()) return new Item(event, "priority", 5, 0, state);
        return new Item(event, "general", recent ? 6 : 7, 0, state);
    }

    private List<Map<String,Object>> views(List<Item> candidates, Long user, String building,
                                           List<Event> events, Set<Long> lifecycleNoticeIds, Set<String> started, Set<String> completed, boolean replayFull) {
        var selected = new HashSet<Long>();
        var byId = events.stream().collect(Collectors.toUnmodifiableMap(Event::id, Function.identity()));
        var views = new ArrayList<Map<String,Object>>();
        for (Item item : candidates) {
            if (!selected.add(item.event().baseId())) continue;
            Event base = byId.get(item.event().baseId());
            views.add(view(item, user, building, base, lifecycleNoticeIds, started, completed, events, replayFull));
            if (views.size() == 100) break;
        }
        return List.copyOf(views);
    }

    private Map<String,Object> view(Item item, Long user, String building, Event base, Set<Long> lifecycleNoticeIds, Set<String> started, Set<String> completed, List<Event> events, boolean replayFull) {
        Event event = item.event();
        boolean recall = item.kind().equals("brief_recall");
        boolean resume = item.kind().equals("arrangement_resume");
        boolean restored = item.kind().equals("correction_restored");
        String mode = recall ? "brief_recall" : resume ? "current_arrangement" : restored ? "changes"
            : event.correction() || item.state().active() || event.revised()
                ? !replayFull && !completed.contains(item.receipt()) && heardBefore(base, building, started, completed, events, lifecycleNoticeIds)
                    ? "changes" : "current_arrangement"
                : "normal";
        int earlierVersion = priorVersion(base, building, started, completed);
        boolean incomplete = mode.equals("changes") && partial(base, building, started, completed);
        if (incomplete && earlierVersion == 0 && !completed.contains(item.receipt())
                && canUseCurrentBrief(item.kind(), base, item.state(), lifecycleNoticeIds)
                && startedCurrentBrief(base, building, started)) {
            mode = "current_arrangement";
            incomplete = false;
        }
        var identity = new LinkedHashMap<>(Map.<String,Object>of("user", user == null ? 0 : user, "base", event.baseId(),
            "version", event.baseVersion(), "event", event.id(), "eventVersion", event.version(),
            "family", item.pendingId(), "building", building, "state", item.state().stamp(),
            "kind", item.kind(), "source", scopedPublication(event.baseId(), building)));
        identity.put("mode", mode);
        identity.put("partial", incomplete);
        identity.put("prior_version", earlierVersion);
        identity.put("restored", restored ? restoredFields(base, building, completed) : List.of());
        identity.put("known_receipts", completed.stream().filter(key -> key.startsWith(base.id() + ":") || events.stream()
            .anyMatch(related -> related.baseId() == base.id() && key.startsWith(related.id() + ":"))).limit(100).toList());
        var view = new LinkedHashMap<String,Object>();
        view.put("item_id", item.id());
        view.put("receipt_key", item.receipt());
        view.put("speech_mode", mode);
        view.put("playback_key", playbackKey(base, building));
        view.put("version_receipt_key", recall || incomplete ? "" : versionReceipt(base, building));
        var covered = recall || incomplete ? null : baseReceipt(item, building, base, lifecycleNoticeIds);
        view.put("base_receipt_key", covered == null ? "" : base.key() + ":" + covered.stamp());
        view.put("related_receipt_keys", event.correction() || restored ? activeRelated(base.id(), building).stream()
            .map(related -> standalone(related, building).receipt()).toList() : List.of());
        view.put("notice_id", event.baseId());
        view.put("version", event.baseVersion());
        view.put("event_notice_id", event.id());
        view.put("event_version", event.version());
        view.put("family_pending_id", item.pendingId());
        view.put("kind", item.kind());
        view.put("title", base.title());
        view.put("buildings", event.buildings());
        view.put("building", building);
        view.put("scope_notice", scope(event, building, item.state()));
        view.put("registration_until", event.policy().registrationUntil());
        view.put("expires_on", event.expiry());
        view.put("private_queue", user != null);
        view.put("token", tokens.sign(PURPOSE, identity, Duration.ofHours(2)));
        return view;
    }

    private static String scope(Event event, String building, State state) {
        List<String> names = event.buildings();
        if (!building.isEmpty() && (!names.isEmpty() || !state.results().isEmpty())) names = List.of(building);
        if (names.isEmpty()) names = state.results().stream().map(row -> row.get("building").toString()).distinct().toList();
        String prefix = event.correction() ? "通知更新。" : state.active() ? "办理状态更新。" : "";
        if (names.isEmpty()) return prefix;
        return prefix + "本条涉及" + String.join("、", names) + "。"
            + (building.isEmpty() ? "请听清适用楼栋；其他楼栋请查看自己的安排。" : "");
    }

    @Transactional(readOnly = true)
    public Map<String,Object> correctionSpeech(String token) {
        return correctionSpeech(token, false);
    }

    @Transactional(readOnly = true)
    public Map<String,Object> correctionSpeech(String token, boolean allowCurrentBrief) {
        var identity = tokens.verify(PURPOSE, token);
        var item = verifiedItem(identity);
        var base = repository.current(item.event().baseId());
        String building = (String) identity.get("building");
        String mode = (String) identity.get("mode");
        if ("normal".equals(mode)) throw new ApiError(400, "请使用通知适老简版或导语");
        if ("brief_recall".equals(mode)) {
            var recall = recallFor(base, building, item.state().stamp());
            var state = evidence.state(base, building, evidence.lifecycleNoticeIds());
            return evidence.recall(base, building, recall, state, activeRelated(base.id(), building));
        }
        var current = activeRelated(base.id(), building);
        @SuppressWarnings("unchecked")
        var known = Set.copyOf((List<String>) identity.getOrDefault("known_receipts", List.of()));
        var changed = current.stream().filter(event -> !known.contains(
            standalone(event, building).receipt()))
            .map(Event::id).collect(Collectors.toSet());
        var previous = "changes".equals(mode) && base.revised() && (current.isEmpty() || number(identity, "prior_version") > 0)
            ? repository.historical(base.id(), base.version(), (int) number(identity, "prior_version")) : Map.<String,Object>of();
        boolean allowBrief = allowCurrentBrief && "current_arrangement".equals(mode) && current.isEmpty()
            && canUseCurrentBrief((String) identity.get("kind"), base, item.state(), evidence.lifecycleNoticeIds());
        return evidence.arrangement(base, item.event(), building, item.state(), mode, current, changed, previous,
            restoredFields(identity), allowBrief);
    }

    private boolean canUseCurrentBrief(String kind, Event base, State state, Set<Long> lifecycleNoticeIds) {
        return "version".equals(kind) && base.buildings().isEmpty() && !state.active()
            && !lifecycleNoticeIds.contains(base.id()) && repository.relatedEditions(base.id(), base.version()).isEmpty();
    }

    private boolean startedCurrentBrief(Event base, String building, Set<String> started) {
        return started.stream().anyMatch(key -> key.startsWith(base.key() + ":"))
            && evidence.matchesCurrentBriefStart(base, attempt -> started.contains(briefKey(base.id(), base.version(), building, attempt)));
    }

    @Transactional
    public void start(long user, String token, String itemId) {
        var identity = tokens.verify(PURPOSE, token);
        if (number(identity, "user") != user) throw new ApiError(403, "此收听进度不属于当前账号");
        long base = number(identity, "base");
        int version = Math.toIntExact(number(identity, "version"));
        var signedId = base + ":" + version + ":" + number(identity, "event") + ":" + number(identity, "eventVersion")
            + ":" + identity.get("state") + ":" + number(identity, "family");
        if (!signedId.equals(itemId)) throw stale();
        if ("brief_recall".equals(identity.get("kind"))) return;
        repository.lockUser(user);
        String building = (String) identity.get("building");
        repository.start(user, base, version, building, playbackKey(base, version, building), "");
    }
    @Transactional
    public Map<String,Object> startBrief(Long user, long notice, String requestedBuilding, String speechToken) {
        if (user != null) repository.lockUser(user);
        String building = effectiveBuilding(user, requestedBuilding);
        var playback = evidence.confirmedBriefPlayback(notice, speechToken);
        int version = Math.toIntExact(playback.version());
        String attempt = playback.attempt();
        String versionKey = playbackKey(notice, version, building);
        String key = attempt.isEmpty() ? versionKey : briefKey(notice, version, building, attempt);
        if (user != null) {
            repository.start(user, notice, version, building, key, attempt);
            repository.start(user, notice, version, building, versionKey, "");
        }
        var result = new LinkedHashMap<String,Object>();
        result.put("playback_key", key);
        result.put("version_playback_key", versionKey);
        if (!playback.intro()) {
            queue(user, building, true).stream().filter(row -> row.get("notice_id").equals(notice)
                && row.get("version").equals(version) && "normal".equals(row.get("speech_mode")))
                .findFirst().ifPresent(item -> result.put("item", item));
        }        return result;
    }

    @Transactional
    public void complete(long user, String token, String itemId) {
        var identity = tokens.verify(PURPOSE, token);
        if (number(identity, "user") != user) throw new ApiError(403, "此收听进度不属于当前账号");
        repository.lockUser(user);
        if (number(identity, "event") != number(identity, "base")) repository.lockNotice(number(identity, "event"));
        repository.lockNotice(number(identity, "base"));
        var item = verifiedItem(identity);
        if (!item.id().equals(itemId)) throw stale();
        var event = item.event();
        var building = (String) identity.get("building");
        repository.receive(user, event.id(), event.version(), item.state().stamp());
        if ("brief_recall".equals(item.kind())) return;
        var base = repository.current(event.baseId());
        boolean incomplete = Boolean.TRUE.equals(identity.get("partial"));
        repository.start(user, base.id(), base.version(), building, playbackKey(base, building), "");
        if (!incomplete) repository.receive(user, base.id(), base.version(), versionReceipt(base, building).split(":")[2]);
        if (event.correction() || "correction_restored".equals(item.kind())) {
            var covered = baseReceipt(item, building, base, evidence.lifecycleNoticeIds());
            if (!incomplete && covered != null) repository.receive(user, base.id(), base.version(), covered.stamp());
            for (var related : activeRelated(base.id(), building)) {
                var marker = standalone(related, building);
                repository.receive(user, related.id(), related.version(), marker.state().stamp());
            }
        }
        if ("correction_restored".equals(item.kind())) {
            var latest = selection(base, repository.forNotice(base.id()), building, evidence.lifecycleNoticeIds(),
                Instant.now(), 0, Set.of());
            repository.receive(user, latest.event().id(), latest.event().version(), latest.state().stamp());
        }
        if (!incomplete && item.pendingId() > 0 && familyScope(user, identity)) {
            repository.finishPending(user, event.baseId(), item.pendingId());
        }
    }

    private List<Event> activeRelated(long notice, String building) {
        var today = LocalDate.now(zone);
        return repository.forNotice(notice).stream().filter(Event::correction)
            .filter(event -> event.open(today) && ListeningOrder.applies(event.buildings(), building)).toList();
    }

    private static Item standalone(Event event, String building) {
        var stamp = coveredKey(event.id(), event.version(), building).substring(event.key().length() + 1);
        return new Item(event, "correction", 0, 0, new State(stamp, List.of()));
    }
    private static String coveredKey(long id, int version, String building) {
        String key = id + ":" + version;
        return key + ":" + ListeningEvidence.digest("covered|" + building + "|" + key);
    }

    @SuppressWarnings("unchecked")
    private static List<String> restoredFields(Map<String,Object> identity) {
        return (List<String>) identity.getOrDefault("restored", List.of());
    }
    private Item verifiedItem(Map<String,Object> identity) {
        var event = validate(identity);
        var base = repository.current(event.baseId());
        var building = (String) identity.get("building");
        if (!scopedPublication(base.id(), building).equals(identity.get("source"))) throw stale();
        var kind = (String) identity.get("kind");
        if ("brief_recall".equals(kind)) return recallItem(base, building, recallFor(base, building, (String) identity.get("state")));
        if ("correction_restored".equals(kind)) {
            var restored = restoredItem(base, building, number(identity, "family"), evidence.lifecycleNoticeIds(), restoredFields(identity));
            if (!restored.state().stamp().equals(identity.get("state"))) throw stale();
            return restored;
        }
        var current = selection(base, repository.forNotice(base.id()), building, evidence.lifecycleNoticeIds(),
            Instant.now(), number(identity, "family"), Set.of());
        if ("arrangement_resume".equals(kind) && resumable(current)) current = resume(current);
        if (current == null || event.id() != current.event().id() || !current.state().stamp().equals(identity.get("state"))) throw stale();
        return current;
    }

    private ListeningRepository.Recall recallFor(Event base, String building, String stamp) {
        return repository.recalls().stream().filter(row -> row.noticeId() == base.id())
            .filter(row -> recallItem(base, building, row).state().stamp().equals(stamp)).findFirst().orElseThrow(ListeningQueue::stale);
    }
    private State baseReceipt(Item item, String building, Event base, Set<Long> lifecycleNoticeIds) {
        if (!item.event().correction()) return item.state();
        if (building.isEmpty() && base.buildings().size() > 1
            && !item.event().buildings().containsAll(base.buildings())) return null;
        var normal = evidence.state(base, building, lifecycleNoticeIds);

        return normal;
    }

    private String scopedPublication(long baseId, String building) {
        var today = LocalDate.now(zone);
        return ListeningEvidence.digest(repository.forNotice(baseId).stream()
            .filter(event -> event.open(today) && (!event.correction() || ListeningOrder.applies(event.buildings(), building)))
            .map(Event::key).sorted().collect(Collectors.joining("|")));
    }

    private boolean familyScope(long user, Map<String,Object> identity) {
        String building = contacts.building(user);
        return building.isEmpty() || building.equals(identity.get("building"));
    }

    private Event validate(Map<String,Object> identity) {
        Event event;
        try {
            event = repository.current(number(identity, "event"));
        } catch (ApiError unavailable) {
            throw stale();
        }
        if (event.version() != number(identity, "eventVersion") || event.baseId() != number(identity, "base")
            || event.baseVersion() != number(identity, "version") || !event.open(LocalDate.now(zone))) throw stale();
        return event;
    }

    @Transactional
    public Map<String,Object> recommend(long actor, long elder, long notice, String requestId) {
        if (actor == elder || elder < 1 || notice < 1 || requestId == null
            || !requestId.matches("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")) {
            throw new ApiError(400, "请选择已绑定的长辈和有效通知");
        }
        repository.lockUser(Math.min(actor, elder));
        repository.lockUser(Math.max(actor, elder));
        contacts.requireAccess(actor, elder);
        var prior = repository.recommendation(actor, requestId);
        if (prior != null) {
            if (prior.userId() != elder || prior.baseId() != notice) throw new ApiError(409, "推荐编号已用于其他通知");
            return Map.of("recommendation_id", prior.id());
        }
        var event = repository.current(notice);
        if (event.correction()) throw new ApiError(400, "请选择原通知以推荐最新的办理安排");
        if (!event.open(LocalDate.now(zone))) throw new ApiError(409, "该通知的播报已结束");
        String building = contacts.building(elder);
        boolean applies = repository.forNotice(notice).stream().filter(candidate -> candidate.open(LocalDate.now(zone)))
            .anyMatch(candidate -> ListeningOrder.applies(candidate.buildings(), building));
        if (!applies) {
            throw new ApiError(400, "此通知的办理范围不包含该长辈的楼栋");
        }
        return Map.of("recommendation_id", repository.addRecommendation(actor, requestId, elder, notice));
    }

    @Transactional(readOnly = true)
    public Map<String,Object> progress(long actor, long elder, long notice) {
        if (elder < 1 || notice < 1) throw new ApiError(400, "请选择已绑定的长辈和有效通知");
        contacts.requireAccess(actor, elder);
        String building = contacts.building(elder);
        var lifecycleNoticeIds = evidence.lifecycleNoticeIds();
        var receipts = Set.copyOf(repository.receipts(elder));
        var now = Instant.now();
        var today = LocalDate.ofInstant(now, zone);
        var group = repository.forNotice(notice);
        var base = group.stream().filter(event -> !event.correction() && event.open(today)
            && ListeningOrder.applies(event.buildings(), building)).findFirst().orElse(null);
        var latest = base == null ? null : selection(base, group, building, lifecycleNoticeIds, now, 0, Set.of());
        if (base != null) {
            var restored = restoredFields(base, building, receipts);
            if (!restored.isEmpty()) {
                var reminder = restoredItem(base, building, 0, lifecycleNoticeIds, restored);
                if (!receipts.contains(reminder.receipt())) latest = reminder;
            }
        }
        boolean pending = latest != null && repository.pending(elder).stream().anyMatch(item -> item.baseId() == notice);
        boolean heard = latest != null && receipts.contains(latest.receipt()) && (!resumable(latest)
            || !partial(base, building, Set.copyOf(repository.starts(elder)), receipts));
        var result = new LinkedHashMap<String,Object>();
        result.put("status", latest == null ? "unavailable" : pending ? "pending" : heard ? "heard" : "unheard");
        result.put("heard", heard);
        result.put("pending", pending);
        result.put("version", latest == null ? null : latest.event().baseVersion());
        return result;
    }

    @Transactional(readOnly = true)
    public Map<String,Object> period(long notice) {
        var event = repository.current(notice);
        var today = LocalDate.now(zone);
        var registration = event.policy().registrationUntil();
        if (registration == null && event.correction()) {
            registration = repository.current(event.baseId()).policy().registrationUntil();
        }
        var period = new LinkedHashMap<String,Object>();
        period.put("ended", !event.open(today));
        period.put("expires_on", event.expiry());
        period.put("date", today);
        period.put("registration_until", registration);
        return period;
    }

    @Transactional(readOnly = true)
    public Map<String,Object> policy(long notice) {
        return policy(repository.current(notice));
    }

    @Transactional
    public Map<String,Object> save(long notice, int version, ListeningOrder.Policy policy, long staff) {
        repository.lockNotice(notice);
        var event = repository.current(notice);
        if (event.version() != version) throw stale();
        repository.savePolicy(notice, version, policy.priority(), policy.senior(),
            iso(policy.registrationUntil()), iso(policy.expiresOn()), staff);
        return policy(repository.current(notice));
    }

    private static Map<String,Object> policy(Event event) {
        var policy = event.policy();
        var view = new LinkedHashMap<String,Object>();
        view.put("version", event.version());
        view.put("priority", policy.priority());
        view.put("senior", policy.senior());
        view.put("registration_until", policy.registrationUntil());
        view.put("expires_on", policy.expiresOn());
        return view;
    }

    private static String iso(LocalDate value) { return value == null ? null : value.toString(); }
    private static long number(Map<String,Object> row, String key) { return ((Number) row.get(key)).longValue(); }
    private static ApiError stale() { return new ApiError(409, "通知安排已更新，请刷新收听队列"); }
}















