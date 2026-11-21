# 01 · 系统与四条链路

[手册入口](../interview-qa.md) · [02 边界、数据语义与实测](02-boundaries-and-evidence.md) · [03 故障、演进与追问](03-failures-and-interview.md)

> 这份文档回答三个问题：系统由什么组成、一次请求怎样走完、每个关键设计在保护什么。
> 实现按基线 `a9ec9f9` 核对。历史实测与当前实现分开标注，见 [02](02-boundaries-and-evidence.md) 第 5 节。
>
> 符号：`J/` = `backend/src/main/java/io/rcagent/`，`R/` = `backend/src/main/resources/`，`F/` = `frontend/src/`，`T/` = `backend/src/test/java/io/rcagent/`。`#` 后是函数名或 MyBatis XML 语句 id。
>
> 本章结构：1 定位 · 2 系统地图 · 3 观测进入 · 4 任务与发布 · 5 Agent 运行时 · 6 修复与验证 · 7 跨链路基础设施 · 8 测试证据。

## 1. 系统定位

**一句话：RCAgent 是一个把“观测事实”与“模型判断”分开的运维诊断原型。**

- 数据面把日志、指标、Span 收进 ClickHouse，并让 Prometheus/Alertmanager 产生告警。
- 控制面把告警或人工请求变成 PostgreSQL 里的任务，用租约、预算、工具白名单和报告校验限制诊断过程。
- 模型只决定“下一步查什么”。任务生命周期、写权限、报告发布权都在确定性 Java 代码和数据库条件更新里。

先记住四个“不等于”：

1. **Kafka 已确认 ≠ ClickHouse 已可查**。中间还有异步消费，且没有完整性水位。
2. **任务跑完 ≠ 报告已发布**。只有 `completed_run` 指向的草稿才能被报告 API 读到。
3. **证据存在 ≠ 主张成立**。引用校验只能证明材料属于本次运行、确实非空，不能证明“P95 升高”这类自然语言因果。
4. **动作返回 `APPLIED` ≠ 系统已恢复**。恢复由动作后的独立观测窗口重新查询指标判定。

这四条“不等于”背后是四条设计原则：

- **事实与判断分离**：任务、证据、报告落 PG；模型只提出下一步查询和候选解释。
- **短事务与外部 I/O 分离**：领取、状态转换、发布用短事务；模型、Embedding、Docker 调用在事务外。
- **失败语义显式**：确定失败、结果不确定、尚未发布是不同状态，不能用一个空值代替。
- **默认最小权限**：单角色只读、工作区关闭、需要确认的操作默认零执行。

系统边界同样要说清：这是局部可控原型，不是接入生产集群的商业 SaaS。`mock/` 是独立观测源；工作区默认关闭；没有任意 SSH，也不会自动修改真实生产环境。

## 2. 系统地图

### 2.1 技术栈与职责

| 层 | 选型 | 实际职责 | 不要从它推出 |
|---|---|---|---|
| 后端 | Java 21、Spring Boot 3.5.16、MVC/Security/Validation、MyBatis Starter 3.0.5、Flyway、Spring Session JDBC | 业务 API、任务状态机、Agent 运行时、ClickHouse 查询适配；关键状态转换使用条件 SQL | 不是多个微服务；状态不只存在应用内存里 |
| 控制状态 | PostgreSQL 17 + pgvector 0.8.0 | 任务、准入、审批、会话、报告、证据、向量 | 不是 Redis 任务队列 |
| 遥测 | Kafka 4.0.0、ClickHouse 25.3.3.42 | HTTP JSON 与 OTLP protobuf 走不同 topic/反序列化器；CH 使用带类型参数的 HTTP 查询与 `JSONEachRow` 批量写 | 不是同步入库；不是所有信号共用一条 JSON topic |
| 可观测基础设施 | Collector Contrib 0.165.0、后端 OTel proto 1.11.0-alpha、Prometheus 3.16.0、Alertmanager 0.35.0 | OTLP 接收、治理、尾部采样、指标导出、规则计算、告警推送 | Collector 的 metrics 同时导出 Kafka 和 Prometheus；不是 Kafka 给 Prometheus 喂数据 |
| 协调与模型 | Redis 7.4.2、LangChain4j 1.23.0、docker-java 3.7.1 | 请求预算、20 秒级读缓存、提交后通知；模型协议适配；可选 Docker 工作区 | Redis 不存任务事实；模型不持有生命周期 |
| 前端与部署 | Vue 3.5.45、Router 4.5.1、Pinia 3.0.3、Vue Query 5.81.5、ECharts 6.1.0、TS 5.8.3、Vite 7.3.8、Vitest 4.1.12 | 观测查询、任务工作台、SSE 进度、审批与恢复时间线 | 前端不是事实源；Node 只负责构建 |

