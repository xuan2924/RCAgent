# Phase 1：水平可扩展任务调度、租约单源统一与高并发 SSE 广播

> **目标**：把当前被 `@Max(2)` 和全局咨询锁锁死的“伪分布式调度器”，升级为**本地可低资源运行、集群可线性水平扩容**的真实分布式任务引擎，并同步消除心跳全表扫描、租约超时分裂、Hikari 连接池泄漏和 16 连接 SSE 瓶颈。
> **执行前必读**：先遵循 [README.md](README.md) 的工程纪律（红灯闭环、垂直切片 TDD、双轴自审）。

---

## 一、必读现有文件

- `backend/src/main/java/io/rcagent/task/SchedulingProperties.java`
- `backend/src/main/java/io/rcagent/task/MyBatisExecutionStore.java`
- `backend/src/main/java/io/rcagent/task/TaskWorker.java`
- `backend/src/main/java/io/rcagent/task/TaskExecution.java`
- `backend/src/main/java/io/rcagent/task/LeaseMaintenance.java`
- `backend/src/main/java/io/rcagent/task/RuntimeConfigStore.java`
- `backend/src/main/java/io/rcagent/task/TaskService.java`
- `backend/src/main/java/io/rcagent/task/TaskController.java`
- `backend/src/main/resources/mappers/TaskMapper.xml`
- `backend/src/main/resources/mappers/AgentLeaseMapper.xml`
- `backend/src/main/java/io/rcagent/agent/store/MyBatisAgentJournal.java`
- `backend/src/main/java/io/rcagent/agent/DiagnosticRun.java`
- `backend/src/main/java/io/rcagent/agent/AgentEventStreams.java`
- `backend/src/main/java/io/rcagent/agent/TaskEventNotifications.java`
- `backend/src/main/resources/db/migration/V1__core_schema.sql`
- 现有核心测试：`backend/src/test/java/io/rcagent/task/SkipLockedClaimIT.java`、`backend/src/test/java/io/rcagent/task/TaskWorkerGlobalCapIT.java`、`backend/src/test/java/io/rcagent/task/TaskWorkerIT.java`、`backend/src/test/java/io/rcagent/agent/AgentEventStreamsTest.java`、`backend/src/test/java/io/rcagent/agent/TaskEventNotificationsTest.java`

---

## 二、问题清单与目标架构

### 1. [ARCH] 解耦“本地单节点并发”与“集群扩展上限”，移除全局抢占咨询锁
- **当前缺陷**：
  - `SchedulingProperties` 用 `@Max(2)` 硬编码集群最大并发，无法通过配置提升；
  - `MyBatisExecutionStore.claimBatch` 先拿全局 `pg_advisory_xact_lock(hashtext('diagnosis_claim'))` 再查全集群 `RUNNING` 数量，导致 `FOR UPDATE SKIP LOCKED` 失去无锁并发意义，多副本零吞吐提升；
  - 每次 `task_queued` `pg_notify` 惊群唤醒所有节点撞在同一把全局锁上。
