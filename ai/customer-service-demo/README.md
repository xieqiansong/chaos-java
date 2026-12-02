# customer-service-demo

**综合实战 Demo · 企业级智能客服中台**

一个具备 **SSE 流式输出、响应式熔断降级、多级缓存、独立线程池隔离、可观测性** 的 AI 客服问答服务。
覆盖了从接入层到编排治理层再到模型适配层的完整微服务架构，每一层都对应真实线上痛点。

---

## 1. 一句话定位

学什么：把 WebFlux SSE 长连接 + Resilience4j 响应式熔断 + Spring AI 流式模型调用 + RAG 向量检索 + Caffeine/Redis 多级缓存串成一条生产级链路，理解 AI 服务如何做资源隔离、熔断降级、知识库增强和 Token 成本管控。

覆盖能力：SSE 流式、心跳保活、客户端断线取消、响应式 CircuitBreaker（不缓冲 Flux）、RAG 向量检索（自动激活）、多级缓存 L1→L2、独立 AI 线程池（背压）、超时兜底、Metrics 监控。

---

## 2. 技术栈与入口

| 层 | 组件 | 作用 |
|---|---|---|
| 接入层 | **WebFlux**（Netty） | 扛 SSE 长连接，避免 Tomcat 线程耗尽 |
| 编排治理 | **Resilience4j Reactor** | CircuitBreakerOperator 装饰 Flux，逐 token 透传不缓冲 |
| 编排治理 | **AI 独立线程池** | ThreadPoolExecutor + CallerRunsPolicy 背压，隔离模型调用 |
| RAG | **Spring AI VectorStore** | SimpleVectorStore（默认内存）/ PgVector（profile），检索私有知识库 |
| RAG | **TokenTextSplitter + TextReader** | 文档 ETL：读取 → 切分 → 向量化入库 |
| 缓存 | **Caffeine**（L1）+ **Redis**（L2，可选） | 本地命中省网络，Redis 多副本共享，不可用时自动降级 |
| 模型适配 | **Spring AI 1.1.0** | 统一 ChatClient + EmbeddingModel，对接本地 llama-server 或任意 OpenAI 兼容端点 |
| 可观测 | **Micrometer + Prometheus** | TTFT / Token 消耗 / 熔断触发 / 缓存命中率指标 |
| 构建 | SB 3.5.14 + JDK 17 | 父 POM `chaos-parent-jdk17` + `chaos-dependencies-spring-boot3` |

### 入口类与触发方式

| 入口 | 位置 | 说明 |
|---|---|---|
| 启动类 | `lan.chaos.customerservice.CustomerServiceApplication` | `mvn spring-boot:run` |
| SSE 流式端点 | `POST /api/v1/ai/chat/stream` | curl 或前端 EventSource 对接 |
| RAG 文档入库 | `POST /api/v1/rag/ingest` | 上传知识库文件（glob 支持批量） |
| RAG 语义检索 | `GET /api/v1/rag/search?q=...` | 调试用，返回检索到的文档片段 |
| RAG FAQ 快速入库 | `POST /api/v1/rag/faq` | 运营侧动态添加常见问题 |
| 健康检查 | `GET /api/v1/ai/health` | 探活 |
| Metrics | `GET /actuator/prometheus` | Prometheus 抓取 |

> **RAG 自动激活**：只要 EmbeddingModel 存在（配置了 `spring.ai.openai.api-key`），SimpleVectorStore + RagService 自动创建。未配置 API Key 时，整个 RAG 子系统不激活，业务降级为纯对话——开发环境零外部依赖也能跑。

### 目录结构