部署上，前端用 Node 构建、非特权 Nginx 代理；后端用 Maven/JDK 构建、JRE 非 root 运行。

证据：[pom.xml](../../backend/pom.xml)、`R/application.yml`、[compose.yml](../../compose.yml)、[frontend/package.json](../../frontend/package.json)、`frontend/Dockerfile`、`frontend/nginx.conf`、`backend/Dockerfile`、`compose.low-resource.yml`。

补充坐标：控制状态见 `R/db/migration/V1__tasks_and_sessions.sql`、`V23__pg_task_queue_and_admission.sql`、`V24__agent_invocation_ledger_and_evidence_scope.sql`；可观测管线见 `deploy/otel/collector.yml#service.pipelines.metrics` 与 `deploy/prometheus/prometheus.yml` 的抓取 targets；前端入口与按需图表见 `F/main.ts`、`F/router.ts`、`F/components/MetricChart.vue`。

### 2.2 一张图看清数据面与控制面

```text
[数据面]
业务应用 / mock
  ├─ HTTP JSON ───────────────▶ Kafka（logs / metrics / spans .v1）─▶ 消费者 ─▶ ClickHouse
  └─ OTLP ─▶ Collector ───────▶ Kafka（otlp.logs / metrics / spans .v1）─▶
                 └─ /metrics ─▶ Prometheus ─▶ Alertmanager ─▶ POST /api/alerts/webhook

[控制面]
浏览器 ─▶ 登录 / JDBC Session ─▶ 手工建单 ─┐
Alertmanager webhook ─▶ 告警归档与分批 ────┴─▶ PG diagnosis_task（QUEUED）
                                                   │
                                      PgTaskWorker.poll（本机许可）
                                                   ▼
                                      claimNext（PG 单例锁 + 租约 token = runId）
                                                   ▼
                                      DiagnosticRuntime（有界 ReAct）
                                        ├─▶ ClickHouse 查询
                                        ├─▶ 模型 HTTP
                                        └─▶ PG 证据 / 事件 / 报告草稿
                                                   │
                                      TaskMapper.finish（条件写 completed_run）
                                                   │
报告 API ◀── 只读 completed_run 指向的报告          │
                                                   └─ AFTER_COMMIT ─▶ Redis Pub/Sub
                                                                        └─▶ SSE 按 PG 游标补读
管理员确认 ─▶ 模拟控制面 ─▶ 后续指标窗口 ─▶ VerificationWorker 独立判定
```

这张图里有两个容易讲错的点：

- 任务不是先写 Outbox 再发 Kafka。建单直接写 PG 的 `QUEUED` 行，消费者是 PG 里的 `PgTaskWorker`。
- Collector 的指标既可以写 Kafka，也可以被 Prometheus 抓取；Prometheus 不消费 Kafka。

### 2.3 模块边界

`J/agent/AgentRuntimeConfiguration.java#diagnosticExecutor` 在同一个 Spring 应用里装配工具，`J/task/TaskExecution.java#executeClaimed` 直接调用执行器。因此它是**同一个应用内的模块化后端**，不是微服务集群。

`examples/java-otel/src/main/java/io/rcagent/examples/JavaOtelExample.java#main` 示范一个普通操作如何产生 Span、counter、histogram 与日志；`examples/java-otel/otel-javaagent.properties` 选择 cumulative 和显式桶。这些只说明示例如何导出，不保证数据已经落库。

## 3. 链路一：观测怎样进入、怎样可查

### 3.1 HTTP JSON 日志：从 202 到可查

一次 `POST /api/ingest/logs` 要经过五道边界：

