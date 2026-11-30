package cn.raglex.community.auth;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import cn.iocoder.yudao.framework.common.pojo.PageResult;

import cn.raglex.community.shared.ApiError;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

@Service
class Accounts {
    private final AccountMapper users;

    Accounts(AccountMapper users) {
        this.users = users;
    }

    Account find(String username) {
        return users.selectList(new QueryWrapper<Account>()
            .eq("username", username).or().eq("email", username).orderByAsc("id").last("limit 1"))
            .stream().findFirst().orElse(null);
    }

    Account active(long id) {
        Account user = users.selectById(id);
        if (user == null || !Boolean.TRUE.equals(user.isActive)) throw new ApiError(401, "用户不存在或已停用");
        return user;
    }

    static Map<String, Object> profile(Account user) {
        var profile = new LinkedHashMap<String, Object>();
        profile.put("id", user.id);
        profile.put("username", user.username);
        profile.put("email", user.email);
        profile.put("full_name", user.realName);
        profile.put("role", user.role);
        profile.put("is_active", user.isActive);
        return profile;
    }

    Map<String, Object> register(Map<String, Object> form) {
        if (form.containsKey("role") || form.containsKey("is_active")) throw new ApiError(400, "请选择居民注册");
        String username = text(form, "username", "账号", 80);
        String email = text(form, "email", "邮箱", 120).toLowerCase(Locale.ROOT);
        String name = text(form, "full_name", "姓名", 100);
        String password = password(form.get("password"), true);
        if (!username.matches("[\\p{L}\\p{N}_.-]{3,80}")) {
            throw new ApiError(400, "账号须使用 3～80 个文字、数字、下划线、点号或连字符");
        }
        if (!email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")) throw new ApiError(400, "请填写有效邮箱");
        if (find(username) != null || find(email) != null) throw duplicate();
        var user = new Account();
        user.username = username;
        user.email = email;
        user.realName = name.isEmpty() ? null : name;
        user.passwordHash = StaffAuth.createPasswordHash(password);
        user.role = "user";
        user.isActive = true;
        user.createdAt = Instant.now().toString();
        try {
            users.insert(user);
        } catch (DataIntegrityViolationException error) {
            throw duplicate();
        }
        return profile(user);
    }

    void changePassword(Account user, Map<String, Object> form) {
        String previous = password(form.get("current_password"), false);
        String next = password(form.get("new_password"), true);
        if (!StaffAuth.matches(previous, user.passwordHash)) throw new ApiError(400, "当前密码不正确");
        if (previous.equals(next)) throw new ApiError(400, "新密码须与当前密码不同");
        String hash = StaffAuth.createPasswordHash(next);
        if (users.update(new UpdateWrapper<Account>().eq("id", user.id).eq("password_hash", user.passwordHash)
                .eq("is_active", true).set("password_hash", hash).set("updated_at", Instant.now().toString())) != 1) {
            throw new ApiError(409, "账号状态已变化，请重新登录");
        }
    }

    List<Map<String, Object>> list(long before, int size) {
        if (size < 1 || size > 100 || before < 0) throw new ApiError(400, "请选择有效的分页参数");
        var selection = new QueryWrapper<Account>().select("id", "username", "email", "real_name", "role", "is_active")
            .orderByDesc("id").last("limit " + size);
        if (before > 0) selection.lt("id", before);
        return users.selectList(selection).stream().map(Accounts::profile).toList();
    }

    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public PageResult<Map<String,Object>> page(PageParam request) {
        Integer number=request.getPageNo();
        Integer size=request.getPageSize();
        if (number==null || number<1 || size==null || size<1 || size>200)
            throw new ApiError(400,"请选择有效的分页参数");
        long total=users.selectCount(new QueryWrapper<Account>());
        long offset=(number-1L)*size;
        if (offset>=total) return PageResult.empty(total);
        var selection=new QueryWrapper<Account>().select("id","username","email","real_name","role","is_active")
            .orderByDesc("id").last("limit " + size + " offset " + offset);
        return new PageResult<>(users.selectList(selection).stream().map(Accounts::profile).toList(),total);
    }

    Map<String, Object> status(long id, Map<String, Object> form) {
        if (!(form.get("is_active") instanceof Boolean active)) throw new ApiError(400, "请选择有效的账号状态");
        Account user = users.selectById(id);
        if (user == null) throw new ApiError(404, "账号不存在");
        if ("admin".equals(user.role)) throw new ApiError(403, "工作人员账号须通过本机账号设置维护");
        if (!active.equals(user.isActive)) {
            var change = new UpdateWrapper<Account>().eq("id", id).ne("role", "admin")
                .set("is_active", active).set("updated_at", Instant.now().toString());
            if (user.isActive == null) change.isNull("is_active");
            else change.eq("is_active", user.isActive);
            if (users.update(change) != 1) throw new ApiError(409, "账号状态已变化");
            user = users.selectById(id);
        }
        return profile(user);
    }

    static String text(Map<String, Object> data, String key, String label, int limit) {
        Object raw = data.getOrDefault(key, "");
        if (!(raw instanceof String value) || value.length() > limit || value.indexOf('\0') >= 0) {
            throw new ApiError(400, "请检查" + label + "，长度上限为 " + limit + " 字");
        }
        return value.strip();
    }

    static String password(Object raw, boolean newPassword) {
        int minimum = newPassword ? 12 : 1;
        if (!(raw instanceof String value) || value.length() < minimum || value.length() > 128 || value.indexOf('\0') >= 0) {
            throw new ApiError(400, newPassword ? "密码长度须为 12～128 字" : "请填写有效密码");
        }
        return value;
    }

    private static ApiError duplicate() {
        return new ApiError(409, "账号或邮箱已注册");
    }
}

