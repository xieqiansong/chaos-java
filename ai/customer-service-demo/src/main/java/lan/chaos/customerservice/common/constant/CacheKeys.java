package lan.chaos.customerservice.common.constant;

/**
 * 全局常量：缓存 key 前缀、熔断器名字、Redis key 命名规范。
 *
 * <p>WHY：分布式系统里缓存 key 必须统一命名，否则不同服务可能冲突。
 * 集中管理避免散落魔法字符串，改前缀时只动一处。</p>
 */
public final class CacheKeys {

    private CacheKeys() {}

    /** 熔断器实例名：对应 Resilience4j CircuitBreaker 注册时的 name */
    public static final String CB_AI_MODEL = "aiModel";

    /** 本地缓存名（Caffeine）：历史问题 -> 答案 */
    public static final String LOCAL_CACHE_ANSWER = "answerCache";

    /** Redis key 前缀：历史问题答案缓存 */
    public static final String REDIS_PREFIX_ANSWER = "ai:answer:";

    /** Redis key 前缀：问题签名 -> 答案 MD5（去重） */
    public static final String REDIS_PREFIX_QUESTION_HASH = "ai:qhash:";
}