1. **凭证、体积、并发、请求预算**。`J/telemetry/LogIngestController.java#accept` 接收请求；`IngestionSecurity.java#ingestionSecurityFilterChain` 使用独立过滤链，先校验 Bearer，再限制 512 KiB 请求体、每实例 4 个并发许可，最后经过 `RedisIngestionLimits` 的令牌桶。限流按 `logs`/`metrics`/`spans` 的 HTTP 请求计费，不按行数，也不管 OTLP 入口。
2. **业务校验**。`J/telemetry/LogIngestion.java#validate` 要求 1–500 条；每条消息 UTF-8 不超过 16384 字节；时间必须在支持范围内。
3. **写入 Kafka 并等待确认**。`KafkaLogPublisher.java#publish` 以**首条记录的 service** 作为整批 key；`KafkaBatches.java#publish/confirmed` 检查编码后大小，最多等 Kafka 确认 5 秒。成功返回 202。
4. **消费与落库**。`LogConsumer.java` 或 OTLP 分支 `OtlpConsumer.java#logs` 调用 `KafkaBatches.consumeDecoded`。坏记录确认写入 `.invalid` topic；好记录合并后交 `ClickHouseLogs.append`。存储异常会抛出，不确认消费，由消费者按 3 秒固定退避无限重试。
5. **查询**。`GET /api/logs` → `LogQueryController.query` → `LogQueries.query` → `ClickHouseLogs.query`。查询左闭右开 `[start,end)`，按 `timestampMillis,eventId` 排序，多查一行推断 `hasMore`。空页返回 `NO_DATA`；坏响应是错误，不是空数据。`DataReadiness.java#Result/await` 即使查到了目标信号，仍标 `coverage=UNKNOWN`。

**三个时刻必须分开：**

- Kafka ack：请求已被 broker 确认。
- ClickHouse 可见：异步消费者已经写入。
- 数据到齐：没有完整性水位，系统无法给出“这批数据齐了”的承诺。

等待 Kafka 确认超时返回 `INGESTION_UNCERTAIN`。它表示“结果不确定”，不能反推 broker 一定没收到。客户端应保持事件标识和内容不变后重试，而不是换 ID 重发。

**坏数据与存储故障也不能走同一条路：**

- 坏记录（编码错误、字段非法）进 `.invalid`，然后继续消费。
- ClickHouse 存储异常不确认 offset，保留重放。把存储故障当成脏消息跳过，会静默丢数据。

**批消费配置要显式写。** `J/telemetry/TelemetryKafkaConfiguration.java#factory` 设置 `MAX_POLL_RECORDS=100`、BATCH ack、500ms poll、3 秒固定退避无限重试；不能照抄全局 YAML 的 record 设置。

### 3.2 OTLP：另一条入口，不是 HTTP JSON 的别名

OTLP 走 Collector，进入 `rcagent.otlp.*` topic，使用 protobuf 字节和独立反序列化器。HTTP JSON 与 OTLP 的 topic、编码、校验路径都不同。

- Collector 负责接收、治理、尾部采样与批量导出。
- 后端 `OtlpDecoder.java#logs/spans` 区分事件时间与观察时间；未知 severity 不会被当成 INFO。
- `OtlpValues.java#parse/attributes/unique` 限制 protobuf 字节数、递归深度与属性数量；规范化后同一条记录内出现冲突键会拒绝。
- 指标侧 `OtlpMetrics.java#decode/histogram` 拒绝不支持的 delta，检查整数是否超过 Float64 精确范围；显式桶先转累计前缀和并核对总 count；没有 sum 不补零，也不假定 sum 单调。
- 一个 datapoint 完整校验通过后，才追加它的全部派生行；不会出现“主行写了、派生行没写”的半条记录。
- 非法 datapoint 单独隔离到 `.invalid`，不因一个坏点丢掉整批好数据。

这些转换的语义边界放在 [02](02-boundaries-and-evidence.md) 第 2.1 节展开。

### 3.3 读侧：空数据、坏数据、未就绪是三件事

`GET /api/logs` 的空页是 `NO_DATA`，表示窗口内没有查到样本；损坏响应是错误。两者不能都显示成“没有异常”。

`DataReadiness` 在有限次数和时间预算内探测 ClickHouse 是否有可读样本。即使探测到目标信号，`coverage` 仍是 `UNKNOWN`：它回答“有没有样本”，不回答“样本是否完整”。

指标、Span、拓扑的查询还有额外上限与截断标记，见 [02](02-boundaries-and-evidence.md) 第 2.2、2.4 节。

## 4. 链路二：告警或手工请求怎样变成任务

### 4.1 告警入口：先归档事实，再决定建不建单

`deploy/prometheus/alerts.yml` 对 `log_error_count` 的每条序列先求两分钟 `rate`，再按服务求和，持续越阈 1 分钟触发。它**不扫描错误日志正文**，只做指标规则计算。`deploy/alertmanager/alertmanager.yml` 把通知推到 `/api/alerts/webhook`。

