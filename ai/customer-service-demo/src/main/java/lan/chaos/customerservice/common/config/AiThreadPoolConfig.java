package lan.chaos.customerservice.common.config;

import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * 独立 AI 线程池配置：把模型调用从 WebFlux Netty 事件循环隔离出来。
 *
 * <p>WHY：WebFlux 本身是单线程事件循环，但 Spring AI 的 HTTP 客户端（WebClient）
 * 发起的外部 HTTP 请求在 Reactor 里默认走 parallel 线程池——如果模型服务响应慢，
 * parallel 线程池耗尽会拖累整个 WebFlux 应用的所有响应。
 * 独立线程池 + {@code subscribeOn} 把 AI 调用完全隔离，其他业务不受影响。</p>
 *
 * <p>参数选择（IO 密集型）：
 * <ul>
 *   <li>核心 = CPU * 2：保证基础吞吐</li>
 *   <li>最大 = CPU * 4：高峰时弹性扩容</li>
 *   <li>有界队列 + CallerRunsPolicy：触发背压，队列满时让提交者（Netty I/O 线程）自己跑，
 *       避免静默丢任务；同时迫使上游降速，是"资源治理"的关键手段</li>
 * </ul></p>
 */
@Configuration
public class AiThreadPoolConfig {

    private static final int CPU = Runtime.getRuntime().availableProcessors();

    /** 专门用于 AI 模型调用的 Reactor Scheduler */
    @Bean("aiScheduler")
    public Scheduler aiScheduler() {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                CPU * 2,
                CPU * 4,
                60L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(500),
                r -> {
                    Thread t = new Thread(r, "ai-worker-" + System.currentTimeMillis());
                    t.setDaemon(true);
                    return t;
                },
                // 背压：队列满时由提交线程（Netty I/O）自己执行任务，
                // 不丢请求 + 迫使上游降速
                new ThreadPoolExecutor.CallerRunsPolicy()
        );
        return Schedulers.fromExecutor(executor);
    }
}
