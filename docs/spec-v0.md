# 脉策（RCAgent）V0 精简规格

> **定位**：面向日志、指标与调用链的局部可控运维诊断原型。确定性工作流掌管接入、PG 调度、租约、预算与发布；受控 ReAct Agent 默认在单角色只读围栏内负责查询与证据综合。

## 1. 技术栈与职责边界

| 层 | 选型 | 唯一职责 |
|---|---|---|
| 后端 | Java 21 + Spring Boot 3.5 + MyBatis + Flyway | 模块化单体：业务 API、调度状态机、Agent 运行时、ClickHouse 查询适配 |
| 模型协议 | LangChain4j（DeepSeek / OpenAI 兼容） | 仅承担模型与工具协议交互，不持有任务生命周期 |
| 业务库 | PostgreSQL 17 + pgvector | 任务队列、准入护栏、不可变告警输入快照、运行证据/账本/报告、报告准度反馈、工具策略、知识与向量、处突审批、出站事件 |
| 观测库 | ClickHouse（原生 HTTP `JSONEachRow`） | 不可变日志、指标样本与 Span 存储（30 天 TTL，`ReplacingMergeTree`，`logs` 跳表索引 + `metrics_1m` `GAUGE` 分钟物化视图） |
| 消息队列 | Apache Kafka（KRaft 单节点） | 专注遥测数据面：解耦 OTLP 三信号入库（单 datapoint 校验与非法载荷隔离至 `.invalid` 死信主题） |
| 短期协调与会话 | Redis | 会话存储、20s 目录防击穿缓存（Fail-open）、事务提交后 SSE 唤醒；知识热点查询向量改由 Caffeine 本地缓存 |
| 采集与告警 | OTel Collector + Prometheus + Alertmanager | OTLP 尾部采样、错误率规则计算、告警分组与 Webhook 推送 |
| 前端 | Vue 3 + TypeScript + Tailwind v4 + Reka UI + Vue Query + Pinia + ECharts | 观测查询、告警任务工作台、SSE 实时进度、运行时间线与处突审批台 |

## 2. 两条核心链路

```text
[观测数据面]
OTLP ─▶ Collector(尾部采样) ─┬─▶ Kafka ─▶ 批量消费者 ─▶ ClickHouse
                                        └─▶ Prometheus ─▶ Alertmanager ─▶ Webhook

[诊断控制面]
手动幂等受理 / 告警分批快照 ─▶ PG (任务队列 + 准入护栏) ─▶ TaskWorker (LISTEN/NOTIFY + 槽位预占 + 租约 runId)
  ─▶ DiagnosticRuntime (默认单 Agent 只读 ReAct + 零等待风险拒批 + 调用账本)
  ─▶ PG (证据范围 + 草稿 + 条件发布报告) ─(AFTER_COMMIT)─▶ Redis Pub/Sub ─▶ SSE
  ─▶ OPERATOR 发起处突申请 ─▶ APPROVER 双人审批（指纹绑定 / CAS 一次性消费）
  ─▶ ActionDispatcher Webhook（本地 mock-source / 生产 ITSM）
  ─▶ 声明式恢复校验（独立观察窗口 / 追加版本结论）
  ─▶ outbound_event 同事务入队 ─▶ 独立投递器（事务外退避重试 / DEAD 可人工重投）
```

## 3. 核心能力与硬性约束

1. **观测接入与查询**：
   - 遥测只经 OTLP 进入 Collector、再进 Kafka；Collector 以 `bearertokenauth` 校验接入令牌，并限制 OTLP 请求/消息大小与 gRPC 并发流。告警 Webhook 的接入边界由 `BearerBodyBoundary` 校验凭证、并发与字节预算；`202` 表示告警已接收归档，不代表 ClickHouse 立即可查。
   - 指标区分 `GAUGE`（瞬时值，支持均值/极值/最新）与 `COUNTER`（累计计数，仅支持原始值与最新值），支持按 `instance`、成对参数化 `labelKey/labelValue` 及任务窗口内子时间窗下钻，绝不混用不同单位或标签。
   - 调用链与依赖拓扑严格基于已观测到的无歧义父子 Span 构建；尾部采样管道保留 `transform/governance` 与 `batch` 治理，优先保留报错与慢调用，查询结果保留截断与未知覆盖标记。
2. **告警与任务调度**：
   - Alertmanager 负责分组去重，RCAgent 按完整标签归档并在同一接收事务内对新发生周期 `FIRING` 按每组最多 8 条切包，固化 `input_snapshot` / `input_digest`；建任务事务在冷却窗内把新告警以 `LINK_EXISTING` 追加到同组已有诊断任务（不改输入快照与优先级，也不延长冷却窗）；同周期仅改 `annotations`、`RESOLVED` 只归档不建单，告警与诊断完成分离。
   - 任务队列、准入与领取全部收敛至 PostgreSQL：手动 `(created_by, request_id)` 幂等查重先于配额，全局活跃租约 `<= 2`、未结手动 `<= 8`（`429`）/告警 `<= 56`（满额整批回滚 `503`），排队写入绝对 `queue_deadline_at`（超期转 `FAILED/QUEUE_TIMEOUT`，重试不刷新）；领取生成随机 `lease_token` 作为 `runId`，最终报告必须绑定 `completed_run` 才对外可见。
