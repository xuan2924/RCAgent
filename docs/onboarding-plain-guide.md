# RCAgent 零黑话大白话导读（给还没读过代码的你）

> **状态：早期导读，部分链路已过时。** 文中“任务先写 Outbox 再发 Kafka”以及把恢复验证说成单个 85 秒指标窗的描述已被当前实现取代。请以 [RCAgent 手册](interview-qa.md) 为准；本文仅保留作历史阅读材料。

> **怎么用这份文档**：不用一上来就啃 100 多个文件。先花 **5 分钟**看完第 1–2 章搞懂系统在干嘛；再按第 3 章只打开 **6 个核心源码文件**顺一遍；最后结合 [面试复盘手册](interview-qa.md) 里的真实排雷故事和实测数据，就能做到面试官怎么追问都不慌。

---

## 1. 五分钟搞懂：这个系统到底干了啥？

把它想象成一个**“带严格规矩的 24 小时医院急诊分诊台 + 主治医生助手（AI）”**：

1. **不断有人送体检表和化验单来（数据面）**：
   - 业务服务（和内置的模拟服务 `mock-orders`、`mock-gateway`）每时每刻都在产生三类信号：**日志**（发生了什么报错）、**指标**（CPU、连接池还剩多少、报错率多少）、**调用链 Span**（请求先经过网关再到订单库，每一段花了多少毫秒）。
   - 这些数据先过门口限流保安（Redis 令牌桶），再上传送带（Kafka），最后存进专门查海量流水的大仓库 **ClickHouse**。
   - 同时 Prometheus 每隔几秒算一次错误率，一旦超标就敲警铃（Alertmanager）推给后端。

2. **急诊分诊与派工单（控制面）**：
   - 后端收到警报（或管理员手动点“发起诊断”），在 **PostgreSQL** 里开一张工单（`diagnosis_task`），同时在同一张数据库事务里记一张“待派发小纸条”（`task_outbox`）——这样就算刚开单就断电，后台扫单员也能补发 Kafka，绝不丢单。
   - 诊断工人（`KafkaTaskWorker`）领到工单时，必须先去数据库抢一块**带有效期的电子工牌（`lease_token`）**，隔 10 秒续一次期。以后每写一条证据、保存报告，数据库都会核对“工牌号对不对、过没过期”。哪怕工人断网卡住半小时后突然醒来，旧工牌也早就作废了，写不进任何假数据。

3. **让 DeepSeek 当调查助手，但手脚全由 Java 代码管死（Agent 运行时）**：
   - 真正的执行框架是自研的 `DiagnosticRuntime`（LangChain4j 只负责把问题发给 DeepSeek 并把工具请求翻译回来）。
   - AI 想查日志、指标、调用链或知识库，**不能自己直连数据库**，必须发工具申请，由 Java 代码检查：
     - **服务范围不能越界**：最初只准查报错的服务；只有真查到调用链或拓扑边连着上下游，才顺藤摸瓜解锁上下游服务（最多 20 个）。
     - **预算不能无限烧**：最多跑几轮、调用几次工具、带多少字符进上下文、返回多少字，全都由 `RunBudget` 和上下文折叠逻辑硬卡死。
     - **高危操作必须人工按确认**：比如全量扫无过滤的 `INFO` 日志、翻太深的页、或在隔离沙箱执行写命令/Shell，都会由 `ApprovalGate` 暂停当前分支，生成带参数指纹的审批单等管理员点头。
   - **报告不能靠编**：AI 交上来的诊断报告必须通过服务端校验——“候选原因”里附带的 `evidenceId`，必须是**本次调查亲眼从 ClickHouse 查回来的非空证据**；只拿历史知识库或自己瞎编的 ID 会被当场打回。

4. **修完之后不轻信回执，等 80 多秒再去真查一遍（模拟恢复闭环）**：
   - 管理员对已发布的报告确认“恢复模拟输出（`RESTORE_MOCK_OUTPUT`）”后，哪怕模拟器立刻回执“我恢复正常了（`APPLIED`）”，系统也**不直接宣布故障结束**。
   - `VerificationWorker` 会先等 **5 秒稳定期 + 60 秒观察窗口 + 20 秒入库宽限**（约 85 秒），再去 ClickHouse 把两个服务的真实请求数、报错率、连接池排队数、连接池使用率全部重查一遍，8 项全部达标才算 `SIMULATED_RECOVERED`。

