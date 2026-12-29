package ai.resolve;

import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import redis.clients.jedis.RedisClient;

@Component
class RateLimit implements WebMvcConfigurer, HandlerInterceptor {
    private final RedisClient redis;
    private final int limit;
    private final Map<String,Integer> local = new HashMap<>();
    private long minute;
    private volatile long retry;

    RateLimit(@Value("${resolve.redis:}") String uri, @Value("${resolve.rate:60}") int limit) {
        redis = uri.isBlank() ? null : RedisClient.create(uri);
        this.limit = limit;
    }

    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/v1/**");
    }

    public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) throws Exception {
        if (Set.of("GET","HEAD","OPTIONS").contains(req.getMethod())) return true;
        String user = req.getUserPrincipal() == null ? req.getRemoteAddr() : req.getUserPrincipal().getName();
        var digest = MessageDigest.getInstance("SHA-256").digest(user.getBytes(StandardCharsets.UTF_8));
        long now = System.currentTimeMillis();
        if (allow(HexFormat.of().formatHex(digest), now)) return true;
        res.setHeader("Retry-After", String.valueOf(60 - now / 1000 % 60));
        res.setStatus(429);
        return false;
    }

    boolean allow(String key, long now) {
        long window = now / 60000;
        if (redis != null && now >= retry) {
            try {
                String script = "local n=redis.call('incr',KEYS[1]); if n==1 then redis.call('expire',KEYS[1],120) end; return n";
                return ((Number) redis.eval(script, List.of("resolve:" + window + ":" + key), List.of())).longValue() <= limit;
            } catch (redis.clients.jedis.exceptions.JedisException unavailable) {
                retry = now + 30000;
            }
        }
        synchronized (local) {
            if (window > minute) { local.clear(); minute = window; }
            return local.merge(key, 1, Integer::sum) <= limit;
        }
    }

    @PreDestroy
    void close() { if (redis != null) redis.close(); }
}
