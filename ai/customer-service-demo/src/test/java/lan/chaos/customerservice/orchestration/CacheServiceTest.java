package lan.chaos.customerservice.orchestration;

import lan.chaos.customerservice.common.constant.CacheKeys;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

/**
 * CacheService 单元测试：验证多级缓存 L1/L2 读写逻辑，零外部依赖。
 */
@ExtendWith(MockitoExtension.class)
class CacheServiceTest {

    @Mock CacheManager cacheManager;
    @Mock Cache caffeineCache;
    @Mock ReactiveStringRedisTemplate redisTemplate;

    @Test
    @DisplayName("questionHash: 相同问题 → 相同 hash，长度固定 32 位（MD5 hex）")
    void questionHash_stable() {
        CacheService svc = new CacheService(cacheManager, null);
        String q = "你好";
        assertThat(svc.questionHash(q)).hasSize(32);
        assertThat(svc.questionHash(q)).isEqualTo(svc.questionHash(q));
        assertThat(svc.questionHash(q)).isNotEqualTo(svc.questionHash("你好啊"));
    }

    @Test
    @DisplayName("getLocalCachedAnswer: L1 命中 → 直接返回缓存值")
    void getLocalCachedAnswer_hit() {
        CacheService svc = new CacheService(cacheManager, null);
        when(cacheManager.getCache(CacheKeys.LOCAL_CACHE_ANSWER)).thenReturn(caffeineCache);
        // Spring Cache Cache.get(key, Class) 直接返回值本身
        when(caffeineCache.get("你好", String.class)).thenReturn("答案A");

        assertThat(svc.getLocalCachedAnswer("你好")).isEqualTo("答案A");
    }

    @Test
    @DisplayName("getLocalCachedAnswer: L1 miss → 返回 null")
    void getLocalCachedAnswer_miss() {
        CacheService svc = new CacheService(cacheManager, null);
        when(cacheManager.getCache(CacheKeys.LOCAL_CACHE_ANSWER)).thenReturn(caffeineCache);
        when(caffeineCache.get("miss", String.class)).thenReturn(null);

        assertThat(svc.getLocalCachedAnswer("miss")).isNull();
    }

    @Test
    @DisplayName("writeAnswer: L1 写入正常，L2 Redis 抛错自动降级不报错")
    void writeAnswer_l1ok_l2degraded() {
        CacheService svc = new CacheService(cacheManager, redisTemplate);
        when(cacheManager.getCache(CacheKeys.LOCAL_CACHE_ANSWER)).thenReturn(caffeineCache);

        // Redis ops.set 抛错 → onErrorResume 降级
        @SuppressWarnings("unchecked")
        var ops = mock(org.springframework.data.redis.core.ReactiveValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(ops);
        when(ops.set(anyString(), anyString(), any())).thenReturn(Mono.error(new RuntimeException("Redis down")));

        StepVerifier.create(svc.writeAnswer("问题B", "答案B"))
                .verifyComplete();

        verify(caffeineCache).put("问题B", "答案B");
    }

    @Test
    @DisplayName("writeAnswer: Redis bean 不存在时 → 只写 L1，不 NPE")
    void writeAnswer_noRedisBean() {
        CacheService svc = new CacheService(cacheManager, null);
        when(cacheManager.getCache(CacheKeys.LOCAL_CACHE_ANSWER)).thenReturn(caffeineCache);

        StepVerifier.create(svc.writeAnswer("问题C", "答案C"))
                .verifyComplete();

        verify(caffeineCache).put("问题C", "答案C");
        verifyNoInteractions(redisTemplate);
    }
}
