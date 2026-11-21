# RCAgent 面试复盘与现场 Demo 手册

> 还没读过源码？先花 5 分钟看 [零黑话大白话导读](onboarding-plain-guide.md) 再回来背本页 Q&A。三轮源码复核：[核心链路](interview/01-system-and-decisions.md) · [实现与实测边界](interview/02-boundaries-and-evidence.md) · [故障与 Git 案例](interview/03-failures-and-interview.md)。本文按 `a9ec9f9` 核对实现；旧稿的吞吐、缓存耗时、5 场景 DeepSeek 成绩及测试计数均为历史记录，未在该提交重测。

## 1. 一分钟项目定位

RCAgent 是一个**基于确定性围栏的运维多信号诊断原型**：
- **数据面**：把日志、指标和 Span 通过 HTTP/OTLP + Kafka 汇聚到 ClickHouse，配合 Prometheus/Alertmanager 接入告警。
- **控制面**：PostgreSQL 管任务事实与租约，自研 ReAct 运行时在轮次、字符预算、权限与审批边界内调用 LangChain4j（DeepSeek）做调查与证据综合。
- **核心卖点**：**不让 LLM 拥有生命周期和权限**——过期运行不能发布报告，候选原因须引用本运行账本中的非空观测。需要确认的工具调用默认不执行；开启交互审批后，授权绑定参数指纹且只能消费一次。模拟修复是否生效另由后续观测校验。

## 2. 简历表述（基于实际代码与实测，不虚构指标）

- **统一遥测治理与 ClickHouse 建模**：设计 OTLP -> Kafka -> ClickHouse 异步管道并接入 OTel Collector `:8888` 自监控与 Mock 真实 JVM 指标；实施指标标签数量/长度限制及特定高基数键拦截（写入 `.invalid` 隔离）、Kafka 批消费调优、`logs` 数据跳过索引（severity 用 `set(16)`，message 用 `ngrambf_v1`）、OTLP `body` 正文模式聚合并构建 `metrics_1m` GAUGE 分钟级物化视图（AVG 保留 Raw `FINAL` 防重放偏差）。实测 20s 稳态压测（`batchSize=500`）HTTP `202` 接入 **80,500 行（3,997.6 rows/s）**、Redis Lua 令牌桶拒绝超额 **136 次 `429`**；旧评测在开始和结束时均记录 **0 积压、0 `.invalid` 死信**，不代表整个过程中从未积压。
- **受控 ReAct Agent 运行时与工具体系**：以 PostgreSQL 有界任务队列和 `lease_token` fencing 驱动异步诊断（任务取消同步保护 `replay_safe=false` 进入 `NEEDS_ATTENTION`），提供日志模式聚合、重置感知 `COUNTER` 增量/速率、直方图分位数、等长基线对比等分析工具；实现参数级指纹一次性审批、不可信数据边界隔离、上下文超限折叠旧证据 ID（含 `read_evidence` 有界摘录与折叠）、`RunBudget` 原子批量预留、工具批次超预算/末轮转 `REPORT_ONLY` 及报告 JSON 围栏剥离与单次有界自愈，并通过 `RUN_METRICS` 持久化真实 Token 与分阶段毫秒耗时。基于 5 类 Mock 场景真实接入 DeepSeek 实测（HEAD `ceb4b51`）：**5/5 `PUBLISHED`、4/4 故障根因命中、1/1 健康拒诊、ClickHouse 强引用率 99.07%（106/107）、终态延迟 P50 `19.28s` / P95 `21.35s`、5 场景共消耗 `346,803` Tokens（工具 0 报错）**。
- **Redis 热路径优化与混合检索收敛**：新增 `VolatileReadCache`（20s 易失 TTL + 单机请求合并 + Fail-open 降级）加速服务发现与查询向量缓存（实测 `/api/telemetry/services` 冷→热耗时从 **160.35 ms 降至 6.92–24.92 ms**，稳态压测 Redis 命中 **160 hits / 1 miss**）；落地“关键词 + pgvector”RRF 混合检索与 `embedding_request` 单账本管理（检索模块无向量 Key 时返回 `KEYWORD` / `EMBEDDING_NOT_CONFIGURED`；当前 `ToolDefinitions.effectiveTools` 不向诊断 Agent 开放知识或工作区工具），补齐管理员只读 `/api/telemetry/kafka-health` 与 PG 建单准入（手工队列满返回 429，告警队列满返回 503）。
- **可靠状态推送、模拟恢复闭环与低资源落地**：基于 `AFTER_COMMIT` + Redis Pub/Sub 唤醒 + PostgreSQL 游标补读实现可断线续传 SSE；历史环境启动过含 Mock 的观测栈（3520 MiB 仅为核心服务的内存限额之和，不是全栈实测占用），实测完成 **`POOL_TIMEOUT` 诊断 → `RESTORE_MOCK_OUTPUT`（`APPLIED`） → 默认 5 秒稳定期、60 秒观察窗、20 秒入库宽限后独立重查 `SIMULATED_RECOVERED`（8/8 判据 PASS）→ `/recheck` 复核 PASS** 全链路闭环。

