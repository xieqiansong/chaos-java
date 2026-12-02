package lan.chaos.customerservice.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

/**
 * AI 服务可观测性指标：TTFT（首 Token 延迟）+ Token 消耗量 + 调用计数。
 *
 * <p>WHY：生产环境里 AI 服务需要两个关键观测维度——</p>
 * <ul>
 *   <li><b>TTFT</b>（Time To First Token）：首字延迟，P95 应 ≤ 1.5s；
 *       超过 3s 说明模型或网络有问题，需要告警</li>
 *   <li><b>Token 消耗</b>：按接口/用户/模型维度监控用量，设置预算告警——
 *       被恶意刷接口会直接导致账单爆炸，必须有实时监控</li>
 * </ul>
 *
 * <p>指标通过 Micrometer 注册，Prometheus endpoint 暴露：{@code /actuator/prometheus}</p>
 */
@Component
public class AiMetrics {

    /** TTFT 计时器：记录从请求发出到收到第一个 token 的耗时 */
    public final Timer ttftTimer;
    /** 单次完整流式调用耗时 */
    public final Timer totalDurationTimer;
    /** 总 Token 消耗计数器（生产上可接模型 API 的 usage 返回） */
    public final Counter tokenConsumedCounter;
    /** 熔断触发计数 */
    public final Counter fallbackCounter;
    /** 缓存命中率计数（分子） */
    public final Counter cacheHitCounter;
    /** 缓存总请求计数（分母） */
    public final Counter cacheTotalCounter;

    public AiMetrics(MeterRegistry registry) {
        this.ttftTimer = Timer.builder("ai.chat.ttft")
                .description("Time to First Token")
                .publishPercentiles(0.5, 0.9, 0.95, 0.99)
                .publishPercentileHistogram()
                .register(registry);

        this.totalDurationTimer = Timer.builder("ai.chat.total.duration")
                .description("Total streaming call duration")
                .publishPercentiles(0.5, 0.9, 0.95, 0.99)
                .register(registry);

        this.tokenConsumedCounter = Counter.builder("ai.chat.tokens.consumed")
                .description("Total tokens consumed across all calls")
                .register(registry);

        this.fallbackCounter = Counter.builder("ai.chat.fallback")
                .description("Fallback triggered count")
                .register(registry);

        this.cacheHitCounter = Counter.builder("ai.cache.hit")
                .description("Cache hit count")
                .register(registry);

        this.cacheTotalCounter = Counter.builder("ai.cache.total")
                .description("Cache total requests")
                .register(registry);
    }

    /** 记录一次 fallback 触发 */
    public void recordFallback() {
        fallbackCounter.increment();
    }

    /** 记录缓存命中 */
    public void recordCacheHit() {
        cacheHitCounter.increment();
        cacheTotalCounter.increment();
    }

    /** 记录缓存请求（未命中时只调这个） */
    public void recordCacheMiss() {
        cacheTotalCounter.increment();
    }
}
