package lan.chaos.customerservice.orchestration;

import lan.chaos.customerservice.common.constant.CacheKeys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.HexFormat;
import java.util.Objects;

/**
 * 多级缓存服务：L1 Caffeine（本地）→ L2 Redis（分布式）→ L3 LLM。
 *
 * <p>WHY：AI 场景下"重复问相同问题"和"相似问题"都很常见，
 * 缓存能大幅减少 Token 消耗和模型调用延迟。
 * 但不能只靠 Caffeine——多副本部署时各实例缓存不共享，Redis 作为 L2 兜底。
 * Redis 不可用时自动降级为只用 Caffeine，不阻塞主流程。</p>
 *
 * <p>缓存策略：
 * <ul>
 *   <li>Key = question 的 MD5（截断长问题，避免 Redis key 过长）</li>
 *   <li>命中 L1 直接返回，miss 查 L2，L2 命中回填 L1</li>
 *   <li>L1 TTL 5min，L2 TTL 1h（L2 更长但需网络访问）</li>
 * </ul></p>
 */
@Service
public class CacheService {

    private static final Logger log = LoggerFactory.getLogger(CacheService.class);

    /** Caffeine 本地缓存：通过 Cacheable 注解声明式访问 */
    private final CacheManager cacheManager;
    /** 响应式 Redis：开发环境可能不可用，所有调用都降级处理 */
    private final ReactiveStringRedisTemplate redisTemplate;

    @Value("${ai.cache.redis-ttl-seconds:3600}")
    private long redisTtlSeconds;

    public CacheService(
            @Qualifier("caffeineCacheManager") CacheManager cacheManager,
            @org.springframework.beans.factory.annotation.Autowired(required = false) ReactiveStringRedisTemplate redisTemplate) {
        this.cacheManager = cacheManager;
        this.redisTemplate = redisTemplate;
    }

    /**
     * 计算问题签名：作为 Redis key。
     * 用 MD5 是因为只是做 key 哈希，不需要加密强度。
     * NoSuchAlgorithmException 在 JDK 里 MD5 永远存在，catch 只是消去编译警告。
     */
    public String questionHash(String question) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("MD5")
                    .digest(question.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException e) {
            return String.valueOf(question.hashCode());
        }
    }

    /** 仅查 L1 Caffeine（同步、最快路径）：Service 层入口先挡高频重复。 */
    public String getLocalCachedAnswer(String question) {
        var cache = Objects.requireNonNull(cacheManager.getCache(CacheKeys.LOCAL_CACHE_ANSWER));
        return cache.get(question, String.class);
    }

    /** L1 + L2 联动查询：先本地，miss 查 Redis，都 miss 返回空。 */
    public Mono<String> getCachedAnswer(String question) {
        // 1) L1：Caffeine 直接同步取，命中即返回（最快路径）
        var cache = Objects.requireNonNull(cacheManager.getCache(CacheKeys.LOCAL_CACHE_ANSWER));
        String l1hit = cache.get(question, String.class);
        if (l1hit != null) {
            log.debug("[缓存命中] L1 Caffeine: qhash={}", questionHash(question));
            return Mono.just(l1hit);
        }

        // 2) L2：Redis（开发环境可能没有 ReactiveStringRedisTemplate）
        if (redisTemplate == null) {
            return Mono.empty();
        }
        String key = CacheKeys.REDIS_PREFIX_ANSWER + questionHash(question);
        return redisTemplate.opsForValue().get(key)
                .doOnNext(value -> {
                    log.debug("[缓存命中] L2 Redis: qhash={}", questionHash(question));
                    // L2 命中回填 L1，后续请求直接本地命中
                    cache.put(question, value);
                })
                .onErrorResume(e -> {
                    log.warn("[缓存降级] Redis 不可用，跳过 L2 查询: {}", e.getMessage());
                    return Mono.empty();
                });
    }

    /** 多级写入：同时写 L1 和 L2。 */
    public Mono<Void> writeAnswer(String question, String answer) {
        // L1：Caffeine
        var cache = Objects.requireNonNull(cacheManager.getCache(CacheKeys.LOCAL_CACHE_ANSWER));
        cache.put(question, answer);

        // L2：Redis（同样降级处理）
        if (redisTemplate == null) {
            return Mono.empty();
        }
        String key = CacheKeys.REDIS_PREFIX_ANSWER + questionHash(question);
        return redisTemplate.opsForValue()
                .set(key, answer, Duration.ofSeconds(redisTtlSeconds))
                .then()
                .onErrorResume(e -> {
                    log.warn("[缓存降级] Redis 写入失败，跳过 L2: {}", e.getMessage());
                    return Mono.empty();
                });
    }
}