```text
[三信号产生] HTTP / OTLP ─▶ Redis 限流 ─▶ Kafka ─▶ ClickHouse（存日志/指标/调用链）
                               └─▶ Prometheus ─▶ Alertmanager（发现报错飙升）
                                                       │
[控制与诊断] 管理员 / 告警 ─▶ PG 写任务 + Outbox ─▶ Kafka ─▶ Worker 抢工牌（lease_token）
                                                       │
             DiagnosticRuntime（管轮次/预算/审批/上下文折叠） ⇄ DeepSeek（只决定下一步查什么）
                                                       │
             证据落库 + 报告强引用校验 ─(提交后发通知)─▶ Redis Pub/Sub ─▶ 前端 SSE 实时进度
                                                       │
[事后复查] 确认 RESTORE_MOCK_OUTPUT ─▶ 等 ~85 秒 ─▶ 重查 ClickHouse 8项指标 ─▶ 判定是否真恢复
```

---

## 2. 黑话翻译机（面试前把术语全换成大白话）

看源码或现有技术文档时遇到下面这些词，直接按右侧人话理解：

| 常见架构黑话 | 翻译成大白话 | 本项目里对应谁 |
|---|---|---|
| **Outbox 事务发件箱** | 下单和“待发通知”写进**同一个本地数据库事务**，哪怕立刻断网，后台定时扫描器也会把通知补发进 Kafka，保证任务不丢。 | `MyBatisTaskStore` + `OutboxPublisher` |
| **Lease Fencing（租约栅栏）** | 进门干活前先领一块带过期时间的**工牌（`lease_token`）**；以后每次交卷，SQL 都用 `WHERE lease_token = #{token}` 核对，旧工牌一律拒收，防两台机器同时写乱同一单（脑裂）。 | `TaskExecution` + `TaskMapper.xml` + `LeaseMaintenance` |
| **事务外外部 I/O** | 绝对不在开着数据库事务锁时去调 DeepSeek、调 Embedding 或发 Docker 命令——先在短事务里领号/记状态，调完外部接口回来再开新短事务提交结果。 | `MyBatisAgentJournal`、`EmbeddingService`、`RemediationService` |
| **参数 SHA-256 指纹审批** | 人工点头批准“查 A 参数”，AI 偷偷把参数改成 B 也过不了关——因为审批单绑死了 `(任务, 本次工牌, 工具名, 参数Hash)` 且只能消费一次。 | `ApprovalGate` |
| **上下文引用折叠（`contentOmitted`）** | 对话本快写满 6 万字符时，把前面已经存进数据库的旧工具返回正文抽掉，只留一张“证据 ID + 来源”索引条；AI 真需要再看就用 `read_evidence` 翻原文。 | `DiagnosticRuntime.checkContext` |
| **`REPORT_ONLY` 与报告自愈** | 工具预算快耗尽或只剩最后一轮时，收走工具说明书，强制 AI 基于已有证据写总结；要是最终 JSON 带了代码块围栏或引用小错，在预算内再给 1 次纠错机会。 | `DiagnosticRuntime.diagnose` |
| **单账本协调（`embedding_request`）** | 全系统只认 PG 里这一张表当排号总账（部分唯一索引保证全局最多 1 个 `RUNNING`），不再搞“Redis 锁 + 本地信号量 + 租约”三套账打架；外部调用超时显式标 `UNCERTAIN`。 | `EmbeddingService` + `V17/V18` |
| **RRF 混合检索（`k=60`）** | 关键词得分（比如 0~10）和向量相似度（0~1）不是一个量纲，硬相加极难调参；干脆各排各的名次，按 `1/(60+第几名)` 相加。没有向量 Key 时无缝退化成纯关键词检索。 | `HybridKnowledgeSearch` |
| **`AFTER_COMMIT` + Redis 唤醒 + 游标补读** | Redis Pub/Sub 就像“门外敲一下门”，本身只传个 `taskId`（丢了也无所谓），真相全在 PG 的 `agent_event` 表里；前端或 SSE 收到敲门声后拿上次的序号去 PG 拉增量，外加每 10 秒自己翻一次保底。 | `TaskEventNotifications` + `AgentEventStreams` |
| **易失缓存 Fail-open vs 限流 Fail-closed** | **查目录缓存（`VolatileReadCache`）**：Redis 挂了直接回 ClickHouse 查，照样工作（Fail-open）；**入口限流（`RedisIngestionLimits` / `DiagnosticRateLimit`）**：Redis 挂了宁可报 `503` 拒收也不放行，防被打爆（Fail-closed）。 | `VolatileReadCache` vs `RedisIngestionLimits` |