- **目标设计**：
  - 将 `SchedulingProperties` 拆分为清晰的层次化配置（无 `@Max(2)` 硬锁死，改合理安全范围如 `1..64`）：
    - `workerConcurrency`（每节点本地并发度，默认 `4`；`compose.low-resource.yml` 配为 `2` 适配单机笔记本）；
    - `maxActivePerService`（单服务同时诊断并发上限，默认 `1` 或 `2`，防止同一故障服务被多条手动/告警任务重复诊断打爆 LLM 预算，同时不同服务可完全并行）；
    - `maxGlobalActiveRuns`（可选软上限，`0` 表示不限制、纯按节点水平扩容；正数时启用）。
  - **无锁 `SKIP LOCKED` 抢占 SQL**：
    - 当 `maxGlobalActiveRuns == 0`（默认水平扩展模式）时，**完全不拿 `pg_advisory_xact_lock('diagnosis_claim')`**！
    - 用单条 `WITH candidate AS (SELECT id FROM diagnosis_task t WHERE t.status='QUEUED' AND (t.queue_deadline_at IS NULL OR t.queue_deadline_at > clock_timestamp()) AND (SELECT count(*) FROM diagnosis_task r WHERE r.status='RUNNING' AND r.service = t.service AND r.lease_until > clock_timestamp()) < #{maxActivePerService} ORDER BY priority ASC, created_at ASC, id ASC FOR UPDATE SKIP LOCKED LIMIT #{limit}) UPDATE ...` 完成并发无锁抢占。
    - *(注：如需防同服务并发超配的竞态，改为对单个 `service` 名使用细粒度 `pg_try_advisory_xact_lock(hashtext('svc_claim:' || service))`，或用部分唯一索引在 `maxActivePerService == 1` 时由数据库原子兜底，彻底消灭全集群锁！)*
  - 保留 `TaskWorkerGlobalCapIT` 的演进版本，覆盖“单服务并发隔离”和“多 Worker 无锁并发抢占不同服务”。

### 2. [BUG] 修复 `renewActive` 心跳每 10 秒全表扫描 + `recover` 误杀正在运行的任务
- **当前缺陷**：
  - `TaskMapper.xml` 的 `renewActive` 按 `lease_token IN (...)` 查找，但 `V1__core_schema.sql` 无 `lease_token` 索引且查询未加 `AND status = 'RUNNING'`，随历史任务增长必然退化为全表扫描。
  - `TaskMapper.xml` 的 `recover` 对 `RUNNING` 超租约任务错误判断 `queue_deadline_at <= clock_timestamp()`，导致任务排队 9 分钟后正常拿到租约执行，一旦发生临时节点崩溃重试就被误判排队超时而直接失败（`queue_deadline_at` 语义应仅约束 `QUEUED` 等待超时，不应约束已开始执行的重试）。
- **目标设计**：
  - 新增 Flyway `V4` 迁移脚本，建立部分索引：`CREATE INDEX diagnosis_task_running_lease ON diagnosis_task(lease_token) WHERE status = 'RUNNING';`。
  - `renewActive` 的子查询显式加上 `AND status = 'RUNNING'`，确保命中上述部分索引。
  - 修正 `recover` SQL：`queue_deadline_at` 仅用于将滞留 `QUEUED` 的任务标记超时失败；已进入 `RUNNING` 且租约过期的任务恢复判定仅基于 `attempts < maxAttempts` 与 `replay_safe`。

### 3. [BUG] 统一租约超时配置（消灭 `runtime_config` 与 `SchedulingProperties` 分裂）
- **当前缺陷**：
  - `TaskMapper.xml` 读写 `runtime_config` 表中的 `leaseSeconds` / `timeoutSeconds` / `maxAttempts`，但 `RuntimeConfigStore` 在生产代码里没有调用入口（无管理 API），而 `MyBatisAgentJournal` 和 `DiagnosticRun` 每次写围栏却读取 `application.yml` 的静态 `SchedulingProperties.timeoutSeconds()`。两边改任一侧就会产生脑裂。
- **目标设计**：
  - 确立 **`runtime_config`（由 `diagnosis_task.config_version` 钉住）为唯一运行时参数真相**（启动时同步/校准或保留 v1 基线，新增受 `ADMIN` 保护的只读+发布接口 `/api/admin/runtime-config` 或在 `AgentController` 暴露版本发布接口以激活 `RuntimeConfigStore`）。
  - `AgentLeaseMapper.xml` 的 `liveLease` SQL 改为关联 `diagnosis_task.config_version -> runtime_config` 读取被钉住的 `timeoutSeconds`（不再从 Java 层传静态 `scheduling.timeoutSeconds()`），同时 `DiagnosticRun` 与 `MyBatisAgentJournal` 去除对静态 `timeoutSeconds` 的围栏参数依赖。
  - 移除 `LeaseMaintenance` 中未使用的 `SchedulingProperties` 注入。

