package lan.chaos.customerservice.orchestration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

/**
 * 熔断降级兜底：模型调用失败时的第二道防线。
 *
 * <p>WHY：AI 场景下"兜底话术"远不止返回固定文案——
 * 先查 Redis 有没有该问题的历史缓存答案（用户之前问过、模型之前答过、已经落库），
 * 如果缓存也 miss 才返回默认兜底。这样用户体验从"完全不可用"降级到"80% 可用"。</p>
 *
 * <p>触发场景（由 StreamingChatService 的 onErrorResume 或 CircuitBreakerOpenException 驱动）：
 * <ul>
 *   <li>熔断器打开（模型连续超时/5xx）</li>
 *   <li>模型超时（超过 30s 整体超时）</li>
 *   <li>模型返回异常响应</li>
 * </ul></p>
 */
@Service
public class FallbackService {

    private static final Logger log = LoggerFactory.getLogger(FallbackService.class);

    private final CacheService cacheService;

    @Value("${ai.fallback-message:抱歉，当前智能助手繁忙，请稍后再试或转人工客服。}")
    private String fallbackMessage;

    public FallbackService(CacheService cacheService) {
        this.cacheService = cacheService;
    }

    /**
     * 流式 fallback：先查缓存，miss 回默认话术。
     * 之所以用 Flux 而非 Mono，是要和正常路径返回类型保持一致，Controller 层统一处理。
     * fallback 结果统一加 [FALLBACK] 前缀，方便 Service 层过滤不写回缓存。
     */
    public Flux<String> fallbackStream(String question, Throwable t) {
        log.warn("[降级触发] questionHash={}, reason={}",
                cacheService.questionHash(question),
                t == null ? "CircuitBreakerOpen" : t.getMessage());

        // 先查缓存：用户之前问过 → 直接给历史答案，比默认兜底体验好得多
        return cacheService.getCachedAnswer(question)
                .flatMapMany(cached -> {
                    log.info("[降级缓存命中] 用历史答案兜底，长度={}", cached.length());
                    return Flux.just("[FALLBACK] " + cached);
                })
                .switchIfEmpty(Flux.just("[FALLBACK] " + fallbackMessage));
    }

    /** 非流式 fallback（保留接口，后续扩展同步场景时可用）。 */
    public String fallbackString(String question, Throwable t) {
        log.warn("[降级触发(同步)] reason={}", t == null ? "CircuitBreakerOpen" : t.getMessage());
        return cacheService.getCachedAnswer(question).blockOptional().orElse(fallbackMessage);
    }
}