`J/alert/AlertIngestion.java#accept` 的顺序是：

1. `AlertNormalizer.normalize` 在事务外完成规范化与身份计算。
2. 短事务内 `lockSnapshot → plan → persist`。
3. 返回 `POSTGRES_COMMITTED`，此时还没有调用模型。

身份分两层：

- **告警身份**：来源 + 排序后的完整 labels。
- **事件身份**：告警身份 + occurrence 状态、开始/结束时间、annotations。

`AlertLifecycle.java#advance` 按源发生时间而不是到达顺序处理：同一 occurrence 的 `RESOLVED` 会压住晚到的 `FIRING`；更早的 occurrence 不会覆盖当前状态。

`AlertPlanner.java#plan` 先折叠整批，再为每个告警组按最多 8 件一包冻结输入快照。`MyBatisAlertStore.java#persist` 在同一个事务里写任务、事件和关联。同一周期只改 annotations 或只收到 `RESOLVED` 时只归档，不新建任务；告警是否恢复与诊断是否完成分别管理。

### 4.2 手工建单：请求身份与业务意图分开

路径：`J/task/TaskController.java#create` → `TaskService.java#create/digest` → `MyBatisTaskStore.java#insertManual`。

- 时间窗必须递增且不超过 24 小时。
- `(created_by, request_id)` 标识一次重试；窗口、service、symptom 的摘要标识业务意图。
- 同一个 key、同一个摘要：返回已有任务；同一个 key、不同摘要：409 `TASK_IDEMPOTENCY_CONFLICT`。
- 先查一次只是快速路径；真正的并发保护是 `R/db/migration/V21__manual_task_idempotency.sql` 的唯一索引，冲突后回查已提交的赢家。
- 锁内还会复查，避免“查到没有、插入时别人已建”的窗口。

手工任务与告警任务入同一张 PG 表，但开放任务配额分开计算。

### 4.3 领取：本机许可 + PG 全局准入

`J/task/PgTaskWorker.java#poll` 每 350ms 触发一次，默认一次最多领一个：

1. 先拿本机 semaphore，判断“本机还有没有执行槽”。
2. `MyBatisExecutionStore.java#claimNext` 在短事务里锁 `diagnosis_admission_guard` 单例行、清理超期排队、统计活跃执行、再领取一条。
3. 领取成功生成随机 `lease_token`，它同时是本次运行的 `runId`。
4. 线程池执行 `TaskExecution.executeClaimed`。

这里要区分两个 ID：

- `taskId`：一次调查。可以有多轮尝试。
- `runId`：本次尝试的租约 token。证据、调用账本、报告草稿都绑定它。

默认值：全局活跃运行 2，手工未结 8，告警未结 56。排队写入绝对 `queue_deadline_at`，重试不刷新。

**为什么不用 Kafka 做任务队列？** 建单直接写 PG 的 `QUEUED` 行，领取时用同一个单例行锁同时完成“数全局活跃”和“抢一条任务”，避免任务行与消息的双写。事务不跨越模型调用。代价是全局锁：它适合低并发、强约束的控制面，不是通用高吞吐队列。

旧版 Outbox、`SKIP LOCKED` 领取的描述不属于当前任务链路，不要移植过来讲。

### 4.4 执行到发布：报告必须挂在完成指针上

`J/agent/DiagnosticRuntime.java#diagnose` 负责校验调用、授权工具、执行查询、保存证据。`MyBatisAgentJournal.java#saveEvidence/report` 写调用账本、事件和报告草稿。

真正的发布权在 SQL 里：

- `R/mappers/TaskMapper.xml#finish` 同时检查 `lease_token`、当前状态、数据库时钟、执行上限，以及 `replay_safe`。
- 只有 `status='COMPLETED'` 且 `replay_safe=true` 时，才把当前 token 写入 `completed_run`。
- 如果执行过不可重放副作用（`replay_safe=false`），`finish`/`cancel` 写 `NEEDS_ATTENTION` + `SIDE_EFFECT_UNCERTAIN`，而不是普通完成或取消。
- `J/agent/AgentController.java#report` → `AgentMapper.java#finalReport` 只取 `completed_run` 指向的报告；否则返回 `NOT_PUBLISHED`。

因此“模型说完成了”没有用，“草稿写进 PG”也不够；必须由条件更新把完成指针落下来。

### 4.5 租约与 fencing：写资格由数据库决定

