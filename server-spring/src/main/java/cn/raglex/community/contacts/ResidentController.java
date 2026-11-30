package cn.raglex.community.contacts;

import cn.raglex.community.shared.ApiError;
import cn.raglex.community.shared.Limits;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/me/resident")
class ResidentController {
    private final ResidentContacts contacts;
    private final Limits limits;

    ResidentController(ResidentContacts contacts, Limits limits) {
        this.contacts = contacts;
        this.limits = limits;
    }

    record Settings(String name, Boolean senior, String building, String phone) {}
    record Invitation(String account) {}
    record Consent(Boolean confirmed) {}
    record Primary(Long userId) {}

    @GetMapping
    Map<String,Object> view(@RequestAttribute long userId) {
        return success(contacts.view(userId));
    }

    @PutMapping
    Map<String,Object> save(@RequestAttribute long userId, @RequestBody Settings form) {
        check(userId);
        if (form.senior() == null) throw new ApiError(400, "请选择长辈模式");
        contacts.save(userId, value(form.name(), 100), form.senior(), value(form.building(), 24), value(form.phone(), 20));
        return view(userId);
    }

    @PostMapping("/invite")
    Map<String,Object> invite(@RequestAttribute long userId, @RequestBody Invitation form) {
        limits.check("resident-invite", Long.toString(userId), 8);
        String account = value(form.account(), 80);
        if (account.isEmpty()) throw new ApiError(400, "请填写长辈的居民账号");
        contacts.invite(userId, account);
        return view(userId);
    }

    @PutMapping("/family/{familyId}")
    Map<String,Object> respond(@RequestAttribute long userId, @PathVariable long familyId, @RequestBody Consent form) {
        check(userId);
        if (form.confirmed() == null) throw new ApiError(400, "请选择是否同意家属关联");
        contacts.respond(userId, familyId, form.confirmed());
        return view(userId);
    }

    @DeleteMapping("/elders/{seniorId}")
    Map<String,Object> leave(@RequestAttribute long userId, @PathVariable long seniorId) {
        check(userId);
        contacts.leave(userId, seniorId);
        return view(userId);
    }

    @PutMapping("/primary")
    Map<String,Object> primary(@RequestAttribute long userId, @RequestBody Primary form) {
        check(userId);
        contacts.setPrimary(userId, form.userId());
        return view(userId);
    }

    private void check(long userId) { limits.check("resident-update", Long.toString(userId), 50); }

    static String value(String raw, int limit) {
        if (raw == null) return "";
        if (raw.length() > limit || raw.chars().anyMatch(Character::isISOControl)) throw new ApiError(400, "请检查填写内容");
        return raw.strip();
    }

    static Map<String,Object> success(Object data) { return Map.of("success", true, "data", data); }
}
