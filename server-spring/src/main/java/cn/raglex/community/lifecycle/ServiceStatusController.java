package cn.raglex.community.lifecycle;

import cn.raglex.community.shared.Limits;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import static cn.raglex.community.lifecycle.ServiceChange.field;

@RestController
@RequestMapping("/api")
public class ServiceStatusController {
    private final ServiceLifecycle lifecycle;
    private final Limits limits;

    public ServiceStatusController(ServiceLifecycle lifecycle, Limits limits) {
        this.lifecycle = lifecycle;
        this.limits = limits;
    }

    @GetMapping("/notices/{id}/service-status")
    public Map<String, Object> status(@PathVariable long id, @RequestParam Map<String, String> query) {
        return success(lifecycle.resolve(id, field(query, "building", 40, false), field(query, "item", 100, false),
            field(query, "date", 10, false)));
    }

    @GetMapping("/staff/notices/{id}/service-status")
    public Map<String, Object> staffView(@PathVariable long id) {
        return success(lifecycle.staffView(id));
    }

    @PostMapping("/staff/notices/{id}/service-status/preview")
    public Map<String, Object> preview(@PathVariable long id, @RequestBody Map<String, Object> body,
                                       @RequestAttribute long staffId) {
        limits.check("service-preview", Long.toString(staffId), 30);
        return success(lifecycle.preview(id, body, staffId));
    }

    @PostMapping("/staff/notices/{id}/service-status/publish")
    public Map<String, Object> publish(@PathVariable long id, @RequestBody Map<String, Object> body,
                                       @RequestAttribute long staffId) {
        limits.check("service-publish", Long.toString(staffId), 30);
        return success(lifecycle.publish(id, body, field(body, "preview_token", 8000, true), staffId));
    }

    @PostMapping("/staff/notices/{id}/service-status/{eventId}/withdraw")
    public Map<String, Object> withdraw(@PathVariable long id, @PathVariable long eventId, @RequestAttribute long staffId) {
        limits.check("service-withdraw", Long.toString(staffId), 30);
        return success(lifecycle.withdraw(id, eventId, staffId));
    }

    private static Map<String, Object> success(Object value) {
        return Map.of("success", true, "data", value);
    }
}
