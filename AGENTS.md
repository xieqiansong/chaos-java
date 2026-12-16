# AGENTS.md — chaos-java Demo 规范

仓库以「单技术点 Demo」为交付物：一个 Demo = 一个技术点，目标是让人以最少噪音抓住该技术点的关键机制，不做「能跑的小项目 / 微服务骨架 / 业务系统」。综合实战 Demo（`seckill-demo` / `short-link-demo` / `microservice-demo` / `game-leaderboard-demo`）保留但不新增，除非用户明确要求。

参考实现：`cache/localcache-demo`（注释风格、测试形态、README 七段式）。

## 一、包与目录形态

硬约束（所有 Demo）：

- 根包 `lan.chaos.<tech>`，不允许 `lan.chaos.demo.<tech>`；启动类 `<Tech>Application` 放根包下。
- 公共支撑收进 `common/`：`constant/`（topic / key / 端口等，杜绝魔法值）、`config/`、`model/`、`util/`、可选 `trigger/`；样例数据用 `sampleXxx()` 工厂。

按技术点形态选骨架：

- **单进程库 / 组件**：能力即顶层包 `lan.chaos.<tech>.<capability>`，一个 capability 一类知识点、一个场景一个类。`controller` / `service` / `repository` / `dao` / `dto` 不占顶层，收进 `common/` 或 `common/trigger/`（HTTP 端点仅为 curl / Postman 把玩时加，不含知识点）。
- **天然多进程的基础设施**（注册中心、配置中心、MQ broker、分布式事务 server）：按部署 / 角色单元拆模块（Nacos → `provider` / `consumer` / `config`；Seata → `account` / `order` / `storage` + TC），每模块一个 `<Role>Application`，共用根包；此时 `controller` 可占该模块顶层，模块内部仍按能力分包，公共支撑进各模块 `common/`。

## 二、场景代码

- 一个场景一个类，单一职责，命名见名知意（`BasicCacheService`、`OrderProducer`、`DistributedLock`）。
- 自带 `sampleXxx()` 样例数据，调用方无需准备输入。
- 必须可观察：打印 / 返回「输入 → 输出」（日志、JSON、控制台），静默执行视为未完成。
- 注释讲 WHY：该机制解决什么问题、关键 API、生产环境的坑与差异。
- 外部依赖最小化：能用 Caffeine / H2 / EmbeddedKafka / 编译期 MapStruct 就不引真实中间件。

## 三、验证形态（按优先级）

1. **单元测试（及格线）**：每个场景至少一条可断言的 `*Test`，既验证语义又充当可观察输出；无外部依赖直接跑，CI 缺依赖时用 `Assumptions` 跳过。不用 `@Disabled` 整体禁用 + `Thread.sleep` 当入口。
2. **控制台 Runner（可选）**：纯库 / 非 Web 场景可提供 `DemoApp.main()`，用分隔线分节打印。
3. **场景注册表（可选）**：`Scenario { name(); description(); run(); }` 由 Spring 收集，配 `ApplicationRunner` 或测试实现按名 / 一键全跑。

HTTP 控制器不是 Demo 的必要条件——单测 + 控制台输出同样能讲清、跑通、可观察。

## 四、测试工程

| 层级 | 命名 | 生命周期 | 进 `mvn test` |
|---|---|---|---|
| 单元 | `*Test` / `*Tests` | surefire | 是 |
| 集成 | `*IT` | `mvn verify`（failsafe） | 否 |
| 压测 | `*Bench` | `-Pstress` | 否 |

- `mvn test` 必须快、稳定、零外部依赖；依赖真实 / 容器化中间件的用例命名 `*IT`，不伪装成 `*Test`。
- `*Bench` 排除在 surefire 外，产物落 `bench-results/*.md`，不写连接凭证 / 内网地址。
- 既有 `BenchMarkTest` / `*IntegrationTest` 沿用；新增严格用 `*Bench` / `*IT`。
- 框架：JUnit 5 + AssertJ + Mockito（`spring-boot-starter-test` 已含）；纯库用 `junit-jupiter`，不回退 JUnit 4。断言用 AssertJ、Mock 用 Mockito，不用 `System.out` / `Thread.sleep` 充当断言；压测输出吞吐 / P99 等指标。
- 版本（junit-bom、assertj、mockito、testcontainers、surefire、failsafe、jacoco）在平台 parent pom 的 `dependencyManagement` / `pluginManagement` 收口，子模块不写版本号。
- 外部依赖顺序：内存 / 内嵌（H2、EmbeddedKafka、内存 Redis…）> Testcontainers（`verify` 阶段）> 自带 `docker-compose.yml` + CI 用 `Assumptions.assumeTrue` 跳过。敏感连接信息走 `application-local.yml`（已 gitignore），不落库、不打印。
- JaCoCo 覆盖率阈值（默认行覆盖 ≥ 60%，按平台微调）未达标则 `verify` 失败，报告聚合到平台根 `target/site/jacoco/`。
- 各平台维护 `*-common-test`（参考 `microservice/microservice-demo/ms-common/ms-common-test`）：测试基类、`@Container` 助手、嵌入式中间件约定、`sampleXxx()`；test scope，不进运行时。
- CI 分阶段：`mvn -q test`（单测 + 覆盖率）→ `mvn -q verify`（`*IT`）→ `mvn -Pstress test`（按需）。

## 五、README 七段式

1. 一句话定位（学什么、覆盖哪些能力）
2. 技术栈 + 入口类 + 触发方式
3. 快速开始（docker-compose、启动命令、验证命令与预期输出）
4. 场景一览（按频率 / 难度排序，附触发方式与一句话说明）
5. 场景详解（输入输出、关键 API、坑点）
6. 进阶方向（生产化考量与学习路径）
7. 设计要点（为什么这么拆）

完成后把所在平台 `README.md` 的「已完成学习记录」对应状态置 ✅。

## 六、仓库结构

- 目录按技术域：`cache` / `mq` / `distributed` / `microservice` / `persistence` / `ai` / `office` / `engineering` / `crypto` / `showcase` / `java-core` / `jdk-features` / `tools`。
- JDK / SB 版本不进目录名，由模块 pom 属性收口：按 SB 版本挂 `chaos-bom-springboot2/3/4`；无特殊约束挂 SB2（release 8）。字节码有地板的技术（如 `mybatis-plus-jsqlparser` 需 JDK 11+）挂对应 BOM 并设 `release`，同技术两版可并存并说明差异。
- `jdk-features/` 只放主题即版本的模块（`jdk11-base` / `jdk17-base` / `jdk21-base` / `jdk25-base`）；`java-core/` 收 Java 内功。
- 模块名 `<tech>-demo`（去掉 `jdk<version>-` 前缀），一个模块一个技术点；多版本用 `mybatis-plus-jdk8-demo` 这类显式命名。不设 `*-common` 占位模块与 `jdk<version>-tech` 聚合父目录；跨 demo 公共工具沉淀到技术域模块或 `java-core/`。
- 版本与插件统收口在三条 BOM，引入新组件先查 BOM 是否已管理；模块用 `maven.compiler.release`，不写 `source` / `target`。
- 根 `README.md` 只做按技术域的模块树概述，规则与清单全部写在本文件；主题 / 模块 `README.md` 按七段式。
- 综合实战 demo 允许业务分层（controller / service / repository / dto / config），其中每个技术点仍需满足第二节；在平台 `README.md` 单独归为「综合实战（锦上添花，可选）」。
