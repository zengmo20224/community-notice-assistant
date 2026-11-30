package cn.raglex.community.clarify;

import cn.raglex.community.shared.Limits;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class ClarificationController {
    private final Clarifications service;
    private final Limits limits;

    public ClarificationController(Clarifications service, Limits limits) {
        this.service = service;
        this.limits = limits;
    }

    @PostMapping("/notices/{noticeId}/clarification-requests")
    public ResponseEntity<Map<String, Object>> submit(@PathVariable long noticeId, @RequestBody Map<String, Object> data,
                                                      HttpServletRequest request) {
        limits.check("clarification_requests", request.getRemoteAddr(), 15);
        return ResponseEntity.status(201).body(success(service.submit(noticeId, data)));
    }

    @GetMapping("/notices/{noticeId}/clarifications")
    public Map<String, Object> published(@PathVariable long noticeId) {
        return success(service.published(noticeId));
    }

    @GetMapping("/notices/{noticeId}/clarifications/{id}")
    public Map<String, Object> publishedDetail(@PathVariable long noticeId, @PathVariable long id) {
        return success(service.published(noticeId, id));
    }

    @GetMapping("/staff/clarification-requests")
    public Map<String, Object> inbox() {
        return success(service.inbox());
    }

    @PutMapping("/staff/clarification-requests/{id}/draft")
    public Map<String, Object> draft(@PathVariable long id, @RequestBody Map<String, Object> data) {
        return success(service.draft(id, data));
    }

    @PostMapping("/staff/clarification-requests/{id}/merge")
    public Map<String, Object> merge(@PathVariable long id, @RequestBody Map<String, Object> data) {
        return success(service.merge(id, data));
    }

    @PostMapping("/staff/clarification-requests/{id}/publish")
    public Map<String, Object> publish(@PathVariable long id, @RequestAttribute long staffId,
                                       @RequestBody Map<String, Object> data) {
        return success(service.publish(id, staffId, data));
    }

    @PostMapping("/staff/clarification-requests/{id}/withdraw")
    public Map<String, Object> withdraw(@PathVariable long id, @RequestBody Map<String, Object> data) {
        return success(service.withdraw(id, data));
    }

    @PostMapping("/staff/clarification-requests/{id}/reissue")
    public Map<String, Object> reissue(@PathVariable long id, @RequestBody Map<String, Object> data) {
        return success(service.reissue(id, data));
    }

    @PutMapping("/staff/clarification-requests/{id}/disposition")
    public Map<String, Object> disposition(@PathVariable long id, @RequestAttribute long staffId,
                                           @RequestBody Map<String, Object> data) {
        return success(service.saveDisposition(id, staffId, data));
    }

    private Map<String, Object> success(Object value) {
        return Map.of("success", true, "data", value);
    }
}