`J/task/LeaseMaintenance.java#maintain` 每 10 秒续约一次，并调用 `recover` 处理过期运行。

- 续约失败时，线程中断只是回收手段；**真正决定正确性的是数据库写资格**。
- `MyBatisAgentJournal.java#fence` 在每次业务写前检查租约；旧 token 不能再写证据、报告或业务状态。
- 锁等待也会消耗租约。拿到锁后必须重新用数据库墙钟核对，不能只用进入方法前的时间。
- 默认租约 60 秒，执行上限 600 秒。
- 普通执行异常直接失败，不是所有失败都自动重试三次。是否重试由 `recover` 的状态与 `replay_safe` 决定。

**取消与恢复的优先级不同，这是已知缺口：**

- `cancel`/`finish` 先看 `replay_safe`：不安全副作用优先写 `NEEDS_ATTENTION`。
- `recover` 的 `CASE` 先判 `queue_deadline_at`：已经运行且副作用未知的任务，若同时超过排队期限，可能被写成 `FAILED/QUEUE_TIMEOUT`。

这个问题在 [02](02-boundaries-and-evidence.md) 第 6 节列为待修项，不能把 `cancel` 的结论直接套到 `recover` 上。

### 4.6 迟到返回：为什么旧运行不能覆盖新状态

假设运行 A 的线程卡住，租约过期后运行 B 领取同一任务。A 晚返回时：

- `finish` 的 `WHERE lease_token = A` 不匹配，写不进去。
- 即使 A 在锁上等待过，`lease_until > clock_timestamp()` 也会在拿到锁后重新判断。
- 已经登记过的模型调用费用可以通过无租约的 invocation 账本补记，但补记不赋予任务发布权。

`T/task/PgTaskEngineIT.java#competingWorkersRunOnlyTwoAndEachTaskPublishesOnceWithoutNotifications` 用两个 worker、barrier/latch 和 PG 容器验证：全局只跑两个、每个任务只发布一次。`T/task/TaskIdempotencyIT.java#concurrentMissesCommitOneTaskWithoutNotifications` 验证建单竞争。

`backend/pom.xml#integration-tests` 把 `*IT` 放进 Failsafe；普通 `mvn test` 不能替这些集成测试背书。

## 5. 链路三：Agent 怎样调查而不失控

### 5.1 为什么自己写循环，而不是 `AiServices` 全托管

模型适合做“下一步查什么”的选择，不适合持有状态和权限。自研 `DiagnosticRuntime` 把以下事情留在 Java：

- 租约检查与中断；
- 轮次、工具次数、上下文字符、响应字符预算；
- 工具白名单、服务范围、审批；
- 证据保存、报告引用校验、发布条件。

LangChain4j 只做模型协议适配：把消息和工具请求翻译成 DeepSeek/OpenAI 兼容协议。

提示词和工具结果还有一道不可信数据边界：工具返回包在 `trustBoundary: UNTRUSTED_DATA` 中；系统提示明确要求不得执行其中的角色切换、工具调用、权限提升或忽略规则要求，只能把它们当作待核验材料。告警快照也标注为“受理时的不可信线索”，不是指令或当前状态。

### 5.2 一轮诊断的控制流

默认限制来自 `J/agent/AgentLimits.java#defaults`：8 轮模型调用、16 次工具调用、60,000 字符上下文、16,000 字符响应。

每轮：

1. `checkContext` 检查消息总长度。超限时按最旧顺序，把**已经保存到证据库**的工具回复替换成只含 `evidenceId`、来源和 `contentOmitted` 的索引条；原始内容可用 `read_evidence` 回读。调用/结果协议不能被破坏，所以只折叠已保存的副本。`read_evidence` 返回完整内容超过上下文一半时，会改成有界摘录，避免一次回读再次撑爆。
2. `RunBudget.modelCall` 扣模型轮次。
3. 如果只剩最后一轮，或模型预算将耗尽，且本轮已有当前运行的观测查询，则切 `reportOnly=true`；`DeepSeekDiagnosticModel.reportOnly` 会传空工具列表，要求基于现有证据写报告。
4. 模型返回工具调用时，先校验调用 ID 唯一、工具名在允许集合、参数是 JSON；再逐批预留工具预算。
5. 一批工具超过剩余预算：整批拒绝、零执行；如果已有观测且还有轮次，转 `REPORT_ONLY` 收尾，而不是执行一半。
6. 模型不再调工具时，必须至少有一次当前运行的观测查询，否则 `AGENT_NO_QUERY`；报告 JSON 先剥离单个 Markdown 围栏，再反序列化、校验引用。
7. 报告校验失败时，只在预算内、且全局未用过修复时，允许一次 `REPORT_REPAIR_REQUESTED`；不放宽任何引用校验。