### 4. [ARCH] 解耦 PG `LISTEN/NOTIFY` 与主 Hikari 连接池，兼容 PgBouncer 与优雅降级
- **当前缺陷**：
  - `TaskWorker` 从仅 10 个连接的主 HikariCP 中永久独占 1 条连接执行 `LISTEN task_queued`，不仅长期占用 10% 数据库连接，还违反连接池生命周期假设；且启动时 `LISTEN` 失败直接抛 `IllegalStateException` 导致进程启动崩溃；在企业 PgBouncer Transaction Pooling / RDS Proxy 下无法工作。
- **目标设计**：
  - 引入可配置唤醒模式 `rcagent.scheduling.wakeup-mode`（`PG_LISTEN` | `REDIS_PUBSUB` | `POLLING`，默认 `REDIS_PUBSUB`，因为项目已经将 Redis 作为必需的跨节点协调组件！）。
  - **推荐主方案**：任务入队事务提交后通过 `@TransactionalEventListener(phase = AFTER_COMMIT)` 向 Redis Pub/Sub 广播 `task_queued` 通知所有 Worker 立刻醒来抢占，并保留低频 PG 轮询（可配默认 2~5s）作为 Redis 瞬断兜底；若启用 `PG_LISTEN` 模式，则使用独立非池化 JDBC `DriverManager` 单连接（不占用主 Hikari 连接池），且连接失败时打 `WARN` 日志自动降级为轮询，**绝不阻塞应用启动**。

### 5. [ARCH] 升级 SSE 作战室广播模型与通知线程解耦
- **当前缺陷**：
  - `AgentEventStreams` 硬编码 `Semaphore(16)` 且使用 16 个平台线程同步阻塞在 DB 查询 + `emitter.send()`，大故障作战室超 16 人打开详情页直接 `429`；且 16 人看同一个任务会触发 16 份重复 PG 查询；`wake()` 是 O(N) 线性遍历。
  - `TaskEventNotifications` 把出站 Redis `convertAndSend` 和入站取消订阅 listener 混用同一个单线程 executor（队列 64），出站抖动会阻塞跨节点任务取消！
- **目标设计**：
  - **单任务单拉取多端扇出（Per-Task Hub Fan-out）**：在 `AgentEventStreams` 内按 `taskId` 维护 `ConcurrentHashMap<UUID, TaskBroadcaster>`，同一个 `taskId` 无论有多少前端观察者（可配置上限如默认 `256`），每个 JVM 仅维护 **1 个虚拟线程 + 1 条 `(xid8, id)` 游标拉取循环**，将拉到的事件批量扇出给该 `taskId` 下的所有订阅者；`wake(taskId)` 降为 O(1) 哈希查找；所有订阅者断开后自动回收 `TaskBroadcaster`。
  - **慢消费者隔离**：单个 `SseEmitter` 发送失败或超时直接摘除该订阅者，绝不阻塞同 `taskId` 的其他观众或主拉取循环。
  - **线程解耦**：`TaskEventNotifications` 拆分为独立的出站发布执行器与入站取消处理执行器（遵循 `guard.sh`，禁止 `Executors.new*ThreadPool`，用虚拟线程或显式 `ThreadPoolExecutor`）。

### 6. [FEAT] 补齐任务列表多维筛选与手动任务时间戳校验
- `TaskController` `GET /api/tasks` 支持按 `service`、`status`、`sourceType` 可选过滤（更新 OpenAPI 契约与前端类型）。
- `TaskService.create` 校验 `windowStart` / `windowEnd` 满足 `TelemetryTime.supported(...)` 与毫秒对齐（或在边界拒绝/规整亚毫秒纳秒位），避免创建成功后执行阶段全链路报错。

---