```
src/main/java/lan/chaos/customerservice/
├── CustomerServiceApplication.java              # 启动类（@EnableCaching）
├── access/                                       # 接入层：只做 SSE + 心跳 + 断线取消
│   ├── StreamingChatController.java              # POST /api/v1/ai/chat/stream
│   └── RagController.java                        # RAG 知识库管理（ingest/search/faq）
├── orchestration/                                # 编排治理层（核心）
│   ├── StreamingChatService.java                 # 模型调用链编排（RAG + 熔断/超时/线程/缓存写回）
│   ├── FallbackService.java                      # 熔断兜底：缓存命中 → 默认话术
│   └── CacheService.java                         # 多级缓存：Caffeine L1 + Redis L2
├── rag/                                          # RAG 检索增强（VectorStore 存在时激活）
│   └── RagService.java                           # ETL（文档入库）+ 语义检索 + Prompt 构造
├── model/                                        # 模型适配层
│   ├── ChatClientConfig.java                     # Spring AI ChatClient 默认配置
│   └── VectorStoreConfig.java                    # SimpleVectorStore（默认）/ pgvector profile
├── observability/                                # 可观测性
│   └── AiMetrics.java                            # TTFT / Token / 熔断 / 缓存指标
└── common/                                       # 公共支撑
    ├── config/
    │   ├── AiThreadPoolConfig.java               # 独立 AI 线程池 + Reactor Scheduler
    │   ├── CacheConfig.java                      # Caffeine 缓存配置
    │   └── Resilience4jReactorConfig.java         # 编程式 CircuitBreaker 注册 + 事件监听
    ├── constant/CacheKeys.java                   # 缓存 key 前缀、熔断器名字
    └── model/ChatRequest.java                    # 样例数据 + DTO
```

---

## 3. 快速开始

### 前置条件

- JDK 17+
- Maven 3.9+
- **推荐**：本地 llama.cpp llama-server（OpenAI 兼容端点，默认 `http://localhost:8080/v1`，同时提供 ChatModel + EmbeddingModel）
- **可选**：Redis（不启动自动降级为只用 Caffeine）
- **可选**：PostgreSQL + pgvector（`-Dspring-boot.run.profiles=pgvector` 启用，持久化向量存储）

### 启动

```bash
# 方式 A：直接运行（无外部依赖，纯对话模式）
mvn -pl ai/customer-service-demo spring-boot:run

# 方式 B：启用 RAG + pgvector（需要 Postgres + pgvector 扩展）
mvn -pl ai/customer-service-demo spring-boot:run -Dspring-boot.run.profiles=pgvector

# 方式 C：打 jar
mvn -pl ai/customer-service-demo package -DskipTests
java -jar ai/customer-service-demo/target/customer-service-demo-1.0-SNAPSHOT.jar
```

### 验证命令

```bash
# ① 纯 SSE 流式对话
curl -X POST http://localhost:8080/api/v1/ai/chat/stream \
  -H "Content-Type: application/json" \
  -d '{"userId":"test","question":"你好"}'

# ② RAG 知识库入库（先把 resources/rag/customer-faq.txt 上传）
curl -X POST http://localhost:8080/api/v1/rag/ingest \
  -H "Content-Type: application/json" \
  -d '{"path":"classpath:rag/customer-faq.txt"}'
# 返回示例: {"files":1,"chunks":12}

# ③ RAG 语义检索（调试用，看检索到了什么）
curl "http://localhost:8080/api/v1/rag/search?q=退款政策"
# 返回示例: {"count":3,"results":["自购买日起7天内无理由退款...", ...]}

# ④ RAG 增强流式对话（入库后，chat/stream 自动走 RAG 链路）
curl -X POST http://localhost:8080/api/v1/ai/chat/stream \
  -H "Content-Type: application/json" \
  -d '{"userId":"test","question":"退款需要多久到账？"}'
# 模型回答会基于知识库中"退款政策"那段资料，而不是凭空编

# ⑤ 运营侧快速加 FAQ（无需重新入库整个文件）
curl -X POST http://localhost:8080/api/v1/rag/faq \
  -H "Content-Type: application/json" \
  -d '{"content":"Q: 支持哪些支付方式？A: 微信支付、支付宝、银联、Apple Pay。"}'

# 健康检查
curl http://localhost:8080/api/v1/ai/health

# Prometheus 指标
curl http://localhost:8080/actuator/prometheus
```

> **Nginx 部署注意**：SSE 必须关闭代理缓冲 + 延长读超时：
> ```nginx
> proxy_buffering off;
> proxy_read_timeout 300s;
> proxy_set_header X-Accel-Buffering no;
> ```

