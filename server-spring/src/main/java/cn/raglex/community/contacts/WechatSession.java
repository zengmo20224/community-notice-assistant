package cn.raglex.community.contacts;

import cn.raglex.community.auth.StaffAuth;
import cn.raglex.community.shared.ApiError;
import cn.raglex.community.shared.Limits;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

@Component
class WechatSession {
    private final String appId;
    private final String secret;
    private final ObjectMapper json;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    WechatSession(@Value("${COMMUNITY_WECHAT_APP_ID:}") String appId,
                  @Value("${COMMUNITY_WECHAT_APP_SECRET:}") String secret, ObjectMapper json) {
        this.appId = appId.strip();
        this.secret = secret.strip();
        this.json = json;
    }

    record Identity(String appId, String openId) {}

    Identity exchange(String code) {
        if (appId.isEmpty() || secret.isEmpty()) {
            throw new ApiError(503, "暂未启用微信登录，可以使用居民账号登录");
        }
        if (code == null || !code.matches("[A-Za-z0-9_-]{1,128}")) throw new ApiError(400, "微信登录凭证无效");
        String url = "https://api.weixin.qq.com/sns/jscode2session?appid=" + encode(appId)
            + "&secret=" + encode(secret) + "&js_code=" + encode(code) + "&grant_type=authorization_code";
        try {
            var request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(8)).GET().build();
            var result = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (result.statusCode() != 200) throw new ApiError(502, "微信服务暂不可用");
            var data = json.readTree(result.body());
            String openId = data.path("openid").asText("");
            if (data.path("errcode").asInt() != 0 || !openId.matches("[A-Za-z0-9_-]{1,128}")) {
                throw new ApiError(401, "微信登录未完成，请重新获取微信凭证");
            }
            return new Identity(appId, openId);
        } catch (java.io.IOException failure) {
            throw new ApiError(502, "无法连接微信登录服务");
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new ApiError(503, "微信登录服务暂不可用");
        }
    }

    private static String encode(String text) { return URLEncoder.encode(text, StandardCharsets.UTF_8); }
}

@RestController
class WechatSignIn {
    private final StaffAuth auth;
    private final WechatSession wechat;
    private final ResidentContacts contacts;
    private final Limits limits;
    private final JdbcTemplate db;
    private final TransactionTemplate transactions;

    WechatSignIn(StaffAuth auth, WechatSession wechat, ResidentContacts contacts, Limits limits,
                 JdbcTemplate db, TransactionTemplate transactions) {
        this.auth = auth;
        this.wechat = wechat;
        this.contacts = contacts;
        this.limits = limits;
        this.db = db;
        this.transactions = transactions;
    }

    record Login(String code, Boolean create) {}

    @PostMapping("/api/auth/wechat-login")
    Map<String,Object> login(@RequestBody Login form, HttpServletRequest request) {
        limits.check("wechat-login", request.getRemoteAddr(), 12);
        var identity = wechat.exchange(form.code());
        Long userId = find(identity);
        if (userId == null && !Boolean.TRUE.equals(form.create())) {
            throw new ApiError(404, "微信尚未关联居民账号，可先用已有账号登录并绑定，或创建微信居民账号");
        }
        if (userId == null) {
            try {
                userId = transactions.execute(status -> create(identity));
            } catch (DuplicateKeyException conflict) {
                userId = find(identity);
                if (userId == null) throw new ApiError(409, "账号创建冲突，请重试");
            }
        }
        return auth.loginResident(userId);
    }

    @PostMapping("/api/me/resident/wechat")
    Map<String,Object> bind(@RequestAttribute long userId, @RequestBody Login form) {
        limits.check("wechat-bind", Long.toString(userId), 8);
        contacts.requireAccess(userId, userId);
        var identity = wechat.exchange(form.code());
        Long existing = find(identity);
        if (existing != null) {
            if (existing == userId) return ResidentController.success(Map.of("bound", true));
            throw occupied();
        }
        Integer bound = db.queryForObject("SELECT COUNT(*) FROM community_wechat_identities WHERE app_id=? AND user_id=?",
            Integer.class, identity.appId(), userId);
        if (bound != null && bound > 0) throw occupied();
        try {
            insert(identity, userId);
        } catch (DuplicateKeyException conflict) {
            if (!Long.valueOf(userId).equals(find(identity))) throw occupied();
        }
        return ResidentController.success(Map.of("bound", true));
    }

    private static ApiError occupied() { return new ApiError(409, "此微信或居民账号已有绑定关系"); }

    private Long find(WechatSession.Identity identity) {
        return db.query("SELECT user_id FROM community_wechat_identities WHERE app_id=? AND open_id=?",
            (r,i) -> r.getLong(1), identity.appId(), identity.openId()).stream().findFirst().orElse(null);
    }

    private long create(WechatSession.Identity identity) {
        String username = "wx_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        db.update("""
            INSERT INTO users (username,email,password_hash,is_active,role,created_at) VALUES (?,?,?,true,'user',?)
            """, username, username + "@wechat.invalid", "!wechat-only", Instant.now().toString());
        Long userId = db.queryForObject("SELECT id FROM users WHERE username=?", Long.class, username);
        if (userId == null) throw new IllegalStateException("居民账号创建失败");
        insert(identity, userId);
        return userId;
    }

    private void insert(WechatSession.Identity identity, long userId) {
        db.update("INSERT INTO community_wechat_identities (app_id,open_id,user_id) VALUES (?,?,?)",
            identity.appId(), identity.openId(), userId);
    }
}