---

## 3. 按真实请求顺序读码（重点吃透 6 个核心类，其他先略过）

不用从头到尾背所有类。按下面 **4 条主线** 打开对应代码，重点看标星（★）的 **6 个核心文件**：

### 主线一：数据怎么收进来、怎么先发现再查询？
1. **HTTP 入口边界**：打开 [BearerBodyBoundary.java](../backend/src/main/java/io/rcagent/common/BearerBodyBoundary.java)。看三件事：Bearer 凭证用常量时间比较并支持 previous token 轮换；`Semaphore` 并发预算满了直接 `429` 让调用方退避；读 body 前先按 `Content-Length` 与 `readNBytes` 卡字节预算。旧基线的 Redis Lua 令牌桶限流（`RedisIngestionLimits`）已随重建移除。
2. **OTLP 采集与指标隔离**：打开 [OtlpMetrics.java](../backend/src/main/java/io/rcagent/telemetry/OtlpMetrics.java) 与 [ClickHouseMetrics.java](../backend/src/main/java/io/rcagent/telemetry/ClickHouseMetrics.java)。看两件事：一是 `MetricIngestion.safeLabels` 挡住 `trace_id`/`user_id` 这类高基数标签把指标表撑爆；二是 `GAUGE` 与 `COUNTER` 严格分开，只有整数分钟、不求平均的 `GAUGE` 才走 `metrics_1m` 分钟汇总视图，求 `AVG` 仍走原始 `FINAL` 防止 Kafka 重放偏权。
3. **热路径防击穿缓存**：打开 [VolatileReadCache.java](../backend/src/main/java/io/rcagent/telemetry/VolatileReadCache.java)（仅 52 行）。看 `pending` 这个 `ConcurrentHashMap<String, CompletableFuture<String>>`：同一个热点目录查询并发打进来时，只放 1 个线程去查 ClickHouse，其余线程等同一个 `Future`（单机请求合并），写入 Redis 20 秒短缓存；Redis 报错直接吞掉日志回源，绝不影响正确性。

### 主线二：任务怎么派发、怎么抢工牌防脑裂？
- ★ **核心文件 1**：[TaskExecution.java](../backend/src/main/java/io/rcagent/task/TaskExecution.java)（84 行）+ [TaskMapper.xml](../backend/src/main/resources/mappers/TaskMapper.xml)
  - `claim`：SQL 条件抢占 `WHERE id=#{id} AND status='QUEUED' AND attempts < #{maxAttempts}`，生成随机 UUID 作为 `lease_token`（也就是这次运行的 `runId`）。
  - `heartbeat` / `renewActive`（[LeaseMaintenance.java](../backend/src/main/java/io/rcagent/task/LeaseMaintenance.java) 每 10 秒调一次）：续不上租约的线程会被精确 `interrupt()`。
  - `finish` & `cancel`（注意看 `TaskMapper.xml:69-86`）：如果这轮跑过**不可重放的外部工作区副作用**（`replay_safe = false`），哪怕用户主动取消，也不能标成普通 `CANCELLED`，必须标成 `NEEDS_ATTENTION`（`SIDE_EFFECT_UNCERTAIN`）提醒人工核对！
  - `completedRun`：只有 `finish` 成功把当前 `token` 写进 `completed_run` 列，外部才能从 `/api/tasks/{id}/report` 读到报告。

### 主线三：DeepSeek 怎么一轮轮查、怎么卡预算和防幻觉？
- ★ **核心文件 2**：[DiagnosticRuntime.java](../backend/src/main/java/io/rcagent/agent/DiagnosticRuntime.java)
  - 第 `53–69` 行：用 `try/finally` 包裹整次 `diagnose`，无论成功或失败（只要租约仍有效），都在收尾发一条紧凑的 `RUN_METRICS` 事件记录本次真实的模型耗时、工具耗时、Input/Output/Total Tokens、折叠次数与自愈次数；如果只是写 `RUN_METRICS` 自身遇到租约到期，不会反手把已经存好的诊断报告弄失败。
  - 第 `141–160` 行：每轮先调用 `checkContext` 检查消息总长度是否超过 `60000` 字符，超了就把早期已入库的旧工具回复折叠成 `contentOmitted` 索引；再调用 `RunBudget.modelCall` 扣模型轮次；如果只剩最后一轮且已有观测证据，自动切 `reportOnly = true`（通过 `DeepSeekDiagnosticModel.reportOnly` 传空工具列表，逼 AI 交最终报告）。
  - 第 `163–187` 行：当模型不再调工具准备交报告时，`extractReportJson` 会先剥掉外层可能多余的 ` ```json ... ``` ` 围栏；如果解析或证据校验报错，只要还有轮次且全局仅允许 `1` 次自愈（`RunBudget.reserveRepair()`），就发 `REPORT_REPAIR_REQUESTED` 并把安全错误码和可用 `evidenceId` 列表回喂给模型修正一次。
  - 第 `189–197` 行：如果 AI 一次请求的多个工具总数超出共享剩余预算，通过 `RunBudget.reserveTools` 原子判定后**整批拒绝、零执行**，并提示切 `REPORT_ONLY` 收尾。
