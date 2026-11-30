package cn.raglex.community.auth;

import cn.raglex.community.shared.Limits;
import cn.iocoder.yudao.framework.common.pojo.PageParam;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class AccountController {
    private final Accounts accounts;
    private final Limits limits;

    AccountController(Accounts accounts, Limits limits) {
        this.accounts = accounts;
        this.limits = limits;
    }

    @GetMapping("/account/profile")
    Map<String, Object> profile(@RequestAttribute long userId) {
        return StaffAuth.success(Accounts.profile(accounts.active(userId)));
    }

    @PostMapping("/account/password")
    Map<String, Object> changePassword(@RequestAttribute long userId, @RequestBody Map<String, Object> form) {
        limits.check("account-password", Long.toString(userId), 6);
        accounts.changePassword(accounts.active(userId), form);
        return StaffAuth.success(Map.of("changed", true));
    }

    @GetMapping("/staff/users")
    Map<String, Object> list(@RequestParam(defaultValue = "0") long before,
                             @RequestParam(defaultValue = "30") int size) {
        return StaffAuth.success(accounts.list(before, size));
    }

    @GetMapping("/staff/users/page")
    Map<String,Object> page(@ModelAttribute PageParam request) {
        return StaffAuth.success(accounts.page(request));
    }

    @PatchMapping("/staff/users/{id}/status")
    Map<String, Object> status(@PathVariable long id, @RequestBody Map<String, Object> form, @RequestAttribute long staffId) {
        limits.check("account-status", Long.toString(staffId), 40);
        return StaffAuth.success(accounts.status(id, form));
    }
}

