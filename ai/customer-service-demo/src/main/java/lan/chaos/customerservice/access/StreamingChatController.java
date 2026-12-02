package lan.chaos.customerservice.access;

import lan.chaos.customerservice.common.model.ChatRequest;
import lan.chaos.customerservice.orchestration.StreamingChatService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;

import java.time.Duration;

/**
 * SSE 流式对话 Controller：接入层的唯一职责是"长连接管理 + 心跳保活 + 断线感知"。
 *
 * <p>WHY：Controller 不承载业务逻辑（熔断/降级/缓存都在 Service 层），
 * 只做三件事——</p>
 * <ol>
 *   <li>把 Service 的 token 流包装成 SSE 帧（加 ServerSentEvent）</li>
 *   <li>定时心跳帧保持 TCP 活跃，防止 Nginx/网关 proxy_read_timeout 断开</li>
 *   <li>客户端断线时，doOnCancel 触发 Service 层的上游取消（释放 Token 成本）</li>
 * </ol>
 *
 * <p>踩坑记录（来自实战）：</p>
 * <ul>
 *   <li><b>不要手动写 hop-by-hop 头</b>（Connection/Transfer-Encoding）—— Netty 自动管理；
 *       手动设置会触发编码器异常或连接管理问题</li>
 *   <li><b>SSE 心跳用 comment 而非空 data</b>：`ServerSentEvent.builder("").comment("ping").build()`
 *       会输出 `: ping\n\n`，前端 EventSource 自动忽略，Nginx 也不会缓冲/丢弃</li>
 *   <li><b>takeUntil 优雅结束</b>：数据流出 `[DONE]` 后整体 Flux 结束，
 *       心跳流也随之停止，不会继续空跑</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/ai")
public class StreamingChatController {

    private static final Logger log = LoggerFactory.getLogger(StreamingChatController.class);

    private final StreamingChatService chatService;

    @Value("${ai.heartbeat-interval-seconds:15}")
    private long heartbeatIntervalSeconds;

    public StreamingChatController(StreamingChatService chatService) {
        this.chatService = chatService;
    }

    /**
     * SSE 流式对话入口。
     *
     * <p>返回流的合并策略：数据流 → 心跳流（每 15s 一次 ping 注释），
     * 数据流出 {@code [DONE]} 后整体 takeUntil 结束。</p>
     *
     * @param request 包含 userId 和 question
     * @return SSE 事件流，每事件一个 token
     */
    @PostMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> streamChat(@RequestBody ChatRequest request) {
        // 1) 业务数据流：Service 层已经做好了熔断/超时/线程隔离/降级
        Flux<ServerSentEvent<String>> dataStream = chatService
                .streamChat(request.getQuestion(), request.getUserId())
                .map(token -> ServerSentEvent.builder(token).build())
                // 正常结束 → [DONE] 标记，前端收到后关闭 EventSource
                .concatWith(Flux.just(ServerSentEvent.builder("[DONE]").build()));

        // 2) 心跳流：每 heartbeatIntervalSeconds 发一次 comment（EventSource 自动忽略），
        //    防止代理层（Nginx/网关）proxy_read_timeout 断开长连接
        Flux<ServerSentEvent<String>> heartbeatStream = Flux
                .interval(Duration.ofSeconds(heartbeatIntervalSeconds))
                .map(i -> ServerSentEvent.<String>builder().comment("ping").build());

        // 3) 合并：takeUntil 让数据流发出 [DONE] 后整体 Flux 结束，心跳随之停止
        return Flux.merge(dataStream, heartbeatStream)
                .takeUntil(sse -> sse.data() != null && "[DONE]".equals(sse.data()))
                .doOnCancel(() -> log.info("[SSE] 客户端断开，userId={}", request.getUserId()))
                .doOnError(e -> log.error("[SSE] 流异常，userId={}", request.getUserId(), e));
    }

    /**
     * 轻量健康检查端点：供监控系统探活。
     * 生产部署时通常由 /actuator/health 承担，但这里留一个业务级健康检查。
     */
    @GetMapping("/health")
    public Flux<String> health() {
        return Flux.just("{\"status\":\"ok\"}");
    }
}