### 单元测试

```bash
mvn -pl ai/customer-service-demo test
```

全部测试零外部依赖（无 Redis、无模型），纯 Mockito + StepVerifier：

| 测试类 | 覆盖场景 |
|---|---|
| `CacheServiceTest` | hash 稳定性、L1 命中/miss、L2 降级、Redis 不可用时跳过 |
| `StreamingChatServiceTest` | 正常流式、L1 缓存命中短路、熔断 fallback、timeout fallback |

---

## 4. 场景一览

| # | 场景 | 触发方式 | 一句话解释 |
|---|---|---|---|
| 1 | **SSE 流式输出** | POST /chat/stream | Flux<String> 逐 token 推，前端 EventSource 打字机效果 |
| 2 | **心跳保活** | 内置 | 每 15s 发 SSE comment `: ping`，防止 Nginx 断开 |
| 3 | **客户端断线取消** | 关闭前端页面 | SSE doOnCancel 自动 cancel 上游模型请求，释放 Token 成本 |
| 4 | **RAG 向量检索（可选）** | POST /rag/ingest 后 chat/stream 自动触发 | 先查私有知识库，再带资料上下文流式回答，抑制幻觉 |
| 5 | **RAG ETL** | POST /rag/ingest + /rag/faq | 文件/FAQ 入库：TextReader → TokenTextSplitter → VectorStore |
| 6 | **响应式熔断** | 模型超时/5xx 连续 2 次 | CircuitBreaker 打开 → 立即 fallback，**不缓冲 Flux** |
| 7 | **降级兜底** | 熔断触发 | 先查 Redis 历史缓存答案，miss 返回默认话术 |
| 8 | **多级缓存命中** | 高频重复问题 | Caffeine L1 → Redis L2 → LLM，逐层命中减少 Token 消耗 |
| 9 | **独立线程池隔离** | 流式调用自动 subscribeOn | 模型走 `aiScheduler`，不阻塞 WebFlux Netty 事件循环 |
| 10 | **整体超时** | 30s 没完成 | timeout 取消 → fallback，防止长尾连接挂死 |

---

## 5. 场景详解

### 5.1 SSE 流式 + 心跳

**入口**：`StreamingChatController.streamChat()`

核心代码（Controller 只做 3 件事）：

```java
// 1) 业务流：Service 层已经治理好（熔断/缓存/线程）
Flux<ServerSentEvent<String>> dataStream = chatService.streamChat(question, userId)
        .map(token -> ServerSentEvent.builder(token).build())
        .concatWith(Flux.just(ServerSentEvent.builder("[DONE]").build()));

// 2) 心跳：每 15s comment（EventSource 自动忽略）
Flux<ServerSentEvent<String>> heartbeat = Flux
        .interval(Duration.ofSeconds(15))
        .map(i -> ServerSentEvent.<String>builder().comment("ping").build());

// 3) 合并 + 优雅结束
return Flux.merge(dataStream, heartbeat)
        .takeUntil(sse -> "[DONE]".equals(sse.data()))
        .doOnCancel(() -> log.info("客户端断开"));
```

**WHY**：SSE 心跳用 comment（`: ping\n\n`）而不是空 data——Nginx 不缓冲 comment 帧，前端 EventSource 也忽略，是最稳妥的长连接保活方式。

### 5.2 响应式熔断（不缓冲 Flux）

**入口**：`StreamingChatService.streamChat()`

```java
Flux<String> tokens = chatClient.prompt(question).stream().content()
        .subscribeOn(aiScheduler)          // 线程隔离
        .timeout(Duration.ofSeconds(30))  // 整体超时
        .transform(CircuitBreakerOperator.of(cb))  // ⚠️ 关键：响应式装饰，不缓冲 Flux
        .onErrorResume(t -> fallbackService.fallbackStream(question, t))
        .share();  // 多路复用：Controller 流式 + 异步缓存写回
```