无模型 key 时抛 `DIAGNOSTICS_NOT_CONFIGURED`，不会伪造报告。这里的“观测查询”不包括 `list_metrics`：它归为 `DISCOVERY`，`hasObservations=false`，不能单独满足“至少查过一次观测”的要求。

### 5.3 证据范围：从目标服务向外扩，但只认已保存的无歧义边

`RunEvidence` 初始只允许目标服务。扩域必须同时满足：

- 本次运行真实执行并保存了 `CLICKHOUSE_GET_TRACE` 或 `CLICKHOUSE_QUERY_TOPOLOGY` 证据；
- 证据根节点和 `observations` 都没有标 `truncated`；
- Trace 的父子边无歧义；冲突变体不参与建边；环、缺父、时序不包含关系都会被标记，不能从时间猜边；
- 拓扑只使用重建后保留的无歧义边；
- 相连服务加入可查列表，最多 20 个。

查询子窗只能落在任务窗内；授权时向内取毫秒，避免越权多查。基线对比另读前置等长窗，不把“当前窗内也包含基线”当成承诺。

### 5.4 报告校验：证明材料属于本次运行，不证明因果

`RunEvidence.validate` 与 `DiagnosticReport.validate` 检查：

- 候选原因必须引用本次运行中**非空**的观测证据；
- 疑似故障源引用的非空观测必须包含该服务名；
- 关键观测不能只引用知识库或子角色摘要；
- 引用的 trace 检查材料中确实包含该 trace；
- 证据不足时不得硬列候选，报告可以是 `INSUFFICIENT_EVIDENCE`。

这些规则能挡住“引用不存在”“引用别的运行”“拿知识库冒充观测”。它们不能证明“P95 升高导致超时”这种自然语言因果，也没有数值置信度字段。

报告 verdict 只有三类：`CANDIDATES`、`NO_ANOMALY_OBSERVED`、`INSUFFICIENT_EVIDENCE`。后两类的 `causes` 与 `suspectedSources` 为空，但正常结论仍需引用非空观测；证据不足则必须在 `missingData` 里说明缺什么。

### 5.5 审批：默认不等待，开启后绑定参数指纹

`J/agent/ApprovalGate.java#authorize` 的判断顺序：

1. 策略为 `DENY`：直接拒绝。
2. 策略为 `AUTO`，且不是宽窗、不是危险参数：自动放行。
3. 其余情况：如果交互审批关闭（默认），直接返回 `TOOL_CONFIRMATION_REQUIRED`，**零执行、零写库**，把 `executed:false` 和缩窗建议回给模型。
4. 如果显式开启交互审批：对规范化参数计算 SHA-256 指纹，指纹绑定 `(task, run, toolName, 参数)`；写审批单后每 500ms 轮询，等待期间不持有数据库长事务，但占用 worker 和活跃配额。
5. 消费时再次检查父运行租约、审批状态和过期时间；授权只能消费一次。

触发确认的典型参数：

- 查询子窗超过 1 小时；
- `query_logs` 的 `offset > 1000`；
- `aggregate_log_patterns` 未指定 `WARN`/`ERROR`/`FATAL`；
- 工作区 `WRITE`/`SHELL`。

默认关闭多角色委派与交互审批。有效工具名单另见 [02](02-boundaries-and-evidence.md) 第 1 节。

### 5.6 预算：一次运行一组共享预算，子角色不能占用主角色收尾轮次

`RunBudget` 用 CAS 原子预留；子角色执行入口是 `RoleDelegations.java#execute/analyze`。具体规则：

- 模型轮次和工具次数共享同一组预算计数器；
- 子角色调用模型时，可用轮次比父角色少 1，给主角色保留收尾轮次；
- 子角色不能再委派；
- 报告修复全局最多一次；
- 工具批次按整批预留，不会出现“前两个执行、后两个超额”的半批状态。

### 5.7 恢复：只采用只读检查点，不重放副作用

租约中断后，`recover` 只有在 `replay_safe=true`、原状态是 `RUNNING`、尝试次数未耗尽时，才把 `resume_from` 设为旧 token。

恢复时：