- ★ **核心文件 3**：[RunEvidence.java](../backend/src/main/java/io/rcagent/agent/RunEvidence.java) + [DiagnosticReport.java](../backend/src/main/java/io/rcagent/agent/DiagnosticReport.java)
  - 看 `RunEvidence.saved(...)`（第 `46–101` 行）：只有当 `CLICKHOUSE_GET_TRACE` 或 `CLICKHOUSE_QUERY_TOPOLOGY` 真正保存成证据后，才按无歧义父子 Span 或服务边把上下游服务加入 `investigationServices`（上限 20 个）。
  - 看 `RunEvidence.validate(...)`（第 `129–155` 行）：硬核防幻觉规则——`causes`（候选原因）必须引用**非空 ClickHouse 观测**；`suspectedSources`（疑似故障源）引用的非空观测里必须真正包含那个服务名；`observations` 不能只拿知识库或子角色汇总来充数。
- ★ **核心文件 4**：[ApprovalGate.java](../backend/src/main/java/io/rcagent/agent/ApprovalGate.java)
  - 看第 `47–102` 行：普通小窗口只读工具自动放行（`AUTO`）；但如果策略设为 `CONFIRM`，或参数踩到风险线（如查超 1 小时大窗口、深翻页 `offset > 1000`、`aggregate_log_patterns` 不指定 `WARN`/`ERROR`/`FATAL`、工作区 `WRITE`/`SHELL`），就会对规范化参数算 SHA-256 指纹并在数据库轮询等待审批（不占 DB 事务）。

### 主线四：知识库与“修完怎么验证真好了”？
- ★ **核心文件 5**：[HybridKnowledgeSearch.java](../backend/src/main/java/io/rcagent/knowledge/HybridKnowledgeSearch.java)（103 行）
  - 关键词走 `knowledge.lexicalCandidates`，向量走 `pgvector` 余弦距离；两者分别取 Top20 后在 `fuse(...)` 里按 `1 / (60 + rank)` 合并；一旦发现没配 Embedding Key（或外部接口超时 2.5s），优雅退化成 `mode = KEYWORD` 并标明 `degradedReason = EMBEDDING_NOT_CONFIGURED`。
- ★ **核心文件 6**：[VerificationWorker.java](../backend/src/main/java/io/rcagent/remediation/VerificationWorker.java) + [RecoveryObservation.java](../backend/src/main/java/io/rcagent/remediation/RecoveryObservation.java) + [VerificationMapper.xml](../backend/src/main/resources/mappers/VerificationMapper.xml)
  - 管理员确认 `RESTORE_MOCK_OUTPUT` 拿到回执 `APPLIED` 后，`VerificationWorker.register()` 注册一条延迟到 `changedAt + 5s(稳定) + 60s(观察) + 20s(宽限)` 才开始查的校验任务。
  - 到点后 `RecoveryObservation.evaluate(...)` 批量重查 `mock-orders` 和 `mock-gateway` 的 8 项指标（版本匹配、请求增量、错误率 `<=0.05`、连接池排队 `<=1`、连接池利用率 `<=0.8`），全达标才判 `SIMULATED_RECOVERED`。

> **读码减负提示（可以先跳过不看）**：`frontend/src/components/` 的 UI 组件细节、`OtlpDecoder.java` 的 protobuf 字段拆包、以及 `workspace/WorkspaceSandbox.java` 的 Docker 容器参数封装，面试很少逐行深挖，知道各自职责边界即可。

---

## 4. 真实排雷战绩（为什么敢自信写进简历）

很多原型“单元测全绿，但一接真实大模型和真实数据库就现原形”。本项目先后跑了 5 轮真实 `DeepSeek` 接入 + 真实数据库/容器全链路验证，**实打实抓出并根治了 4 波真问题**：