**WHY 不用注解式 `@CircuitBreaker`？**
- 注解式走 Spring AOP，代理层拿到整个 Flux 对象后返回——**它不缓冲 Flux 本身**，但如果 fallback 方法返回 Flux 类型也能工作
- 编程式 `CircuitBreakerOperator.of(cb)` 把熔断下沉到 Flux 的每一次 onNext/onError——**更精确**，且 EventPublisher 监听方便单测 assert
- 流式场景最怕的就是"整个 Flux 缓冲完才吐"，编程式能确保逐 token 透传

### 5.3 独立 AI 线程池 + 背压

**入口**：`AiThreadPoolConfig`

```java
ThreadPoolExecutor executor = new ThreadPoolExecutor(
        CPU * 2, CPU * 4, 60L, TimeUnit.SECONDS,
        new LinkedBlockingQueue<>(500),    // 有界队列（必须！）
        r -> new Thread(r, "ai-worker-" + System.currentTimeMillis()),
        new ThreadPoolExecutor.CallerRunsPolicy()  // 背压：队列满时由提交线程自己跑
);
return Schedulers.fromExecutor(executor);
```

**WHY CallerRunsPolicy？**
- 队列满时**不丢请求**，让 Netty I/O 线程自己执行 AI 调用 → I/O 线程被占住 → 上游 TCP 接收变慢 → 自然形成背压
- 如果用 DiscardPolicy 或 AbortPolicy，高峰期会静默丢掉部分用户请求，线上看不到任何告警

### 5.4 降级兜底三级

**入口**：`FallbackService.fallbackStream()`

```
熔断/超时/模型异常触发
    ↓
1. 先查 Redis L2 缓存 → 命中历史答案，直接给（用户体验 = 正常水平）
    ↓ miss
2. 返回默认兜底话术 "[FALLBACK] 抱歉..."
```

**WHY Redis 兜底不查 Caffeine？**
- Caffeine L1 已经在 Service 层入口挡过了（高频重复问题直接 L1 返回）
- fallback 路径是 L1 miss + 模型也挂了的情况 → 查 L2 Redis 是最后一道防线
- 如果 Redis 也不可用，CacheService.getCachedAnswer 自动降级返回 empty，兜底到默认话术

---

## 6. 进阶方向（生产化考量）

| 方向 | 当前状态 | 生产化需要 |
|---|---|---|
| **RAG 向量检索** | ✅ **已实现** | pgvector profile 切换持久化存储；当前 Spring AI 1.1.0 无 QuestionAnswerAdvisor，手动 RagService 实现（参考 `springai-demo/RagService`） |
| **多模型热切换** | ❌ 单模型 | 不同熔断对应不同备用模型（DeepSeek → 通义千问 → 兜底），或按用户路由 |
| **限流** | ❌ 未实现 | Redis Lua 脚本限流（用户/IP/接口维度），配合 Spring Cloud Gateway 全局限流 |
| **分布式锁** | ❌ 未实现 | 相同问题并发去重（flagger 模式），多个请求同一问题只调一次模型 |
| **持久化对话** | ❌ 无 | Redis 存历史对话摘要，长对话超出窗口时喂给模型 |
| **链路追踪** | ❌ 未实现 | Micrometer Tracing + Brave，串起 Gateway → Service → AI Model 全链路 |
| **Kubernetes 部署** | ❌ 未实现 | Pod 资源限制（CPU 核数 × 2~4 为线程池大小）+ HPA 指标用 TTFT |
| **成本管控** | ❌ 未实现 | 实时 Token 消耗量预算告警（P95 > X 告警，日用量 > Y 自动降级便宜模型） |
| **RAG 混合检索** | ❌ 仅向量 | 向量检索 + 关键词 BM25 混合检索，提高 FAQ 精确匹配率 |
| **RAG 文档版本管理** | ❌ 无 | VectorStore 按文档版本 tag，支持知识库回滚和灰度 |

---

## 7. 设计要点

### 为什么这么分层？

