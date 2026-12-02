package lan.chaos.customerservice;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cache.annotation.EnableCaching;

/**
 * 企业级智能客服中台启动类。
 *
 * <p>WHY：这个 Demo 的核心挑战是把 WebFlux（SSE 长连接）+ Resilience4j（响应式熔断）+
 * Spring AI（流式模型调用）+ 多级缓存（Caffeine/Redis）组合起来——每一层都有自己的资源边界：
 * WebFlux 扛住大量 SSE 连接不耗尽 Netty 线程；Resilience4j 防止模型雪崩拖垮整条链路；
 * AI 线程池隔离模型调用不阻塞事件循环；多级缓存减少 Token 消耗；心跳 + 断线取消释放资源。</p>
 */
@SpringBootApplication
@EnableCaching
public class CustomerServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(CustomerServiceApplication.class, args);
    }
}