## 3. 面试高频深挖 Q&A

**Q1：为什么不用 LangChain4j `AiServices` 全托管，而要自己写 `DiagnosticRuntime`？**
> 模型只适合做“下一步查什么”的决策，不能持有状态和权限。自研运行时把租约检查、字符/轮次预算、子角色权限交集、中断/重试和报告引用校验掌握在确定性 Java 代码里，LangChain4j 只退化为模型协议适配器。

**Q2：诊断任务还靠 Outbox/Kafka 投递吗？做到了 exactly-once 吗？**
> 不再依赖。建单直接写 PG 的 `QUEUED` 任务行；`PgTaskWorker.poll` 通过 `MyBatisExecutionStore.claimNext` 领取，`TaskMapper.finish` 校验当前 token、状态和租约时限才写完成指针。旧 Worker 不能发布报告，但已发出的模型请求可能已计费，不是端到端 exactly-once。Kafka 仍用于遥测摄取。

**Q3：租约超时或中断后，恢复任务为什么不直接从断点继续执行所有工具？**
> 只读观测查询是幂等安全的，所以检查点只采用最近最多 64 条已完成的只读查询证据（保留原来源信息）；而外部副作用（如写入、触发动作）在网络超时后处于 `UNCERTAIN` 状态，盲目重放可能二次生效或计费，因此宁可丢掉未保存的推理过程，也不继承旧审批或未确认副作用。

**Q4：怎么防止 Agent 乱查全网服务或产生“带引用的幻觉”？**
> 两层防线：第一，初始只允许查目标服务；只有当 `CLICKHOUSE_GET_TRACE` 或拓扑查询真正保存为当前运行证据后，`RunEvidence` 才依据无歧义父子 Span 边或已观测拓扑边把相连服务加入可查列表（最多 20 个；当前查询子窗不扩大，指标基线另读前置等长窗）。第二，`DiagnosticReport` 校验候选原因必须引用本运行真实观测 ID（只引用知识库或子角色摘要会被拒）；当然，有引用只能证明证据真实存在，不证明因果；报告可说明不确定性，没有数值置信度字段。

**Q5：为什么 V18 移除当时的业务外键，告警列表改成应用层关联？**
> 这是针对本项目的生命周期取舍，而不是“外键不好”的教条。告警归档、诊断任务、知识条目与向量各有独立生命周期，物理外键容易在并发清理或跨模块演进时造成级联锁阻塞。去外键后，一致性由应用层短事务 + 行锁 + 触发器（如更新/删除知识自动失效向量）显式维护，例如告警列表用 `IN` 批量装配任务状态。这不是永久禁用 JOIN 或外键：V24 新建的调用账本与 manifest 均有指向任务的外键。

**Q6：向量生成为什么从 Redis 锁改为 PG 请求账本？**
> 早期同时存在 Redis 锁、本地信号量、`knowledge_vector` 租约和 `embedding_request` 表，多账本之间容易因超时导致状态分叉。现在由 `embedding_request` 单独记录执行状态（部分唯一索引保证全局最多 1 个 `RUNNING`）；provider 的本地信号量仍用于限并发。外部模型调用放事务外，发布时在同一个短事务里锁配置行、请求行和知识行校验版本，零行更新就回滚。`EmbeddingService.indexNext/finish` 区分普通 provider 异常（`FAILED`）、线程中断或收尾发现请求已过期（`UNCERTAIN`），不因超时自动重放付费调用。

**Q7：为什么用 RRF 融合关键词和向量，而不是直接把两种分数加权相加？**
> 关键词匹配分与向量余弦相似度的数值分布和尺度完全不同，直接线性加权极难调参且容易受极端值支配。RRF 按各自召回列表的排名计算 `sum(1 / (60 + rank))`，天然尺度无关；当 Embedding 未配置或查询超时（2.5s）时无缝降级为纯关键词检索。

