package cn.raglex.community.listening;

import cn.raglex.community.shared.ApiError;
import cn.raglex.community.shared.Limits;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import static cn.raglex.community.listening.ListeningOrder.date;

@RestController
@RequestMapping("/api")
class ListeningController {
    private final ListeningQueue queue;
    private final Limits limits;

    ListeningController(ListeningQueue queue, Limits limits) {
        this.queue = queue;
        this.limits = limits;
    }

    record GuestQueue(String building, List<String> receipts, List<String> started, boolean replayFull) {}
    record BriefStart(long notice_id, String building, String speech_token) {}
    record Selection(String token, boolean allow_current_brief) {}
    record Completion(String token, String item_id) {}
    record Recommendation(long elder_id, long notice_id, String request_id) {}
    record Policy(int version, boolean priority, boolean senior, String registration_until, String expires_on) {}

    @GetMapping("/listening/queue")
    ResponseEntity<Map<String,Object>> guest(@RequestParam(defaultValue = "") String building,
                                             HttpServletRequest request) {
        limits.check("guest-listening", request.getRemoteAddr(), 120);
        return response(queue.queue(null, building, true));
    }

    @PostMapping("/listening/queue")
    ResponseEntity<Map<String,Object>> guestQueue(@RequestBody GuestQueue input, HttpServletRequest request) {
        limits.check("guest-listening", request.getRemoteAddr(), 120);
        return response(queue.queue(null, input.building(), false, validKeys(input.receipts()), validKeys(input.started()), input.replayFull()));
    }

    private static Set<String> validKeys(List<String> input) {
        if (input == null) return Set.of();
        if (input.size() > 1000 || input.stream().anyMatch(key -> key == null ||
            !key.matches("[0-9]{1,19}:[0-9]{1,10}:(?:[0-9a-f]{64})?"))) {
            throw new ApiError(400, "收听记录格式无效");
        }
        return Set.copyOf(input);
    }

    @PostMapping("/me/listening/start")
    ResponseEntity<Map<String,Object>> start(@RequestAttribute long userId, @RequestBody Completion input) {
        check(userId);
        queue.start(userId, input.token(), input.item_id());
        return response(Map.of("started", true));
    }

    @PostMapping("/me/listening/brief-start")
    ResponseEntity<Map<String,Object>> residentBriefStart(@RequestAttribute long userId, @RequestBody BriefStart input) {
        check(userId);
        return response(queue.startBrief(userId, input.notice_id(), input.building(), input.speech_token()));
    }

    @PostMapping("/listening/brief-start")
    ResponseEntity<Map<String,Object>> guestBriefStart(@RequestBody BriefStart input, HttpServletRequest request) {
        limits.check("guest-listening-brief-start", request.getRemoteAddr(), 120);
        return response(queue.startBrief(null, input.notice_id(), input.building(), input.speech_token()));
    }
    @GetMapping("/me/listening/queue")
    ResponseEntity<Map<String,Object>> resident(@RequestAttribute long userId,
                                                @RequestParam(defaultValue = "") String building,
                                                @RequestParam(defaultValue = "false") boolean includeCompleted,
                                                @RequestParam(defaultValue = "false") boolean replayFull) {
        check(userId);
        return response(queue.queue(userId, building, includeCompleted, Set.of(), Set.of(), replayFull));
    }

    @PostMapping("/listening/speech")
    ResponseEntity<Map<String,Object>> speech(@RequestBody Selection input, HttpServletRequest request) {
        limits.check("listening-speech", request.getRemoteAddr(), 120);
        return response(queue.correctionSpeech(input.token(), input.allow_current_brief()));
    }

    @PostMapping("/me/listening/complete")
    ResponseEntity<Map<String,Object>> complete(@RequestAttribute long userId, @RequestBody Completion input) {
        check(userId);
        queue.complete(userId, input.token(), input.item_id());
        return response(Map.of("completed", true));
    }

    @GetMapping("/me/listening/progress")
    ResponseEntity<Map<String,Object>> progress(@RequestAttribute long userId, @RequestParam("elder_id") long elder,
                                                 @RequestParam("notice_id") long notice) {
        check(userId);
        return response(queue.progress(userId, elder, notice));
    }

    @PostMapping("/me/listening/recommend")
    ResponseEntity<Map<String,Object>> recommend(@RequestAttribute long userId, @RequestBody Recommendation input) {
        check(userId);
        return response(queue.recommend(userId, input.elder_id(), input.notice_id(), input.request_id()));
    }

    @GetMapping("/notices/{noticeId}/listening-period")
    ResponseEntity<Map<String,Object>> period(@PathVariable long noticeId, HttpServletRequest request) {
        limits.check("listening-period", request.getRemoteAddr(), 120);
        return response(queue.period(noticeId));
    }

    @GetMapping("/staff/notices/{noticeId}/listening")
    ResponseEntity<Map<String,Object>> policy(@PathVariable long noticeId, @RequestAttribute long staffId) {
        check(staffId);
        return response(queue.policy(noticeId));
    }

    @PutMapping("/staff/notices/{noticeId}/listening")
    ResponseEntity<Map<String,Object>> save(@PathVariable long noticeId, @RequestAttribute long staffId,
                                            @RequestBody Policy input) {
        check(staffId);
        return response(queue.save(noticeId, input.version(), new ListeningOrder.Policy(input.priority(), input.senior(),
            date(input.registration_until()), date(input.expires_on())), staffId));
    }

    private void check(long user) {
        limits.check("resident-listening", Long.toString(user), 120);
    }

    private static ResponseEntity<Map<String,Object>> response(Object data) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("success", true, "data", data));
    }
}





