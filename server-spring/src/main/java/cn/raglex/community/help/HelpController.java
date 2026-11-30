package cn.raglex.community.help;

import cn.raglex.community.shared.ApiError;
import cn.raglex.community.shared.Limits;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class HelpController {
    private final ResidentHelp help;
    private final HelpText text;
    private final Limits limits;
    private final NoticeRuleGroups groups;

    HelpController(ResidentHelp help, HelpText text, Limits limits, NoticeRuleGroups groups) {
        this.help = help;
        this.text = text;
        this.limits = limits;
        this.groups = groups;
    }

    @GetMapping("/me/help/options/{notice}")
    ResponseEntity<?> options(@RequestAttribute long userId, @PathVariable long notice) {
        return privateResult(help.options(userId, notice));
    }

    @PostMapping("/me/help/{notice}")
    ResponseEntity<?> submit(@RequestAttribute long userId, @PathVariable long notice,
                             @RequestBody ResidentHelp.Submission form) {
        limits.check("resident_help", Long.toString(userId), 20);
        help.submit(userId, notice, form);
        return privateResult(Map.of("id", form.id()));
    }

    @GetMapping("/me/help")
    ResponseEntity<?> inbox(@RequestAttribute long userId) {
        return privateResult(help.inbox(userId));
    }

    @PostMapping("/me/help/{id}/read")
    ResponseEntity<?> read(@RequestAttribute long userId, @PathVariable String id) {
        help.read(userId, id);
        return privateResult(Map.of());
    }

    @GetMapping("/me/help/unread-staff")
    ResponseEntity<?> unreadStaff(@RequestAttribute long userId) {
        return privateResult(Map.of("count", help.unreadStaff(userId)));
    }

    @PostMapping("/me/help/{id}/heard")
    ResponseEntity<?> heard(@RequestAttribute long userId, @PathVariable String id) {
        help.heard(userId, id);
        return privateResult(Map.of());
    }

    @PostMapping("/staff/help/{id}/verify-registration")
    ResponseEntity<?> verifyRegistration(@RequestAttribute long staffId, @PathVariable String id) {
        return privateResult(help.verifyRegistration(staffId, id));
    }

    record RegistrationReply(@JsonProperty("verification_id") String verificationId) {}

    @PostMapping("/staff/help/{id}/reply-registration")
    ResponseEntity<?> replyRegistration(@RequestAttribute long staffId, @PathVariable String id,
                                       @RequestBody(required = false) RegistrationReply reply) {
        help.replyRegistration(staffId, id, reply == null ? null : reply.verificationId());
        return privateResult(Map.of());
    }

    @GetMapping("/staff/help")
    ResponseEntity<?> staff(@RequestAttribute long staffId) {
        return privateResult(help.staff(staffId));
    }

    record Reply(String body) {}
    record GroupRequest(List<String> ids, String question) {}

    @GetMapping("/staff/help/groups")
    ResponseEntity<?> groups(@RequestAttribute long staffId) {
        return privateResult(groups.list(staffId));
    }

    @PostMapping("/staff/help/groups")
    ResponseEntity<?> createGroup(@RequestAttribute long staffId, @RequestBody GroupRequest form) {
        return privateResult(groups.create(staffId, form.ids(), form.question()));
    }

    @PostMapping("/staff/help/groups/{id}/reply")
    ResponseEntity<?> replyGroup(@RequestAttribute long staffId, @PathVariable String id, @RequestBody Reply form) {
        return privateResult(groups.reply(staffId, id, form.body()));
    }

    @PostMapping("/staff/help/groups/{id}/clarification")
    ResponseEntity<?> startClarification(@RequestAttribute long staffId, @PathVariable String id) {
        return privateResult(groups.clarification(staffId, id));
    }

    @PostMapping("/staff/help/{id}/{action:claim|reply|contact|complete}")
    ResponseEntity<?> action(@RequestAttribute long staffId, @PathVariable String id, @PathVariable String action,
                             @RequestBody(required = false) Reply reply) {
        switch (action) {
            case "claim" -> help.claim(staffId, id);
            case "reply" -> help.reply(staffId, id, reply == null ? null : reply.body());
            case "contact" -> help.contact(staffId, id);
            case "complete" -> help.complete(staffId, id);
            default -> throw new ApiError(404, "操作不存在");
        }
        return privateResult(Map.of());
    }

    @GetMapping("/staff/help/templates")
    ResponseEntity<?> templates(@RequestAttribute long staffId) {
        return privateResult(text.templates(staffId));
    }

    @PostMapping("/staff/help/templates")
    ResponseEntity<?> saveTemplate(@RequestAttribute long staffId, @RequestBody Reply form) {
        text.saveTemplate(staffId, form.body());
        return privateResult(text.templates(staffId));
    }

    @DeleteMapping("/staff/help/templates/{id}")
    ResponseEntity<?> deleteTemplate(@RequestAttribute long staffId, @PathVariable String id) {
        text.deleteTemplate(staffId, id);
        return privateResult(text.templates(staffId));
    }

    @GetMapping("/notices/{notice}/help-faq")
    Map<String, Object> faq(@PathVariable long notice) {
        return success(text.faq(notice));
    }

    record Publication(long version, String signature, String question, String answer) {}

    @PostMapping("/staff/help/faq/{notice}")
    ResponseEntity<?> publish(@RequestAttribute long staffId, @PathVariable long notice, @RequestBody Publication form) {
        text.publish(staffId, notice, form.version(), form.signature(), form.question(), form.answer());
        return privateResult(text.faq(notice));
    }

    @DeleteMapping("/staff/help/faq/{notice}/{id}")
    ResponseEntity<?> withdraw(@PathVariable long notice, @PathVariable String id) {
        text.withdraw(notice, id);
        return privateResult(text.faq(notice));
    }

    private static Map<String, Object> success(Object data) { return Map.of("success", true, "data", data); }

    private static ResponseEntity<?> privateResult(Object data) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(success(data));
    }
}