```
┌─────────────────────────────────────────────┐
│ access/  接入层                              │  SSE 长连接 + 心跳 + 断线感知
│           ↓                                   │  不含业务逻辑
├─────────────────────────────────────────────┤
│ orchestration/  编排治理层                   │  ⚡ 核心：AI 线程池 + 熔断 + 缓存 + 降级
│           ↓                                   │  所有资源边界在这里
├─────────────────────────────────────────────┤
│ rag/  RAG 检索增强                          │  VectorStore + ETL + 语义检索（条件装配）
│           ↓                                   │  VectorStore 不存在时不激活
├─────────────────────────────────────────────┤
│ model/  模型适配层                           │  Spring AI ChatClient 默认配置
│           ↓                                   │  可替换底层模型
├─────────────────────────────────────────────┤
│ observability/  可观测性                     │  Micrometer Metrics
└─────────────────────────────────────────────┘
```

**关键决策**：
1. **Controller 不含业务**：熔断/降级/缓存/RAG 都在 Service 层——Controller 只做接入层的事。这样 Service 可以被单元测试直接验证，不需要 HTTP 上下文
2. **CircuitBreaker 编程式而非注解式**：流式场景下注解 AOP 有缓冲风险，编程式更可控
3. **独立 AI 线程池 + CallerRunsPolicy**：AI 调用是 IO 密集型，需要弹性扩容；背压策略是资源治理的关键，不是可选的优化
4. **RAG 可选装配**：RagService 用 `@ConditionalOnBean(VectorStore.class)` 激活——没有 EmbeddingModel → 没有 VectorStore → 没有 RagService → StreamingChatService 降级为纯对话，开发环境零外部依赖也能跑通
5. **RAG 检索跑在 aiScheduler**：VectorStore.similaritySearch() 是同步阻塞调用，放到 AI 线程池上执行，不阻塞 Netty 事件循环
6. **share() 多路复用**：一次模型调用同时满足 Controller 流式输出 + 异步缓存写回，零额外 Token 消耗
7. **fallback 结果带 [FALLBACK] 前缀**：简单但有效的标记，缓存写回时自动过滤掉兜底结果，避免污染历史答案

### RAG 集成要点

```
StreamingChatService.streamChat() 执行链路（RAG 激活时）：

  question
    ↓
  L1 Caffeine 命中? ─── YES ───→ Flux.just(cached)
    ↓ NO
  Mono.fromCallable(RagService.buildRagMessages)    ← 同步 VectorStore.similaritySearch()
    .subscribeOn(aiScheduler)                         ← 跑在 AI 线程池
    ↓
  chatClient.prompt(new Prompt(messages))            ← 带资料上下文
    .stream().content()
    .subscribeOn(aiScheduler)                         ← HTTP 请求也在 AI 线程池
    .timeout(30s)
    .transform(CircuitBreakerOperator.of(cb))
    .onErrorResume(fallback)
    .share()                                          ← 多路复用
    ↓
  Controller SSE 输出 + 异步 writeCache
```

**RAG 链路的两个关键治理点**：
1. **检索也是阻塞 IO**：VectorStore.similaritySearch() 对 SimpleVectorStore 是纯内存（快），对 PgVector 是网络请求（慢）。无论哪种都放到 aiScheduler，不阻塞 Netty
2. **RAG 失败不能影响主链路**：检索异常（PgVector 挂了）时 RagService.search() 返回空列表 → buildRagMessages() 降级为纯对话消息 → 业务继续。这是 RAG 必须"弱耦合"的原因

### 频率结论

- **TTFT（首字延迟）**：P95 ≤ 1.5s，超过 3s 告警
- **熔断阈值**：20 次窗口，10% 失败率（AI 服务相对脆弱，阈值不宜过高）
- **心跳间隔**：15s（Nginx 默认 proxy_read_timeout 60s，15s 留有充足缓冲）
- **RAG topK**：5 条（太少覆盖不全，太多上下文装不下 + 检索噪声）
- **RAG 相似度阈值**：0.6（适中，避免太严召回不足或太松噪声过多）
- **缓存 TTL**：L1 5min、L2 1h（L2 更长但需要网络访问）
- **线程池大小**：核心 = CPU × 2，最大 = CPU × 4，队列 500（IO 密集型标准配置）