**Q8：Redis Pub/Sub 本身会丢消息，为什么 SSE 事件流还用它？**
> 因为事实源在 PostgreSQL 的 `agent_event` 表。写事务成功后通过 `@TransactionalEventListener(AFTER_COMMIT)` 发一条仅含 `taskId` 的轻量唤醒通知到 Redis（不带正文），SSE 端收到唤醒就按游标从 PG 补读新事件；就算 Redis 通知丢了，还有 10 秒后备轮询和断线重连 `Last-Event-ID` 游标兜底。

**Q9：HTTP 限流令牌桶为什么要在 Lua 里调用 Redis `TIME`？**
> 避免多应用实例本地时钟不一致或发生小幅时钟回拨导致令牌补充错乱。Lua 脚本读取 Redis 服务器 `TIME` 并用 `max(serverNowMs, lastRefillMs)` 钳制倒退，原子完成补充、扣减、按缺额算 `Retry-After` 和动态续期 TTL。

**Q10：为什么模拟修复执行成功了，还要等 80 多秒才做恢复校验？**
> 调用 Mock 控制面返回 `APPLIED` 只代表模拟器接受并应用了预案指令（`revision` 递增），不代表系统真的恢复——例如在 `DOWNSTREAM_SLOW_CASCADE` 故障下如果错选了 `EXPAND_DB_POOL`，控制面仍返回 `APPLIED`，但底层故障并未解除。`VerificationWorker` 故意等过 `5s 稳定期 + 60s 观察窗 + 20s 入库宽限`，再去 ClickHouse 批量重查两个服务的真实请求数、错误率和连接池指标，输出逐项阈值对比（`CriterionResult`），观测充分但判据不通过时为 `NOT_RECOVERED`；样本或覆盖不足时为 `INSUFFICIENT_DATA`，把“动作执行回执”和“观测恢复结论”彻底解耦。

**Q11：你们真正接上 DeepSeek 和真实数据库跑评测时踩过哪些坑？怎么解决的？**
> 历史评测和源码审查发现过以下问题（测试层级不同）：
> 1. **上下文撑爆（`dcb7460`）**：`aggregate_log_patterns` 最初返回约 1.89 万字符，随后几轮查 Trace/指标直接超过 60k 字符限额失败（`AGENT_CONTEXT_LIMIT`）。后来改为按最旧顺序把已落库的工具正文折叠为仅含 `evidenceId` 的占位索引，保留 `read_evidence` 按需翻原文。
> 2. **OTLP 信封拆组 + 批预算误杀（`aa1d2af`）**：发现 SQL 原先对完整 OTLP JSON 信封做正则聚簇，导致同一条报错因时间戳不同被拆成 20 组，改为提取 `body` 正文后 25 条错误收敛为 1 组；同时发现模型剩 1–3 次工具额度时一次发多个工具会被 `AGENT_TOOL_BUDGET` 直接杀单，改为整批拒绝并切换空工具列表的 `REPORT_ONLY` 轮次收尾。
> 3. **真实数据库物理列序错位（`5db388a` / `ceb4b51`）**：静态深度审查揪出 `VerificationMapper.xml` 用 `SELECT *` / `RETURNING *` 映射到 Java `record`，而 `V9`/`V11` 表多了 `deadline_at`、`claim_token` 等中间列（只 Mock Mapper 无法验证实际列序），改为显式列清单并补齐 JDBC 物理列序替身测试，修复后首次端到端跑通 `SIMULATED_RECOVERED` 8/8 判据全 PASS。
> 4. **最终 JSON 围栏与单次失误脆点（`148be76`）**：为报告解析加入单一 Markdown 围栏剥离与预算内至多 1 次 `REPORT_REPAIR_REQUESTED` 纠错（不放宽任何证据引用校验），并在真实评测的 `POOL_TIMEOUT` 用例上现场验证过一次自愈成功。

**Q12：怎么观测和控制 Agent 的 Token 成本与尾延迟？**
> 一是靠硬边界和减噪：用 `aggregate_log_patterns`、指标均值/分位数聚合代替原始全量翻页，配合上下文证据引用折叠避免历史工具正文滚雪球；二是靠真实度量：`DeepSeekDiagnosticModel` 从 LangChain4j `ChatResponse` 提取真实 `tokenUsage` 与 `finishReason`（缺失留空不估算），`DiagnosticRuntime` 用 `System.nanoTime()` 分开统计模型等待与工具执行耗时并写入 `RUN_METRICS` 事件，`eval.mjs` 在首次观察到终态时定格 `elapsedMs` 输出 P50/P95（最终实测 5 场景共 `346,803` Tokens、P50 `19.28s`、P95 `21.35s`）。

