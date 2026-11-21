# 01 · 从请求追到报告

[手册入口](../interview-qa.md) · [实现边界与实验](02-boundaries-and-evidence.md) · [故障与追问](03-failures-and-interview.md)。基线 `a9ec9f9`。下文 `J/` = `backend/src/main/java/io/rcagent/`，`R/` = `backend/src/main/resources/`，`F/` = `frontend/src/`；`#` 后为函数或 XML 语句 id。

## 1. 系统地图：不同介质回答不同问题

| 部分 | 实际依赖与作用 | 证据 |
|---|---|---|
| 后端 | Java 21，Spring Boot 3.5.16，MVC/Security/Validation，MyBatis Starter 3.0.5，Flyway、Spring Session JDBC；关键状态转换用条件 SQL。 | [pom.xml](../../backend/pom.xml)、`R/application.yml`、`R/mappers/TaskMapper.xml#claimNext/finish` |
| 控制状态 | PG 17 + pgvector 0.8.0；任务、审批、会话、报告、向量均在关系库，不是 Redis 队列。 | [compose.yml](../../compose.yml) 的 `postgres.image`；`R/db/migration/V1__tasks_and_sessions.sql`、`V23__pg_task_queue_and_admission.sql`、`V24__agent_invocation_ledger_and_evidence_scope.sql` |
| 遥测 | Kafka 4.0.0；ClickHouse 25.3.3.42；HTTP JSON 与 OTLP protobuf 使用不同 topic/反序列化器。CH 走有类型参数的 HTTP 查询及 `JSONEachRow` 批量写。 | `compose.yml` 的 `kafka/clickhouse`；`J/telemetry/TelemetryKafkaConfiguration.java#otlpTopics/factory`、`ClickHouseLogs.java#append/query` |
| 可观测基础设施 | Collector Contrib 0.165.0，后端 OTel proto 1.11.0-alpha，Prometheus 3.16.0、Alertmanager 0.35.0；Collector 的 metrics 同时导出 Kafka 和 Prometheus，不是 Kafka 给 Prometheus 喂数据。 | `backend/pom.xml`；`deploy/otel/collector.yml#service.pipelines.metrics`；`deploy/prometheus/prometheus.yml` 的抓取 targets；`compose.yml` 的 profiles |
| 协调与模型 | Redis 7.4.2 用于请求预算、短缓存与通知；LangChain4j 1.23.0 做兼容模型协议，Java 自己驱动循环；docker-java 3.7.1 属于工作区模块。 | `J/agent/DeepSeekDiagnosticModel.java#request`、`AgentRuntimeConfiguration.java#diagnosticExecutor`；`J/telemetry/RedisIngestionLimits.java`、`VolatileReadCache.java` |
| 前端与部署 | Vue 3.5.45、Router 4.5.1、Pinia 3.0.3、Vue Query 5.81.5、ECharts 6.1.0、TS 5.8.3、Vite 7.3.8、Vitest 4.1.12。前端 Node 构建、非特权 Nginx 代理；后端 Maven/JDK 构建、JRE 非 root 运行。 | `frontend/package.json`、`F/main.ts`、`F/router.ts`、`F/components/MetricChart.vue` 的按需 `use`；`frontend/Dockerfile`、`frontend/nginx.conf`、`backend/Dockerfile`、`compose.low-resource.yml` |

```text
外部应用 / mock → Collector → Kafka → telemetry/ → ClickHouse
自定义 HTTP JSON ────────────→ Kafka
Collector 指标端点 ← 抓取 ── Prometheus → Alertmanager → alert/ → PG 建单
浏览器 → auth/ → 手工建单 ──────────────────────────────────────→ PG 建单
PG 队列 → task/ Worker → agent/ → ClickHouse 查询、模型 HTTP、PG 证据 / 草稿 / 事件
PG 完成指针 → 报告 API；提交后唤醒 → SSE 游标补读 → 浏览器
管理员确认 → remediation/ → 模拟源 → 后续指标窗口 → 独立验证
```

