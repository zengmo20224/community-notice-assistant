package cn.raglex.community.auth;

import cn.raglex.community.shared.ApiError;
import cn.raglex.community.shared.Limits;
import cn.raglex.community.shared.Tokens;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Base64;
import java.security.NoSuchAlgorithmException;
import java.util.Map;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import org.bouncycastle.crypto.generators.SCrypt;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@RestController
@RequestMapping("/api/auth")
public class StaffAuth {
    private static final HexFormat HEX = HexFormat.of();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] SALT_ALPHABET = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789".toCharArray();
    private final Accounts accounts;
    private final Tokens tokens;
    private final Limits limits;

    public StaffAuth(Accounts accounts, Tokens tokens, Limits limits) {
        this.accounts = accounts;
        this.tokens = tokens;
        this.limits = limits;
    }

    @PostMapping("/login")
    public Map<String, Object> login(@RequestBody Map<String, Object> form, HttpServletRequest request) {
        limits.check("login", request.getRemoteAddr(), 12);
        String username = Accounts.text(form, "username", "账号", 120);
        if (username.isEmpty()) throw new ApiError(400, "请填写账号");
        String password = Accounts.password(form.get("password"), false);
        var user = accounts.find(username);
        if (user == null || !Boolean.TRUE.equals(user.isActive) || !matches(password, user.passwordHash)) {
            throw new ApiError(401, "账号或密码错误");
        }
        return issue(user);
    }

    public Map<String, Object> loginResident(long userId) {
        Account user = accounts.active(userId);
        if (!"user".equals(user.role)) throw new ApiError(403, "需要启用的居民账号");
        return issue(user);
    }

    private Map<String, Object> issue(Account user) {
        var payload = Map.<String, Object>of("sub", user.id.toString(), "session", session(user));
        return success(Map.of("user", Accounts.profile(user),
            "access_token", tokens.sign("staff-access", payload, Duration.ofHours(8)),
            "refresh_token", tokens.sign("staff-refresh", payload, Duration.ofDays(1))));
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> register(@RequestBody Map<String, Object> form, HttpServletRequest request) {
        limits.check("register", request.getRemoteAddr(), 6);
        return success(accounts.register(form));
    }

    @GetMapping("/profile")
    public Map<String, Object> profile(HttpServletRequest request) {
        return success(Accounts.profile(authenticated(request)));
    }

    private Account authenticated(HttpServletRequest request) {
        String auth = request.getHeader("Authorization");
        if (auth == null || !auth.startsWith("Bearer ") || auth.length() > 4096) {
            throw new ApiError(401, "缺少访问令牌，请登录");
        }
        long id;
        Map<String, Object> payload;
        try {
            payload = tokens.verify("staff-access", auth.substring(7));
            id = Long.parseLong(payload.get("sub").toString());
        } catch (RuntimeException invalid) {
            throw new ApiError(401, "登录已失效，请重新登录");
        }
        Account user = accounts.active(id);
        if (!session(user).equals(payload.get("session"))) throw new ApiError(401, "登录已失效，请重新登录");
        return user;
    }

    private static String session(Account user) {
        String material = user.passwordHash + "|" + user.updatedAt;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(material.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    public long requireAdmin(HttpServletRequest request) {
        var user = authenticated(request);
        if (!"admin".equals(user.role)) throw new ApiError(403, "需要管理员权限");
        return user.id;
    }

    long requireUser(HttpServletRequest request) {
        return authenticated(request).id;
    }

    static Map<String, Object> success(Object payload) {
        return Map.of("success", true, "data", payload);
    }


    public static String createPasswordHash(String password) {
        StringBuilder salt = new StringBuilder(16);
        for (int i = 0; i < 16; i++) salt.append(SALT_ALPHABET[RANDOM.nextInt(SALT_ALPHABET.length)]);
        String method = "scrypt:32768:8:1";
        return method + "$" + salt + "$" + HEX.formatHex(derive(method, salt.toString(), password, 64));
    }

    static boolean matches(String password, String stored) {
        if (stored == null) return false;
        try {
            String[] parts = stored.split("\\$", -1);
            if (parts.length != 3 || parts[1].length() > 128 || parts[2].length() > 128) return false;
            byte[] expected = HEX.parseHex(parts[2]);
            return expected.length >= 20 && MessageDigest.isEqual(expected, derive(parts[0], parts[1], password, expected.length));
        } catch (IllegalArgumentException failure) {
            return false;
        }
    }

    private static byte[] derive(String method, String salt, String password, int length) {
        String[] parts = method.split(":");
        byte[] saltBytes = salt.getBytes(StandardCharsets.UTF_8);
        if (parts.length == 4 && parts[0].equals("scrypt")) {
            int n = Integer.parseInt(parts[1]), r = Integer.parseInt(parts[2]), p = Integer.parseInt(parts[3]);
            if (n > 32768 || r > 8 || p > 4 || n < 2 || r < 1 || p < 1) throw new IllegalArgumentException("scrypt parameters");
            return SCrypt.generate(password.getBytes(StandardCharsets.UTF_8), saltBytes, n, r, p, length);
        }
        if (parts.length == 3 && parts[0].equals("pbkdf2")) {
            int iterations = Integer.parseInt(parts[2]);
            if (iterations <= 0 || iterations > 2_000_000) throw new IllegalArgumentException("pbkdf2 iterations");
            String algorithm = switch (parts[1]) {
                case "sha256" -> "PBKDF2WithHmacSHA256";
                case "sha1" -> "PBKDF2WithHmacSHA1";
                case "sha512" -> "PBKDF2WithHmacSHA512";
                default -> throw new IllegalArgumentException("pbkdf2 digest");
            };
            PBEKeySpec key = new PBEKeySpec(password.toCharArray(), saltBytes, iterations, length * 8);
            try {
                return SecretKeyFactory.getInstance(algorithm).generateSecret(key).getEncoded();
            } catch (java.security.GeneralSecurityException error) {
                throw new IllegalArgumentException("pbkdf2 parameters", error);
            } finally {
                key.clearPassword();
            }
        }
        throw new IllegalArgumentException("Unknown password hash");
    }
}

@Configuration
class StaffWebConfiguration implements WebMvcConfigurer {
    private final StaffAuth auth;

    StaffWebConfiguration(StaffAuth auth) {
        this.auth = auth;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(guard(request -> {
            long id = auth.requireAdmin(request);
            request.setAttribute("staffId", id);
            request.setAttribute("userId", id);
        })).addPathPatterns("/api/staff/**");

        registry.addInterceptor(guard(request -> request.setAttribute("userId", auth.requireUser(request))))
            .addPathPatterns("/api/account/**", "/api/me/**", "/api/notices/*/clarification-requests");

        registry.addInterceptor(guard(request -> {
            if (request.getHeader("Authorization") == null) return;
            try {
                request.setAttribute("userId", auth.requireUser(request));
            } catch (ApiError invalid) {
                // Public questions also support anonymous residents.
            }
        })).addPathPatterns("/api/notices/*/questions", "/api/community-questions");
    }

    private static HandlerInterceptor guard(java.util.function.Consumer<HttpServletRequest> authenticate) {
        return new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                if (!"OPTIONS".equals(request.getMethod())) authenticate.accept(request);
                return true;
            }
        };
    }
}
