package lan.chaos.customerservice.common.config;

import lan.chaos.customerservice.common.constant.CacheKeys;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.CacheManager;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * 本地缓存配置（Caffeine）：多级缓存的 L1 层。
 *
 * <p>WHY：用户高频重复问相似问题（如"怎么退款"、"营业时间"），
 * 本地 Caffeine 命中直接返回，省掉 Redis 网络 + Token 消耗。
 * TTL 短（5 分钟）是为了让新信息（如营业时间变更）尽快生效。</p>
 */
@Configuration
public class CacheConfig {

    @Value("${ai.cache.local-ttl-seconds:300}")
    private long localTtlSeconds;

    @Bean
    public CacheManager caffeineCacheManager() {
        CaffeineCacheManager manager = new CaffeineCacheManager(CacheKeys.LOCAL_CACHE_ANSWER);
        manager.setCaffeine(Caffeine.newBuilder()
                .expireAfterWrite(Duration.ofSeconds(localTtlSeconds))
                .maximumSize(1000)
                .recordStats());
        return manager;
    }
}