`J/agent/AgentRuntimeConfiguration.java#diagnosticExecutor` 在同一个 Spring 应用里装配工具，`J/task/TaskExecution.java#executeClaimed` 直接调用执行器。宜称**模块化后端**，不宜说模块都是微服务。`examples/java-otel/src/main/java/io/rcagent/examples/JavaOtelExample.java#main` 示范一个带 Span、counter、histogram 与日志的普通操作；`examples/java-otel/otel-javaagent.properties` 选择 cumulative/显式桶，并没有保证数据已经落库。

## 2. 三条链路：入口、持久化与用户看到的返回值

### A. 一批日志何时才算“成功”？

1. `J/telemetry/LogIngestController.java#accept` 接 `POST /api/ingest/logs`。`IngestionSecurity.java#ingestionSecurityFilterChain` 独立做 Bearer、体积/并发及 Redis 请求预算；`LogIngestion.java#validate` 要求 1–500 条，消息 UTF-8 不超过 16384 字节等。
2. `KafkaLogPublisher.java#publish` 以**首条记录的 service** 为整批 key。`KafkaBatches.java#publish/confirmed` 检查编码大小，最多等 Kafka 确认 5 秒；成功返回 202。等待超时是 `INGESTION_UNCERTAIN`，不能反推 broker 一定没收到。
3. `LogConsumer.java` 或 OTLP 分支 `OtlpConsumer.java#logs` → `KafkaBatches.consumeDecoded`。坏记录确认写 `.invalid`；好记录合并交 `ClickHouseLogs.append`。存储异常抛出，不确认消费。`TelemetryKafkaConfiguration.factory` 显式 BATCH、100 records；不能照抄全局 YAML 的 record 设置。
4. `GET /api/logs` → `LogQueryController.query` → `LogQueries.query` → `ClickHouseLogs.query`。按 `[start,end)`、`timestampMillis,eventId` 排序，多查一行推断 `hasMore`。空页是 `NO_DATA`；坏响应是错误。`DataReadiness.java#Result/await` 在查到目标信号时仍标 `coverage=UNKNOWN`。

**追问：**Kafka ack、ClickHouse 可见、数据到齐是同一个时刻吗？不是。前两者之间有异步消费；第三者没有完整性水位保证。坏数据和存储故障也不能走同一条“跳过”路径。

### B. 一次告警如何成为可见报告？

1. `deploy/prometheus/alerts.yml` 对 `log_error_count` 各序列先求两分钟 `rate` 再按服务求和，持续越阈 1 分钟触发；不是扫描错误日志正文。`deploy/alertmanager/alertmanager.yml` 配 `/api/alerts/webhook`。
2. `J/alert/AlertIngestion.java#accept` 先 normalize，再在短事务 `lockSnapshot → plan → persist`。`AlertNormalizer.java#normalize` 对排序 labels 与来源求告警身份，对 occurrence 状态、起止时间、annotations 等求事件身份。`AlertLifecycle.java#advance` 同一 occurrence 的 resolved 压住晚到 firing；`AlertPlanner.java#plan` 先折叠整批，再按组最多 8 件一包冻结输入。`MyBatisAlertStore.java#persist` 原子写任务、事件、关联；返回 `POSTGRES_COMMITTED` 不等模型。
3. 手工路径 `J/task/TaskController.java#create` → `TaskService.java#create/digest` → `MyBatisTaskStore.java#insertManual`。actor + requestId 标识重试，窗口/service/symptom 摘要辨别意图；同 key 不同参数 409。锁内复查，另有 `R/db/migration/V21__manual_task_idempotency.sql` 唯一索引。任务入同一 PG 表，手工/告警开放任务配额分开。
4. `PgTaskWorker.java#poll` 获取本地许可 → `MyBatisExecutionStore.java#claimNext` 短事务锁准入行、过期处理、数活跃执行、领取 → 线程池 `TaskExecution.executeClaimed`。`taskId` 是调查，`runId` 是本次尝试的 token。不要把旧版 Outbox 或 verification worker 的 `SKIP LOCKED` 移植到这里描述。
5. `J/agent/DiagnosticRuntime.java#diagnose` 校验调用、授权、执行、落证据；`MyBatisAgentJournal.java#saveEvidence/report` 写账本、事件、报告草稿。`R/mappers/TaskMapper.xml#finish` 检查 token、状态、数据库时钟与可重放性才写 `completed_run`；`AgentController.java#report` → `AgentMapper.java#finalReport` 只取完成指针指向的报告，否则 `NOT_PUBLISHED`。

