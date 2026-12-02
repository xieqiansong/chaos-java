package lan.chaos.customerservice.orchestration;

import lan.chaos.customerservice.common.constant.CacheKeys;
import lan.chaos.customerservice.rag.RagService;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.reactor.circuitbreaker.operator.CircuitBreakerOperator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Scheduler;

import java.time.Duration;
import java.time.Instant;

/**
 * 流式对话核心服务：把模型调用 + RAG 检索 + 熔断 + 超时 + 线程隔离 + 缓存 + 降级串成一条链路。
 *
 * <p>WHY：这层是整个"智能客服中台"的编排核心——它不是简单地调一下 ChatClient，
 * 而是治理所有生产级痛点：</p>
 * <ul>
 *   <li><b>隔离</b>：subscribeOn 把 HTTP 请求从 Netty 事件循环移到 AI 独立线程池，
 *       避免模型慢拖垮整个应用的所有 SSE 连接</li>
 *   <li><b>RAG 增强</b>：{@link RagService} 存在时先做语义检索，用资料上下文增强 Prompt；
 *       不存在时降级为纯对话（零外部依赖时自动触发）</li>
 *   <li><b>熔断</b>：CircuitBreakerOperator 装饰 Flux，模型连续超时/5xx 时立即切 fallback，
 *       不缓冲流式响应体（注解式 AOP 会有缓冲风险）</li>
 *   <li><b>超时</b>：整流 30s timeout，长尾 token 挂死直接取消</li>
 *   <li><b>降级</b>：异常时先查 Redis 历史答案，再给兜底话术</li>
 *   <li><b>缓存</b>：share() 多路复用同一次模型调用——一路流式吐给 Controller，
 *       另一路异步收集完整答案写回多级缓存，零额外 Token 消耗</li>
 *   <li><b>资源释放</b>：doOnCancel 记录客户端断开（用户关页面/网络波动），
 *       上游模型请求自动取消，不浪费 Token 费用</li>
 * </ul>
 *
 * <p>执行链路（流程图，RAG 开启时）：</p>
 * <pre>
 * question → [CacheService L1→L2] → 命中? → 直接 Flux.just → 返回
 *                        ↓ miss
 * [RagService.search()] → 构建 Prompt(上下文 + 问题)
 *                        ↓
 * chatClient.prompt(prompt).stream().content()
 *   → subscribeOn(aiScheduler) → timeout 30s
 *   → transform(CircuitBreakerOperator) → onErrorResume
 *   → share() ──→ Controller SSE 输出（逐 token 透传）
 *             └─→ collectList → writeCache（异步，不阻塞）
 * </pre>
 *
 * <p>执行链路（RAG 未开启时，降级为纯对话）：</p>
 * <pre>
 * question → Cache 检查 → chatClient.prompt(question).stream() → 后续同上
 * </pre>
 */
@Service
public class StreamingChatService {

    private static final Logger log = LoggerFactory.getLogger(StreamingChatService.class);

    private final ChatClient chatClient;
    private final CircuitBreaker circuitBreaker;
    private final Scheduler aiScheduler;
    private final CacheService cacheService;
    private final FallbackService fallbackService;

    /** RAG 可选增强：VectorStore 未配置时为 null，降级为纯对话 */
    private final RagService ragService;

    public StreamingChatService(
            ChatClient chatClient,
            @Qualifier(CacheKeys.CB_AI_MODEL) CircuitBreaker circuitBreaker,
            @Qualifier("aiScheduler") Scheduler aiScheduler,
            CacheService cacheService,
            FallbackService fallbackService,
            @Autowired(required = false) RagService ragService) {
        this.chatClient = chatClient;
        this.circuitBreaker = circuitBreaker;
        this.aiScheduler = aiScheduler;
        this.cacheService = cacheService;
        this.fallbackService = fallbackService;
        this.ragService = ragService;
        if (ragService != null) {
            log.info("[流式服务] RAG 增强已激活");
        } else {
            log.info("[流式服务] RAG 未激活，降级为纯对话");
        }
    }

    /**
     * 流式对话主入口。
     *
     * @param question 用户提问
     * @param userId 用户 ID（降级查缓存用）
     * @return 逐 token 的 Flux<String>，含可选 RAG + 熔断/超时/降级/缓存写回/线程隔离全链路治理
     */
    public Flux<String> streamChat(String question, String userId) {
        // 0) L1 Caffeine 先行：同步查，命中直接 Flux.just 返回，省掉整条模型调用链路
        String localCached = cacheService.getLocalCachedAnswer(question);
        if (localCached != null) {
            log.debug("[流式入口] L1 Caffeine 命中，直接返回，userId={}", userId);
            return Flux.just(localCached);
        }

        Instant start = Instant.now();

        // 1) 构造 Prompt（RAG 增强 or 纯对话）
        // RAG 检索是同步 VectorStore.similaritySearch()，放到 aiScheduler 上跑
        var promptMono = (ragService != null)
                ? reactor.core.publisher.Mono.fromCallable(() -> {
                    var messages = ragService.buildRagMessages(question);
                    return new Prompt(messages);
                }).subscribeOn(aiScheduler)
                : reactor.core.publisher.Mono.just(new Prompt(question));

        // 2) 核心流式链路
        Flux<String> tokens = promptMono
                .flatMapMany(prompt -> chatClient.prompt(prompt).stream().content())
                // —— 线程隔离：HTTP 请求走独立 AI 线程池，不阻塞 Netty I/O ——
                .subscribeOn(aiScheduler)
                // —— 整体超时：30s 没完成就 cancel，释放资源 ——
                .timeout(Duration.ofSeconds(30))
                // —— 响应式熔断器：不缓冲 Flux，逐 token 透传 ——
                .transform(CircuitBreakerOperator.of(circuitBreaker))
                // —— 兜底：熔断/超时/模型异常 → fallback（带 [FALLBACK] 前缀） ——
                .onErrorResume(t -> fallbackService.fallbackStream(question, t))
                // —— 客户端断连时自动 cancel 上游请求，释放 Token ——
                .doOnCancel(() -> log.info("[SSE] 客户端断开，取消模型请求。userId={}, qhash={}",
                        userId, cacheService.questionHash(question)))
                .doFinally(signal -> {
                    long duration = Duration.between(start, Instant.now()).toMillis();
                    log.info("[SSE] 流结束，signal={}, duration={}ms, userId={}",
                            signal, duration, userId);
                });

        // 3) 多路复用 + 异步缓存写回
        // share() 把 cold Flux 变成 hot，保证一次模型调用，Controller 和缓存各拿一份
        Flux<String> shared = tokens.share();

        // 异步收集完整答案写回多级缓存（不阻塞 Controller 的流式输出）
        // fallback 结果以 [FALLBACK] 开头，过滤掉不写回缓存（避免污染）
        shared.collectList()
                .map(list -> String.join("", list))
                .filter(answer -> !answer.startsWith("[FALLBACK]"))
                .flatMap(answer -> cacheService.writeAnswer(question, answer))
                .subscribe(null, e -> log.warn("[缓存写回] 失败: {}", e.getMessage()));

        return shared;
    }
}
