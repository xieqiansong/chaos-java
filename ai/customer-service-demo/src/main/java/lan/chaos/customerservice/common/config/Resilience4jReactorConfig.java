package lan.chaos.customerservice.common.config;

import lan.chaos.customerservice.common.constant.CacheKeys;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * Resilience4j 熔断器配置：编程式注册 CircuitBreaker 实例。
 *
 * <p>WHY：为什么不用注解式 {@code @CircuitBreaker} + yml instances？
 * <ul>
 *   <li>Reactor 场景下，注解式 AOP 代理拿到整个返回值（Flux），
 *       而 CircuitBreakerOperator 把保护下沉到 Flux 的每一次 onNext/onError，
 *       对逐个 token 的流式场景更精确</li>
 *   <li>编程式能注册 EventPublisher 监听器，单测里可以 assert 熔断状态，
 *       这在验证"熔断后是否走 fallback"的测试中很关键</li>
 * </ul></p>
 */
@Configuration
public class Resilience4jReactorConfig {

    private static final Logger log = LoggerFactory.getLogger(Resilience4jReactorConfig.class);

    /**
     * AI 模型调用专用熔断器：20 次窗口，10% 失败即熔断。
     * 模型偶发超时很常见，窗口太小（如 5 次）容易误触发，太大响应太慢。
     */
    @Bean(name = CacheKeys.CB_AI_MODEL)
    public CircuitBreaker aiModelCircuitBreaker() {
        CircuitBreakerConfig config = CircuitBreakerConfig.custom()
                .slidingWindowSize(20)
                .failureRateThreshold(10)
                .slowCallDurationThreshold(Duration.ofSeconds(8))
                .waitDurationInOpenState(Duration.ofSeconds(20))
                .permittedNumberOfCallsInHalfOpenState(3)
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .build();

        CircuitBreaker cb = CircuitBreakerRegistry.of(config)
                .circuitBreaker(CacheKeys.CB_AI_MODEL);

        // 状态变更日志 + 事件监听（单测里可以用 EventConsumer 验证）
        cb.getEventPublisher()
                .onCallNotPermitted(e -> log.warn("[CB] 熔断器打开，拒绝本次模型调用，fallback 介入"))
                .onStateTransition(e -> log.info("[CB] 状态变更 {} -> {}",
                        e.getStateTransition().getFromState(), e.getStateTransition().getToState()))
                .onError(e -> log.warn("[CB] 失败计数 +1，耗时 {}ms", e.getElapsedDuration().toMillis()))
                .onSuccess(e -> log.debug("[CB] 成功计数 +1，耗时 {}ms", e.getElapsedDuration().toMillis()));

        return cb;
    }
}
