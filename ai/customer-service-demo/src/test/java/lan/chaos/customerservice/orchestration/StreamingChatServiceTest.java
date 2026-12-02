package lan.chaos.customerservice.orchestration;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.chat.client.ChatClient;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;
import reactor.test.StepVerifier;

import java.time.Duration;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * StreamingChatService 单元测试：零 Spring 上下文。
 * ChatClient 用 RETURNS_DEEP_STUBS mock 链式调用——prompt(String).stream().content()。
 */
@ExtendWith(MockitoExtension.class)
class StreamingChatServiceTest {

    @Mock CacheService cacheService;
    @Mock FallbackService fallbackService;

    private CircuitBreaker cb;

    @BeforeEach
    void setUp() {
        cb = CircuitBreaker.of("test-cb", CircuitBreakerConfig.custom()
                .slidingWindowSize(1)
                .failureRateThreshold(100)
                .waitDurationInOpenState(Duration.ofHours(1))
                .build());
        lenient().when(cacheService.getLocalCachedAnswer(anyString())).thenReturn(null);
    }

    /** 构造带 RETURNS_DEEP_STUBS 的 ChatClient mock，链式调用自动返回 mock */
    private ChatClient mockChatClient(Flux<String> contentFlux) {
        ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        // prompt(String) —— 纯对话模式
        when(client.prompt(anyString()).stream().content()).thenReturn(contentFlux);
        // prompt(Prompt) —— RAG 增强模式（RagService 激活时走这个分支）
        when(client.prompt(any(org.springframework.ai.chat.prompt.Prompt.class)).stream().content())
                .thenReturn(contentFlux);
        return client;
    }

    private StreamingChatService buildService(Flux<String> contentFlux) {
        return new StreamingChatService(
                mockChatClient(contentFlux), cb,
                Schedulers.boundedElastic(),
                cacheService, fallbackService,
                null /* ragService 未激活：模拟无 VectorStore 的场景 */);
    }

    @Test
    @DisplayName("正常流式：逐 token 返回，不带 [FALLBACK] 前缀")
    void streamChat_normal() {
        StreamingChatService svc = buildService(Flux.just("你好", "，", "世界"));

        StepVerifier.create(svc.streamChat("hi", "u1"))
                .expectNext("你好")
                .expectNext("，")
                .expectNext("世界")
                .verifyComplete();
    }

    @Test
    @DisplayName("L1 Caffeine 命中：直接返回缓存值，不调 ChatClient")
    void streamChat_l1cacheHit() {
        when(cacheService.getLocalCachedAnswer(anyString())).thenReturn("缓存答案");
        StreamingChatService svc = buildService(Flux.just("不该返回"));

        StepVerifier.create(svc.streamChat("hi", "u1"))
                .expectNext("缓存答案")
                .verifyComplete();
    }

    @Test
    @DisplayName("熔断触发：模型异常 → CircuitBreaker 记录失败 → fallback 介入")
    void streamChat_fallback_whenCircuitOpen() {
        StreamingChatService svc = buildService(Flux.error(new RuntimeException("模型超时")));
        when(fallbackService.fallbackStream(anyString(), any()))
                .thenReturn(Flux.just("[FALLBACK] 抱歉"));

        StepVerifier.create(svc.streamChat("hi", "u1"))
                .expectNext("[FALLBACK] 抱歉")
                .verifyComplete();
    }

    @Test
    @DisplayName("timeout 触发：模型无限慢 → 30s timeout → fallback")
    void streamChat_fallback_whenTimeout() {
        StreamingChatService svc = buildService(Flux.never());
        when(fallbackService.fallbackStream(anyString(), any()))
                .thenReturn(Flux.just("[FALLBACK] 超时兜底"));

        StepVerifier.withVirtualTime(() -> svc.streamChat("hi", "u1"))
                .thenAwait(Duration.ofSeconds(31))
                .expectNext("[FALLBACK] 超时兜底")
                .verifyComplete();
    }
}