**Q13：为什么 `TaskMapper` 的取消（`cancel`）也要检查 `replay_safe`？**
> 当任务进入受控工作区执行过不可幂等写操作（`replay_safe = false`）但还没正常写回结束状态时，如果管理员此时点了“取消”，简单改成 `CANCELLED` 并清掉租约会让界面误以为操作安全终止。`TaskMapper.xml` 的 `cancel` 和 `finish` 对不安全执行优先写 `NEEDS_ATTENTION`（`SIDE_EFFECT_UNCERTAIN`）。不要把这条结论套在 `recover` 上：其 `CASE` 先判 `queue_deadline_at`，同时满足两个条件时会写 `FAILED/QUEUE_TIMEOUT`。

## 4. 现场 Demo 路线（约 5 分钟）

1. **讲定位与架构**：打开 `README.md` 架构图，区分“数据面（ClickHouse）”与“控制面（PG + 租约 + Agent）”。
2. **看真实运行效果（`http://127.0.0.1:8080`）**：
   - 登录工作台，展示 `/logs`、`/metrics`、`/traces` 的服务/指标真实发现与链路瀑布图。
   - 在 `/tasks` 发起一次手动诊断，进入详情页展示 SSE 实时工具调用、证据芯片点击定位和最终结构化报告。
   - （可选）切到 Mock 故障 `DOWNSTREAM_SLOW_CASCADE`（与 `POOL_TIMEOUT` 共享模糊 504 日志，需靠 Trace/指标鉴别），演示错选 `EXPAND_DB_POOL` 返回 `APPLIED` 但独立观察窗判定 `NOT_RECOVERED`，再执行正确预案 `ISOLATE_SLOW_DOWNSTREAM` 验证 `SIMULATED_RECOVERED`。
3. **带看 3 个核心源码文件**：`TaskExecution.java`（租约 fencing）、`DiagnosticRuntime.java`（有界 ReAct + 审批）、`HybridKnowledgeSearch.java`（RRF 与降级）。

## 5. 验证边界汇总表（集中记录，不散落正文）

| 维度 | 已有验证记录 | 尚未验证 / 需人工验收 |
|---|---|---|
| **单元测试与静态检查** | 旧版手册记录 **646 项离线测试通过**（后端 Maven `419` 含 `MigrationVersionTest` / JDBC 列序 / 多维指标下钻 / 元数据发现隔离 / `NO_ANOMALY_OBSERVED` / 审批拒绝恢复 / 定向预案回归、Mock `23`、前端 `typecheck` / `check:styles` / `40` 文件 `182` 单测 / `build`、部署静态 `5`、Collector Go `6`、评测 `7`、压测 `4`） | 真实生产多节点高并发、PostgreSQL 多连接复杂锁竞争 |
| **本地容器与性能压测** | 历史基线 `ceb4b51` 已验证低资源 Compose + Mock 10 容器全栈运行、Flyway `V1–V18`、`004` ClickHouse 索引/物化视图、`v1-burst`/`v1-steady` 压测与 Redis 冷/热缓存命中、无向量 Key 降级。后续 `FlywayMigrationIT` 覆盖空 PG17 库迁移及校验 V1–V24 | 带存量数据的升级与定向预案端到端联调未在本次核对中重跑；跨机 TLS、长周期磁盘淘汰、真实外部 Embedding 模型索引 |
| **端到端与 AI 效果** | 历史基线 `ceb4b51` 真实 DeepSeek API 跑通 5 场景 Live Eval（5/5 `PUBLISHED`，4/4 故障命中，1/1 健康拒诊，99.07% 强引用，P50 19.28s / P95 21.35s）及 `POOL_TIMEOUT → RESTORE_MOCK_OUTPUT → SIMULATED_RECOVERED` 闭环 | [冻结评测归档](evidence/stage-5/holdout-eval/rule/results.json) 仅为离线规则 36/36（独立 holdout 6 个），单角色/多角色 live 对照均未运行；人工登录浏览器走查与 Linux Docker 28+ 工作区隔离 |
