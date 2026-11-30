package cn.raglex.community.family;

import cn.raglex.community.shared.ApiError;
import cn.raglex.community.shared.Limits;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/me/family-follows")
class FamilyController {
    private final FamilyFollows follows;
    private final Limits limits;

    FamilyController(FamilyFollows follows, Limits limits) {
        this.follows = follows;
        this.limits = limits;
    }

    record FollowInput(long noticeId, String building) {}
    record RelayInput(long noticeId, String building, String revision) {}

    @GetMapping
    ResponseEntity<Map<String,Object>> list(@RequestAttribute long userId) {
        checkLimit(userId);
        return response(follows.list(userId));
    }

    @PostMapping
    ResponseEntity<Map<String,Object>> follow(@RequestAttribute long userId, @RequestBody FollowInput input) {
        checkLimit(userId);
        validate(input.noticeId, input.building);
        return response(follows.follow(userId, input.noticeId, input.building));
    }

    @PostMapping("/relay")
    ResponseEntity<Map<String,Object>> acknowledge(@RequestAttribute long userId, @RequestBody RelayInput input) {
        checkLimit(userId);
        validate(input.noticeId, input.building);
        if (input.revision == null || !input.revision.matches("[0-9a-f-]{36}")) throw new ApiError(400, "缺少当前安排标识");
        return response(follows.acknowledge(userId, input.noticeId, input.building, input.revision));
    }

    @DeleteMapping
    ResponseEntity<Map<String,Object>> remove(@RequestAttribute long userId, @RequestParam long noticeId, @RequestParam String building) {
        checkLimit(userId);
        validate(noticeId, building);
        follows.remove(userId, noticeId, building);
        return response(Map.of("removed", true));
    }

    private void checkLimit(long userId) {
        limits.check("family-follows", Long.toString(userId), 60);
    }

    private static void validate(long noticeId, String building) {
        if (noticeId < 1 || building == null || !building.matches("[0-9]{1,4}号楼")) {
            throw new ApiError(400, "请选择有效的事项和楼栋");
        }
    }

    private static ResponseEntity<Map<String,Object>> response(Object data) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("success", true, "data", data));
    }
}