## 三、推荐垂直切片顺序（逐片红→绿）

1. **Slice 1（Bug 回归）**：新增 `V4` 迁移索引 `diagnosis_task_running_lease` + 修复 `renewActive` 与 `recover` 的队列超时语义 + 补单测/IT（用 `EXPLAIN` 或行为断言验证 `recover` 不再误杀已运行任务）。
2. **Slice 2（租约单源真相）**：改造 `AgentLeaseMapper.xml` 关联 `runtime_config` 钉住的 `timeoutSeconds` + 暴露/接入 `RuntimeConfigStore` 配置发布 Seam + 用 `RuntimeConfigPinningIT` 验证动态发布新 `timeoutSeconds` 后，旧运行按旧版本围栏、新运行按新版本围栏。
3. **Slice 3（无锁水平扩容核心）**：重构 `SchedulingProperties` 与 `MyBatisExecutionStore.claimBatch` 移除 `@Max(2)` 与全局 `diagnosis_claim` 咨询锁 + 加入 `maxActivePerService` 隔离 + 新增多 Worker 并发集成测试（同 JVM 启动 3 个 `TaskWorker` 实例连接同一 PG+Redis 容器，并发投递 9 个多服务任务，断言并行吞吐 > 2、零重复执行、同服务不并发冲突、模拟 Worker 崩溃后租约接管）。
4. **Slice 4（唤醒机制解耦）**：实现 `REDIS_PUBSUB` / 独立非池化 `PG_LISTEN` / `POLLING` 可配唤醒 + 启动降级容错测试（确认主 Hikari 活跃连接在空闲期为 0）。
5. **Slice 5（高并发 SSE 扇出 + 通知解耦）**：重构 `AgentEventStreams` 为 `TaskBroadcaster` 单拉取多扇出 + 拆离 `TaskEventNotifications` 入/出站执行器 + 测试验证 50 并发连接看同一 `taskId` 仅触发 1 路 DB 游标拉取、慢连接断连不影响其他观察者、出站 Redis 阻塞不延迟入站取消。
6. **Slice 6（任务查询筛选与入参校验）**：补齐 `GET /api/tasks` 过滤与时间校验，更新 OpenAPI 契约与前端类型。

---

## 四、验收标准（Completion Criteria — 全部勾选方可进入 Phase 2）

- [x] `SchedulingProperties` 不再存在 `@Max(2)` 硬上限；`compose.low-resource.yml` 仍可显式将单节点并发压低至 2。
- [x] `MyBatisExecutionStore` 默认水平扩展路径完全不调用全局 `pg_advisory_xact_lock('diagnosis_claim')`；多 Worker Testcontainers IT 实证 ≥ 3 个任务并发运行且零重复、同服务并发受 `maxActivePerService` 约束。
- [x] `renewActive` 带 `status = 'RUNNING'` 且存在对应的部分索引 `diagnosis_task_running_lease`；已进入 `RUNNING` 的任务重试不受 `queue_deadline_at` 误杀。
- [x] `AgentLeaseMapper.xml`、`MyBatisAgentJournal`、`DiagnosticRun` 与 `TaskMapper.xml` 均从 `diagnosis_task.config_version -> runtime_config` 读取唯一 `timeoutSeconds`，不再存在 YAML vs DB 分裂。
- [x] 空闲状态下主 HikariCP 不会被 `LISTEN` 永久占死连接；Redis 或 `LISTEN` 不可用时应用可正常启动并降级轮询。
- [x] `AgentEventStreams` 支持 > 16（可配默认 ≥ 64/256）并发观察者，同 `taskId` 多连接共享单路 DB 游标拉取；`TaskEventNotifications` 入站取消不受出站阻塞影响。
- [x] `OpenApiContractTest`、`ArchitectureTest`、`scripts/guard.sh` 及完整 `scripts/verify.sh` 全绿；完成双轴自审并按中文格式提交。