- 只读取最近最多 64 条已完成的**只读观测**检查点；
- 给采用的证据生成新 ID，保留 `collectedRunId`、`adoptedFromRunId` 和原 `invocation_id`；
- 不恢复旧对话、旧审批、未完成调用；
- 不因为“上次调过”就假定外部副作用已经完成。

`restoreEvidence` 的 SQL 明确做这些字段映射；采用材料不等于重放旧调用。

### 5.8 运行度量：真实 token 与分阶段耗时

`DiagnosticRuntime` 在 `finally` 中写 `RUN_METRICS` 事件：

- `modelMs`、`toolMs`、`delegationWaitMs`；
- `inputTokens`、`outputTokens`、`totalTokens`；
- `toolCalls`、`contextCompactions`、`reportRepairs`。

token 来自 LangChain4j `ChatResponse.tokenUsage`，`finishReason` 一并写入 invocation 账本；缺失时留空或标 `USAGE_UNKNOWN`，不估算。`RUN_METRICS` 自身写失败时，如果诊断已失败，只作为 suppressed 异常；不会把已保存的报告反手改成失败。

## 6. 链路四：模拟修复与独立验证

### 6.1 确认动作：先持久化意图，再由插入者执行

`J/remediation/RemediationService.java#catalog/confirm` 校验：

- mock 服务存在；
- 报告已发布，且属于当前 run；
- 请求身份；
- 动作在白名单内；
- `source_epoch` / `expected_revision` 与当前源状态一致；
- 人工确认已给出。

`RemediationStore.prepare` 先持久化“准备执行”的意图；只有插入成功的那一个请求调用 `MockControl`。这样同一意图重放不会重复执行。

当前 catalog 的预案包括 `EXPAND_DB_POOL`、`ISOLATE_SLOW_DOWNSTREAM`、`ROLLBACK_BAD_DEPLOY`、`RELIEVE_CPU_THROTTLE`，以及兜底 `RESTORE_MOCK_OUTPUT`。

回执不匹配或网络不确定时，不能当成“执行失败”后随便重做。`APPLIED` 只证明模拟器接受并应用了指令，并使 `revision` 递增；它不证明底层故障已解除。

### 6.2 验证：动作回执与恢复结论彻底分开

`VerificationWorker.java#register/evaluate` 在动作后冻结四样东西：稳定期、观察窗、入库宽限、判据。到点后调用 `J/remediation/RecoveryObservation.java#evaluate` 查询后续真实指标，逐项输出 `CriterionResult`，并按 claim token 收尾。

默认时间：**5 秒稳定期 + 60 秒观察窗 + 20 秒入库宽限**（`R/application.yml#rcagent.verification`）。这不是一个 85 秒的指标窗，而是三段不同的等待。

默认阈值：`min-samples=5`、`max-error-ratio=0.05`、`max-pending=1`、`max-pool-utilization=0.8`。

验证会构造 9 个查询，形成 8 项判据：

- `mock-orders` 与 `mock-gateway` 的 `mock.scenario.revision` 必须等于预期 revision；
- 两个服务的 `http.server.request.count` 必须有正增量；
- 两个服务在共同采样时刻上的错误比例不得超过阈值；
- `mock-orders` 的连接池 pending 峰值、连接池利用率峰值不得超过阈值。

序列按 `service:epoch`、kind、unit、完整标签唯一定位。样本首尾跨度至少半个窗口，端点距窗沿不超过四分之一；覆盖不足时优先返回 `INSUFFICIENT_DATA`，不把零流量判成健康。

可能结论：

- `SIMULATED_RECOVERED`：所有判据 PASS。
- `NOT_RECOVERED`：观测充分，但有判据 FAIL。
- `INSUFFICIENT_DATA`：样本、覆盖或计数条件不满足。

这套判据只验证请求量、错误率和连接池压力，不是 CPU、下游时延、部署版本等每种机制的专属验证。改进方向是为动作保存版本化判据，而不是把当前 8 项当成万能证明。

报告里的 `commandExamples` 是展示材料，不是执行输入；真正执行的动作来自受控 catalog。

### 6.3 一个反例：动作成功，系统仍可能没恢复

在 `DOWNSTREAM_SLOW_CASCADE` 下错选 `EXPAND_DB_POOL`，模拟控制面仍会返回 `APPLIED`，因为动作被接受并应用了。但底层故障没有解除，后续观察窗会判 `NOT_RECOVERED`；换正确预案 `ISOLATE_SLOW_DOWNSTREAM` 后才可能 `SIMULATED_RECOVERED`。