### C. 模拟动作如何得到独立判定？

`J/remediation/RemediationService.java#catalog/confirm` 校验 mock 服务、已发布 run、请求身份、允许动作、epoch/revision 和人工确认。`RemediationStore.prepare` 先持久化意图；只有插入者调用 `MockControl`。不匹配回执、网络不确定不能当成执行失败后随便重做。返回 `APPLIED` 只证明动作回执被接受。

`VerificationWorker.java#register/evaluate` 把动作后的稳定期、观察窗、入库宽限及判据冻结，调 `RecoveryObservation.java#evaluate` 查后续指标并按 claim token 收尾。默认 **5 秒稳定期 + 60 秒观测 + 20 秒宽限**（`R/application.yml#rcagent.verification`），不是一个 85 秒指标窗。验证可返回 `NOT_RECOVERED` 或 `INSUFFICIENT_DATA`；报告里的 `commandExamples` 不是执行输入。

## 3. 面试追问卡：先讲取舍，再讲边界

| 技术点与代码 | 面试官的下一问 | 回答骨架 |
|---|---|---|
| **PG 准入**：`R/mappers/TaskMapper.xml#lockAdmission/claimNext`、`J/task/MyBatisExecutionStore.java#claimNext` | 两台机器同时看到剩一个名额呢？为什么不直接用 Kafka？ | 本地 semaphore 只管“本机能不能接”；PG 单例行把全局计数与领取串起来，免一次任务/消息双写。事务不跨模型调用。默认活跃数 2、手工/告警开放数 8/56；代价是全局锁，不是通用高吞吐队列。 |
| **心跳和 fence**：`J/task/LeaseMaintenance.java#maintain`、`J/agent/MyBatisAgentJournal.java#fence`、`R/mappers/TaskMapper.xml#finish/recover` | A 晚返回还能写吗？为什么拿锁后再读一次？ | 线程中断只是回收手段，数据库写资格才决定正确性。锁等待也消耗租约，拿到锁后复核数据库墙钟。默认 60s 租约、600s 执行上限；普通执行异常直接失败，不是所有失败都重试三次。 |
| **Kafka 重放**：`J/telemetry/KafkaBatches.java#consumeDecoded`、`TelemetryKafkaConfiguration.java#factory`、`deploy/clickhouse/001_logs.sql` | CH 写成功，offset 提交前退出呢？ | 可能重投。日志 `ReplacingMergeTree` + `FINAL` 依赖稳定的 `(service,timestampMillis,eventId)`，不是 eventId 全局唯一、更不是跨 Kafka/CH exactly-once。未知存储故障重试而不是当成脏消息。 |
| **分钟汇总**：`J/telemetry/ClickHouseMetrics.java#selection/queryBatch`、`deploy/clickhouse/004_v1_indexes_and_rollups.sql` | 表中有 `avgState` 为什么不用？历史数据怎样办？ | 真样本 1、9，重送 9 后摄取均值变 19/3。仅整分钟对齐的 GAUGE MIN/MAX/LAST 用可合并状态，LAST 用时间和 ID 定序；AVG 读原表 `FINAL`。epoch 分开历史原始段和新汇总段。最多 10 个查询可用带编号参数的 `UNION ALL` 省往返，不等于计算量降十倍。 |
| **有边界的分析**：`J/telemetry/MetricQueries.java#counterChanges/histogramQuantiles`、`TraceAssembly.java#assemble`、`SignalCorrelation.java#query` | counter 从 100→105→2→7 是多少？同时间窗能否定因？ | 观察增量 12，首尾实际时间作分母；截断/歧义不硬算，缺点非零。直方图先对齐各桶采样时间。Trace 按父指针建边、标冲突/环/缺父，不从时序猜边。traceId 匹配与服务时间上下文强度不同，多次读取不是共同快照。 |
| **自研运行循环**：`J/agent/DeepSeekDiagnosticModel.java#reportOnly`、`DiagnosticRuntime.java#diagnose/checkContext`、`DiagnosticReport.java#validate`、`RunEvidence.java#saved/restored/validate` | 模型没调查就交卷？上下文满了？ | 无 key 不伪造结果；无本轮观测查询抛 `AGENT_NO_QUERY`。保存过的工具回复可替换成证据引用，不破坏 call/result 协议。候选原因要有非空观测；疑似来源和 trace 检查所引材料，证据不足不得列候选。允许预算内至多一次纠正，不能证明自然语言因果。 |
| **共享预算与授权**：`J/agent/RunBudget.java#modelCall/reserveTools/reserveRepair`、`RoleDelegations.java#execute/analyze`、`ApprovalGate.java#authorize/fingerprint` | 子角色耗光所有配额？批准小查询后扩大范围？ | CAS 整批预留，子角色给主角色留收尾空间，不递归委派。授权指纹绑定 task/run/tool/规范化参数，等待不持数据库长事务但占 worker。默认委派和交互审批均关闭；有效工具名单见第 02 章。 |
| **混合检索模块**：`J/knowledge/HybridKnowledgeSearch.java#search/fuse`、`EmbeddingService.java#indexNext/finish`、`R/mappers/EmbeddingMapper.xml#nearest` | 不同分值为何不相加？条目中途被编辑呢？ | 每路最多 20 项，按 `1/(60+rank)` 融合，以条目 ID+版本回表。远端 embedding 在两段短事务之间，发布前核对配置、请求和条目版本。白名单 provider 错误可退关键词；RRF 分不是故障置信度，模块存在也不等于生产 Agent 可用。 |
| **SSE 重放**：`J/agent/TaskEventNotifications.java#committed`、`AgentEventStreams.java#open`、`F/run-event-synchronization.ts#mergeEvents` | Redis 通知丢了、历史响应迟到、ID 超出 JS 安全整数呢？ | 提交后提醒，PG 按 `id>cursor` 补读，10s 兜底；每订阅单 drain、合并脏通知。Query Cache 合并历史与实时，字符串 ID 用 BigInt 排序；关旧订阅。事件是进度投影，不决定发布。 |
| **同一 Redis 三种故障语义**：`J/telemetry/RedisIngestionLimits.java#ADMIT`、`VolatileReadCache.java#read`、`J/agent/TaskEventNotifications.java#committed` | 为什么协调挂了有的请求返回 503、有的继续？ | HTTP 令牌桶靠 Redis TIME/Lua 原子扣减，未知配额拒绝；它按 signal/请求计费，不管 OTLP。短期读缓存不可用回源，本机 CompletableFuture 合并同 key；通知只加速 PG 重读。浏览器另用 JDBC session、服务端 CSRF（`J/auth/SecurityConfig.java#security`、`F/api/client.ts#api`），不是共用机器凭证。 |

**如何证明而不只靠白板？** `T/task/PgTaskEngineIT.java#competingWorkersRunOnlyTwoAndEachTaskPublishesOnceWithoutNotifications`（此处 `T/` 为 `backend/src/test/java/io/rcagent/`）用两 worker、barrier/latch 和 PG 容器查活跃数；`T/task/TaskIdempotencyIT.java#concurrentMissesCommitOneTaskWithoutNotifications` 测建单竞争。`backend/pom.xml#integration-tests` 将 `*IT` 放到 Failsafe；普通 `mvn test` 不能替这些集成测试背书。