1. **第 1 轮暴露 `AGENT_CONTEXT_LIMIT`（4 个故障场景全在第 2–3 轮崩溃）**：
   - **真因**：`aggregate_log_patterns` 返还约 1.89 万字符的高噪模板，后面再查 Trace/指标，累加 JSON 超过 `60,000` 字符上限。
   - **修复（`dcb7460`）**：上线按最旧顺序的“已保存证据引用折叠”，保留最新上下文与 `read_evidence` 按需回读能力。
2. **第 2 轮突破第 3 轮，但在第 4–5 轮全军覆没于 `AGENT_TOOL_BUDGET`**：
   - **真因 1**：模型已收集 12–15 条足够破案的证据，剩 1–3 次工具额度时又一次并行发 4 个工具，老代码直接整单失败。**修复（`aa1d2af`）**：整批拒绝超额工具调用后，只要有观测且还有轮次，切到空工具列表的 `REPORT_ONLY` 轮次收口写报告。
   - **真因 2（独立发现）**：`ClickHouseLogs.patterns` 原先直接对整串 OTLP JSON 信封做正则聚类，导致相同错误正文因为事件时间戳/Metadata 不同被拆成 20 条冗余模板（~1.89 万字符）。改为提取 OTLP `body` 正文归一化，25 条重复错误日志瞬间收敛为 **1 组**。
3. **第 3 轮暴露健康对照单次 `AGENT_REPORT_INVALID` 脆点，以及静态深度 Review 挖出 2 个真 PG 必炸 P0**：
   - **P0-01**：`VerificationMapper.xml` 此前用 `SELECT *` / `RETURNING *` 按表物理列序映射 Java `record`，而 `V9`/`V11` 建表多了 `deadline_at`、`claim_token`、`claim_until` 列——单元测试里 Mock 掉了 Mapper 没露馅，真跑 PG 恢复校验直接列错位崩溃！改为显式列清单 + JDBC 物理列序回归测试（`5db388a`、`ceb4b51`）。
   - **P0-02 + P1-10**：任务取消未按 `replay_safe` 分流（可能掩盖工作区未决副作用），以及复核超时没清空旧 `observations` 可能混出上轮 `PASS` 判据。
   - **Agent 防脆与遥测收口（`148be76`、`ceb4b51`）**：增加报告 JSON 代码围栏剥离与有界 1 次纠错（在真环境早期实测中曾现场捞回一次 `POOL_TIMEOUT` 自愈）、`RunBudget` 原子批量预留工具、防跨证据服务嫁接、以及真实的 `TokenUsage` + 毫秒延迟 `RUN_METRICS`。
4. **终版（`ceb4b51`）真实闭环成绩单**：
   - **5 场景 DeepSeek Live Eval**：**5/5 `PUBLISHED`**、故障命中率 **100%（4/4）**、健康拒诊 **100%（1/1）**、ClickHouse 强引用率 **99.07%（106/107）**、终态延迟 **P50 `19.28s` / P95 `21.35s`**、累计消耗 **346,803 Tokens**（`toolErrors = 0`）。
   - **真实故障→修复→复查闭环**：`POOL_TIMEOUT` 诊断发布后执行 `RESTORE_MOCK_OUTPUT`（`APPLIED`），等完默认 85 秒观察窗，自动核验与 `/recheck` 均输出 **`SIMULATED_RECOVERED`（8/8 判据全 `PASS`）**。

---

## 5. 系统边界与刻意取舍（面试坦诚交代，反而加分）

- **这是可控原型，不是上线接生产集群的商业 SaaS**：观测源由独立 `mock/` 生成 5 类合成故障/噪声，不接宿主机、不提供任意 SSH 或自动修改真实生产环境；结论附带 `coverage: UNKNOWN` 与不确定性说明。
- **刻意不改动或延后的部分**：
  - **知识向量生成**：当前未配置外部 Embedding Key，因此实测验证了 `EMBEDDING_NOT_CONFIGURED` 下无缝降级 `KEYWORD` 模式；因无真实向量端点，未改动 `EmbeddingService` 的失败排队细节（记入已知边界，不凭空拍脑袋改状态机）。
  - **ClickHouse `metrics_1m` 与 OTLP `startTime`**：系统依赖不可变事件 ID 重放假设使用 `metrics_1m` 加速 `GAUGE` 分钟极值；暂未为跨重启 `COUNTER` 递增改动 ClickHouse 表结构增加 `startTimeMillis` 列（作为演进取舍保留）。