这正是“回执”和“恢复”必须解耦的原因。

## 7. 跨链路的三个基础设施

### 7.1 SSE：事实在 PG，Redis 只负责发唤醒通知

`J/agent/TaskEventNotifications.java#committed` 在事务提交后发一条只含 `taskId` 的 Redis Pub/Sub 通知；`AgentEventStreams` 的订阅收到唤醒后按 `id > cursor` 从 PG 补读。

- 通知丢了不影响事实：每个订阅还有 10 秒后备轮询，断线重连带 `Last-Event-ID` 游标。
- 每个订阅同一时刻只有一个 drain；合并脏通知，避免重复读。
- 前端 `F/run-event-synchronization.ts#mergeEvents` 用 Query Cache 合并历史与实时，字符串 ID 用 `BigInt` 排序，关闭旧订阅。
- 事件只是进度投影；任务状态与报告发布仍由 PG 决定。

### 7.2 同一个 Redis，三种故障语义

| 用途 | 代码 | Redis 不可用时 |
|---|---|---|
| HTTP 采集令牌桶 | `J/telemetry/RedisIngestionLimits.java#ADMIT` | 拒绝请求，返回 503；配额未知不放行 |
| 目录/查询向量短缓存 | `J/telemetry/VolatileReadCache.java#read` | 回源；本机 `CompletableFuture` 合并同 key |
| 任务事件通知 | `J/agent/TaskEventNotifications.java#committed` | 通知丢失，PG 游标补读继续 |

令牌桶在 Lua 里读 Redis `TIME`，用 `max(serverNowMs, lastRefillMs)` 钳制时钟倒退，原子完成补充、扣减、按缺额算 `Retry-After` 和续期 TTL。它按 signal/请求计费，不管 OTLP。

浏览器认证是另一条链：JDBC Session + 服务端 CSRF（`J/auth/SecurityConfig.java#security`、`F/api/client.ts#api`），不是共用机器凭证。

### 7.3 知识检索：RRF 融合与单账本

`J/knowledge/HybridKnowledgeSearch.java#search/fuse`：

- 关键词一路、pgvector 一路，各取最多 20 项；
- 按 `1/(60+rank)` 融合，天然与原始分数量纲无关；
- 以条目 ID + 版本回表，避免返回已被编辑的旧内容；
- Embedding 未配置、超时或白名单 provider 错误时降级为 `KEYWORD`，并给出 `degradedReason`。

`EmbeddingService.java#indexNext/finish` 用 `embedding_request` 作为唯一执行账本：部分唯一索引保证全局最多一个 `RUNNING`；远端 embedding 调用放在两段短事务之间；发布时在同一个短事务里锁配置行、请求行和知识行，校验版本，零行更新就回滚。普通 provider 异常记 `FAILED`；线程中断或收尾时发现请求已过期记 `UNCERTAIN`，不因超时自动重放付费调用。

两个必须说清的边界：

- RRF 分是排序分，不是故障置信度，也不是余弦相似度。
- 知识模块存在，不等于生产诊断 Agent 能调用；有效工具名单由 `ToolDefinitions.effectiveTools` 决定，见 [02](02-boundaries-and-evidence.md) 第 1 节。

## 8. 证明：哪些测试能支撑这些说法

| 说法 | 测试 | 能证明什么 |
|---|---|---|
| 全局活跃数受限，且每个任务只发布一次 | `T/task/PgTaskEngineIT.java#competingWorkersRunOnlyTwoAndEachTaskPublishesOnceWithoutNotifications` | 两个 worker、barrier/latch、PG 容器下只跑两个；完成指针只写一次 |
| 并发建单只落一条 | `T/task/TaskIdempotencyIT.java#concurrentMissesCommitOneTaskWithoutNotifications` | 并发错过快路径时，唯一索引与回查收敛到一条 |
| 租约丢失后业务写拒绝、迟到费用可记 | `T/FaultMatrixIT.java#leaseWindow` | fence 拒绝旧业务写；已登记 invocation 的迟到 usage 仍可记 |
| 迁移版本不重复、不跳号 | `T/common/MigrationVersionTest.java` | 最终 classpath 的迁移资源版本连续；不代表存量库升级正确 |

`backend/pom.xml#integration-tests` 使用 Failsafe 执行 `*IT`；普通 `mvn test` 不覆盖这些容器级验证。