3. **Agent 运行时与任务附件**：
   - 每次诊断由单个受控 ReAct Agent 在任务租约内执行；工具集合是服务端只读白名单（观测/发现工具 + `read_evidence` + `read_attachment` + 历史参考 `search_knowledge`）与 `ToolPolicy` 的 `AUTO`/`DENY` 交集，不扩大白名单。`search_knowledge` 证据类型固定为 `REFERENCE`，不计作遥测观测，也不满足“至少一次真实观测查询”。不存在多角色委派、子执行记录或运行中人工审批轮询。
   - 无状态 `ReadOnlyGuardrail` 在每次工具执行前校验：策略 `DENY` 直接拒绝；单次观测查询窗超过 1h、`query_logs` 的 `offset > 1000`、`aggregate_log_patterns` 未明确指定 `WARN`/`ERROR`/`FATAL` 时返回结构化 `executed: false`、工具名与改写提示，不执行、不写库、不保存证据。工具执行仍须通过当前租约 `active.run()` 校验。
   - 诊断开始时确定性地并行预取日志、指标目录与调用链三类证据包，带工具调用身份保存为本运行证据并计入“至少一次真实观测查询”；同一模型轮次的多个工具调用在虚拟线程上以有界并发执行，结果按 call id 与原始调用顺序配对。模型每次调用均在独立无租约围栏的 `agent_model_invocation` 账本登记与落账（审计不赋予业务写权），`list_metrics` 归类为 `DISCOVERY`（`hasObservations=false`），跨服务扩域仅由本运行已保存且未被截断、无冲突 Span 的无歧义边授予（上限 20 个服务）。
   - 模型调用经应用级单例 Spring `RestClient` 连接池（请求 ≤ 1 MiB、响应 ≤ 256 KiB，连接/读取超时 5s/30s，支持私有 `http://` 网关）。仅连接错误、超时、408/429/5xx 按指数退避重试，语义 4xx 不重试；连续失败达到阈值后按端点熔断，主模型熔断或重试耗尽时切换到配置的备用模型，`agent_model_invocation.model` 记录该次实际应答模型。每次运行有 Token 与估算费用硬上限；达到上限后不再发起模型调用，若触发上限的响应已提交合法报告则照常保存，否则以 `AGENT_TOKEN_BUDGET`/`AGENT_COST_BUDGET` 如实失败。缺失 usage 时按有界上下文与响应估算入账，绝不当作零成本；未配置主模型密钥时诊断明确失败为 `DIAGNOSTICS_NOT_CONFIGURED`，不生成报告。
   - 报告支持 `CANDIDATES`（候选根因）、`NO_ANOMALY_OBSERVED`（所查窗口内非空观测正常）与 `INSUFFICIENT_EVIDENCE`（证据不足）三类严格结论；模型必须通过原生 `submit_report` 工具提交结构化报告，系统不再提取或正则修复自由文本。结构错误以 `AGENT_REPORT_INVALID` 形状返回结构化工具反馈，内容校验失败继续返回 `REPORT_*` 代码，并可在剩余模型/轮次预算内修正；报告引用的每条证据都必须存在且属于本运行（`allMatch`）。上下文超限（默认 60k 字符）按最旧顺序把已入库旧工具正文折叠为 `contentOmitted` 引用（支持 `read_evidence` 有界回读）；工具批次超预算或只剩末轮时切 `REPORT_ONLY` 收口。事件、证据、报告与模型账本均使用以租约令牌和 `RUNNING` 状态为条件的单语句写入，零行即 `LEASE_LOST`；只有本运行已有报告时任务才能进入 `COMPLETED`（不变量 I2）。只引用知识结果的 `CANDIDATES`/`NO_ANOMALY_OBSERVED` 会被证据校验拒绝，`INSUFFICIENT_EVIDENCE` 可引用本运行历史知识说明缺失；尚无观测查询时运行时以 `AGENT_NO_QUERY` 拒绝报告。取消经 Redis 立即中断执行线程，租约中断后的重试开启全新运行、不采用旧查询证据；`RUN_METRICS` 持久化真实 `TokenUsage` 与分阶段毫秒耗时。
   - 已发布报告支持人工准度反馈：`OPERATOR` 在报告页提交“是否准确、实际根因、备注”；反馈与任务和 `run_id` 绑定并记录提交人与时间，同一提交人对同一运行的重复提交覆盖原记录，不修改报告正文。未发布报告提交反馈返回 `REPORT_NOT_PUBLISHED`。
   - 任务附件：用户在任务页上传只读文本附件（`text/*`、JSON、NDJSON，单个 ≤ 1 MiB，同任务文件名唯一）存于 PostgreSQL `task_attachment`；Agent 仅可通过只读工具 `read_attachment` 有界读取（单次 ≤ 8000 字符，返回 `nextOffset`），每次读取保存为本运行证据（来源 `TASK_ATTACHMENT`，不计作遥测观测）。系统不执行任何脚本，不挂载 `docker.sock`。
4. **知识库与混合检索**：
   - 诊断报告不自动入库，需管理员显式确认保存；保存或更新的知识条目由后台 `KnowledgeIndexWorker` 每批最多 64 条自动向量化，不提供手动逐条索引、请求状态或恢复账本（`embedding_request` 仅作为未使用的历史表保留）。向量固定为 `vector(1536)` + HNSW；切换模型或 provider 身份时同事务显式清空旧向量并由 worker 重建，仅修改阈值/开关时平滑迁移配置版本；检索只读当前配置版本，查询期间检测到版本变化即丢弃向量候选，绝不混用空间。
   - 检索采用 pg_trgm 中文关键词（`ILIKE` 子串，标题权重 3、正文/来源各 1）与 pgvector 余弦相似度两路召回，内存 RRF(k=60) 融合；统计使用 SQL `COUNT(*)`，热点查询向量使用 Caffeine 短 TTL 缓存。Embedding 未配置、索引未就绪、供应商失败或 2.5 秒查询超时自动降级为纯关键词检索，响应返回 `mode`、`indexCoverage` 与 `degradedReason`。
5. **处突审批与动作下发**：
   - 预设故障/对照基准覆盖 5 类场景：`POOL_TIMEOUT`、`DOWNSTREAM_SLOW_CASCADE`、`ERROR_SPIKE_BAD_DEPLOY`、`CPU_THROTTLE_PRESSURE` 与 `HEALTHY_NOISE_TRAFFIC`；慢故障类场景输出同症表层日志，需结合调用链与指标下钻鉴别根因。
   - 对已发布报告，`OPERATOR` 发起预定义动作申请（`EXPAND_DB_POOL`、`ISOLATE_SLOW_DOWNSTREAM`、`ROLLBACK_BAD_DEPLOY`、`RELIEVE_CPU_THROTTLE` 或兜底 `RESTORE_MOCK_OUTPUT`），`APPROVER` 核对动作参数的 SHA-256 指纹后审批，审批人不能是申请人。审批是零线程持久化状态机，`APPROVED → CONSUMED` 条件更新保证同一审批只消费一次；`deadline_at` 过期后不能审批或下发（I7）。
   - 审批通过后 `ActionDispatcher` Webhook SPI 在事务外调用一次外部动作接收方：本地指向 `mock-source`，生产可替换为 ITSM。只有携带同一 `requestId` 且状态 `APPLIED` 的回执才记为 `DISPATCHED`；明确拒绝记为 `FAILED`；超时、5xx、回执缺失或不匹配记为 `UNCERTAIN`，不自动重放并保留为可查询终态。回执只代表动作被接收，不代表故障已恢复；核心代码不包含 Mock 服务名。
   - 回执后由声明式恢复校验独立判定：调度行按条件更新领取，校验器在独立观察窗口内按启动时校验的 ClickHouse 聚合阈值规则（`GAUGE` 聚合值、`COUNTER` 重置感知增量）批量重查真实指标，结论为 `SIMULATED_RECOVERED` / `NOT_RECOVERED` / `INSUFFICIENT_DATA`。新增场景只增加规则、不改校验器代码；入库水位落后（`INGESTION_LAGGING`）、缺样本或计数器重置一律不能判为恢复。每次重查向 `recovery_verification` 追加 `(request_id, version)` 版本记录，历史只增不改、可查询；单条坏回执或记录不阻塞其他校验；ClickHouse 查询不包裹事务。
6. **出站可靠回调（Transactional Outbox）**：
   - 诊断结论发布、处突审批状态变化与恢复校验版本追加，都在同一业务事务内写入一条 `outbound_event`：回滚不产生事件，提交恰好产生一条。每个事件携带稳定 `event_id`，自动重试与人工重投都不改变它，接收方据此去重。
   - 独立投递器以条件更新加租约领取到期事件，在任何数据库事务之外调用配置的 Webhook（本地 mock-source，生产 ITSM 或大屏）；暂时失败按确定性指数退避重试，达到尝试上限进入可查询的 `DEAD` 终态，可经 API/界面手动重投并复用同一 `event_id`。
   - Webhook URL 与令牌仅从环境注入的构造器绑定配置读取，日志与事件不包含密钥。未配置端点时事件保持 `PENDING`，业务事务不受影响，也不伪造送达。
