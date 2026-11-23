# RCAgent 手册：从一条告警到一份可验证的报告

> 这是一份按“先建立心智模型，再深入边界”的顺序组织的手册。它替代原来散落在三份长文里的重复叙述。
>
> 实现按基线 `a9ec9f9` 核对；历史实测都标了旧基线，不代表当前提交重测。

## 怎么读

- **只有 5 分钟**：读第 1、2 节，记住四个“不等于”和四条链路。
- **有 30 分钟**：加读 [01 系统与四条链路](interview/01-system-and-decisions.md)。
- **准备面试**：读 [02 边界、数据语义与实测](interview/02-boundaries-and-evidence.md) 的第 1、2、5、6 节，再读 [03 故障、演进与追问](interview/03-failures-and-interview.md)。
- **现场 Demo**：直接看第 5 节。
- **写简历（实习经历定稿）**：直接看 [06 实习经历成稿](interview/06-internship-resume-ready.md)（整合真实模型 A/B、ClickHouse/Redis 容器实测与故障矩阵）；离线单项实验见 [05 PoC 量化菜单](interview/05-poc-experiment-menu.md)；旧基线历史数字在 [02 第 5.1 节](interview/02-boundaries-and-evidence.md#51-可用的四段简历表述)。

## 1. 一分钟定位

RCAgent 是一个**把观测事实与模型判断分开的运维诊断原型**。

- **数据面**：日志、指标、Span 经 HTTP/OTLP + Kafka 进入 ClickHouse；Prometheus/Alertmanager 负责规则与告警。
- **控制面**：PostgreSQL 管任务、准入、租约、证据、审批与报告；Redis 只做请求预算、短期缓存和提交后通知。
- **Agent**：自研有界 ReAct 运行时，在轮次、字符、工具、服务范围、审批边界内调用 LangChain4j（DeepSeek/OpenAI 兼容协议）。默认单角色只读；多角色委派与交互审批默认关闭。
- **核心不变量**：模型不持有生命周期和权限；过期运行不能发布；候选原因必须引用本次运行的非空观测；工具返回、日志和知识只作不可信材料，不是指令；需要确认的工具默认不执行；审批绑定参数指纹且只能消费一次；模拟动作是否生效由后续观测独立判定。

它**不是**微服务集群、不是接入生产集群的商业 SaaS，也不提供任意 SSH 或自动修改真实环境。`mock/` 是独立观测源，工作区默认关闭。

先记住四个“不等于”：

| 看起来 | 实际 |
|---|---|
| Kafka 已确认 | ClickHouse 未必可查；中间有异步消费，且没有完整性水位 |
| 任务跑完 | 报告未必发布；只有 `completed_run` 指向的草稿可见 |
| 证据非空 | 具体主张未必成立；引用校验不证明自然语言因果 |
| 动作 `APPLIED` | 系统未必恢复；由动作后的独立观察窗重新判定 |

## 2. 五分钟地图

```text
[数据面]
业务应用 / mock ── HTTP JSON ─────────────▶ Kafka ─▶ 消费者 ─▶ ClickHouse
                └─ OTLP ─▶ Collector ─────▶ Kafka
                              └─ /metrics ─▶ Prometheus ─▶ Alertmanager ─▶ webhook

[控制面]
告警 / 手工建单 ─▶ PG diagnosis_task（QUEUED）
                    └─▶ PgTaskWorker.claimNext（全局准入 + lease_token = runId）
                          └─▶ DiagnosticRuntime
                                ├─▶ ClickHouse 查询
                                ├─▶ 模型 HTTP
                                └─▶ PG 证据 / 事件 / 报告草稿
                          └─▶ TaskMapper.finish（条件写 completed_run）
报告 API ◀─ completed_run；AFTER_COMMIT ─▶ Redis 通知 ─▶ SSE 按 PG 游标补读
管理员确认 ─▶ 模拟控制面 ─▶ 5s 稳定 + 60s 观测 + 20s 宽限 ─▶ 独立判定
```

### 2.1 四条链路各一句话

| 链路 | 起点 | 关键机制 | 终点与边界 |
|---|---|---|---|
| 观测进入 | HTTP JSON / OTLP | 限流、Kafka 批量、坏记录 `.invalid`、ClickHouse 批量写 | 202 只代表 Kafka 确认；查询空页是 `NO_DATA`，覆盖仍是 `UNKNOWN` |
| 告警/建单 | Alertmanager webhook / 手工表单 | 不可变告警快照、最多 8 件一包、PG 幂等建单 | 返回 `POSTGRES_COMMITTED`，还没调用模型 |
| 调查/发布 | `PgTaskWorker` 领取 | 本机许可 + PG 单例锁、租约 fencing、有界 ReAct、报告校验 | 只有 `finish` 写下 `completed_run`，报告 API 才可见 |
| 修复/验证 | 管理员确认模拟预案 | 先持久化意图、只有插入者执行、动作后独立观察窗 | `APPLIED` 只是回执；8 项判据决定 `SIMULATED_RECOVERED` / `NOT_RECOVERED` / `INSUFFICIENT_DATA` |

### 2.2 两个最容易被旧稿带错的点

- 任务**不再**走 Outbox + Kafka 派发。建单直接写 PG 的 `QUEUED` 行，`PgTaskWorker` 从 PG 领取。
- 恢复验证不是“等 85 秒看一个指标窗”。它是 **5 秒稳定期 + 60 秒观察窗 + 20 秒入库宽限** 三段等待。

## 3. 八个关键取舍

| 选择 | 为什么 | 代价 / 边界 |
|---|---|---|
| **PG 任务队列与准入** | 建单只写一处；单例行锁同时完成“数全局活跃”和“抢一条任务”，避免任务/消息双写 | 全局锁，不是通用高吞吐队列；默认活跃 2，手工未结 8，告警未结 56 |
| **租约 fencing** | 线程中断只是回收；数据库条件更新才决定谁有写资格 | 锁等待也消耗租约；旧运行不能写业务状态，但可补记已登记调用费用 |
| **自研 ReAct 循环** | 模型只决定下一步查什么；生命周期、预算、权限、发布留在 Java | 主循环职责多，配置在 manifest 与 SDK 各写一遍（见 02 §6） |
| **证据范围与报告校验** | 初始只查目标服务；只有已保存的无歧义 Trace/拓扑边能扩域，最多 20 个服务 | 证明“材料真实且属于本次运行”，不证明因果 |
| **参数指纹审批** | 批准的是精确参数的一次调用，不是“这一类操作” | 默认交互审批关闭：需要确认的操作零执行、零写库返回；开启后等待占 worker |
| **SSE 游标补读** | 事实在 PG；Redis 只发 `taskId` 唤醒，丢了也能补 | 每实例 16 个订阅名额；热门任务可能重复读页 |
| **Redis 三种语义** | 限流 fail-closed、缓存 fail-open、通知 best-effort，各自匹配正确性要求 | 同一个依赖不可用时，不同路径行为不同，不能一句“Redis 挂了”概括 |
| **动作回执与恢复解耦** | `APPLIED` 只证明模拟器接受指令；恢复必须看后续真实指标 | 当前 8 项只覆盖请求量、错误率、连接池压力，不是所有故障机制 |

## 4. 高频追问：先给 30 秒答法

### 4.1 调度与租约

**Q1：为什么不用 LangChain4j `AiServices` 全托管，而要自己写 `DiagnosticRuntime`？**

模型只适合做“下一步查什么”的决策，不能持有状态和权限。租约检查、字符/轮次预算、子角色权限交集、中断/重试、报告引用校验都在确定性 Java 里；LangChain4j 只做模型协议适配。详见 01 §5.1。

**Q2：诊断任务还靠 Outbox/Kafka 投递吗？做到了 exactly-once 吗？**

不再依赖。建单直接写 PG 的 `QUEUED` 行；`PgTaskWorker.poll` 通过 `claimNext` 领取；`TaskMapper.finish` 校验当前 token、状态和租约时限才写完成指针。旧 worker 不能发布报告，但已发出的模型请求可能已计费，不是端到端 exactly-once。Kafka 仍用于遥测摄取。详见 01 §4.3–4.4。

**Q3：租约超时或中断后，为什么不从断点继续执行所有工具？**

只读观测查询是幂等安全的，所以检查点只采用最近最多 64 条已完成的只读查询证据；外部副作用在网络超时后处于 `UNCERTAIN`，盲目重放可能二次生效或计费。宁可丢掉未保存的推理过程，也不继承旧审批或未确认副作用。详见 01 §5.7。

**Q4：怎么防止 Agent 乱查全网服务，或产生“带引用的幻觉”？**

两层防线。第一，初始只允许查目标服务；只有 `CLICKHOUSE_GET_TRACE` 或拓扑查询真正保存为当前运行证据后，`RunEvidence` 才依据无歧义父子 Span 边或已观测拓扑边把相连服务加入可查列表，最多 20 个。第二，`DiagnosticReport` 校验候选原因必须引用本运行真实观测 ID；只引用知识库或子角色摘要会被拒。引用只能证明证据存在，不证明因果。详见 01 §5.3–5.4。

**Q5：为什么 V18 移除当时的业务外键，告警列表改成应用层关联？**

这是针对本项目生命周期的取舍，不是“外键不好”的教条。告警归档、诊断任务、知识条目与向量各有独立生命周期，物理外键容易在并发清理或跨模块演进时造成级联锁阻塞。去外键后，一致性由应用层短事务 + 行锁 + 触发器显式维护，例如更新/删除知识会自动失效向量；这不是永久禁用 JOIN 或外键。V24 新建的调用账本与 manifest 仍有指向任务的外键。详见 02 §6.5 第 ⑪ 项。

**Q6：取消任务为什么也要检查 `replay_safe`？**

当任务进入受控工作区执行过不可幂等写操作（`replay_safe=false`）但还没正常写回结束状态时，如果管理员点“取消”，简单改成 `CANCELLED` 并清租约会让界面误以为操作安全终止。`cancel` 和 `finish` 对不安全执行优先写 `NEEDS_ATTENTION`（`SIDE_EFFECT_UNCERTAIN`）。不要把这条结论套到 `recover`：它的 `CASE` 先判 `queue_deadline_at`。详见 01 §4.5、02 §6.1 第 ① 项。

### 4.2 Agent 运行时

**Q7：怎么观测和控制 Token 成本与尾延迟？**

硬边界加减噪：用日志模式聚合、指标均值/分位数聚合代替原始全量翻页；上下文超限时折叠旧工具正文。真实度量：`DeepSeekDiagnosticModel` 从 `ChatResponse` 提取真实 `tokenUsage` 和 `finishReason`（缺失留空，不估算）；`DiagnosticRuntime` 用 `System.nanoTime()` 分开统计模型等待与工具执行耗时，写入 `RUN_METRICS`。`eval.mjs` 在首次观察到终态时定格 `elapsedMs`，输出 P50/P95。详见 01 §5.8、02 §4.2。

**Q8：上下文满了怎么办？**

`checkContext` 按最旧顺序，把已落库的工具正文替换成只含 `evidenceId`、来源和 `contentOmitted` 的索引；保留最新上下文，并支持 `read_evidence` 按需回读。调用/结果协议不能被破坏，所以只折叠已保存的副本。详见 01 §5.2。

**Q9：工具批次超预算，或只剩最后一轮怎么办？**

`RunBudget.reserveTools` 原子判定整批；超预算就整批拒绝、零执行。如果已有观测且还有轮次，转 `REPORT_ONLY`，传空工具列表收尾；没有观测或没有轮次才失败。报告 JSON 支持单个 Markdown 围栏剥离，以及预算内至多 1 次修复。详见 01 §5.2、5.6。

**Q10：工具审批怎么防止“批准小查询、扩大范围”？**

开启交互审批后，授权指纹绑定 `(task, run, toolName, SHA-256(规范化参数))`，只能消费一次；消费时重新检查父运行租约、审批状态和过期时间。默认审批关闭时，需要确认的操作直接零执行、零写库返回 `executed:false`。详见 01 §5.5。

### 4.3 数据与检索

**Q11：为什么用 RRF 融合关键词和向量，而不是直接把分数加权相加？**

关键词匹配分与向量余弦相似度的数值分布和尺度完全不同，直接线性加权极难调参，也容易受极端值支配。RRF 按各自召回列表的排名计算 `sum(1/(60+rank))`，天然尺度无关；Embedding 未配置或查询超时（2.5 秒）时降级为纯关键词检索。RRF 分不是故障置信度。详见 01 §7.3。

**Q12：向量生成为什么从 Redis 锁改为 PG 请求账本？**

早期同时存在 Redis 锁、本地信号量、`knowledge_vector` 租约和 `embedding_request` 表，多账本容易因超时导致状态分叉。现在由 `embedding_request` 单独记录执行状态（部分唯一索引保证全局最多 1 个 `RUNNING`）；provider 的本地信号量仍用于限并发。外部模型调用放事务外；发布时在同一个短事务里锁配置行、请求行和知识行校验版本，零行更新就回滚。`FAILED`、`UNCERTAIN` 分开，不因超时自动重放付费调用。详见 01 §7.3。

**Q13：Redis Pub/Sub 本身会丢消息，为什么 SSE 事件流还用它？**

事实源在 PostgreSQL 的 `agent_event` 表。写事务成功后通过 `AFTER_COMMIT` 发一条只含 `taskId` 的轻量通知到 Redis，不带正文；SSE 端收到唤醒就按游标从 PG 补读。Redis 通知丢了，还有 10 秒后备轮询和断线重连游标兜底。详见 01 §7.1。

**Q14：HTTP 限流令牌桶为什么要在 Lua 里调用 Redis `TIME`？**

避免多应用实例本地时钟不一致或小幅时钟回拨导致令牌补充错乱。Lua 读取 Redis 服务器 `TIME`，用 `max(serverNowMs,lastRefillMs)` 钳制倒退，原子完成补充、扣减、按缺额算 `Retry-After` 和动态续期 TTL。详见 01 §7.2。

**Q15：Kafka 重放会不会导致 ClickHouse 重复？**

ClickHouse 写成功、offset 提交前退出时，消息可能重投。日志表用 `ReplacingMergeTree`，查询用 `FINAL`，依赖稳定的 `(service,timestampMillis,eventId)` 折叠；这不等于 `eventId` 全局唯一，也不是跨 Kafka/ClickHouse 的端到端 exactly-once。未知存储故障应重试，不是当脏消息跳过。详见 02 §2.3。

**Q16：分钟汇总表里有 `avgState`，为什么 AVG 不用它？**

`avgState` 在 Kafka 重放下按摄取次数加权：真样本 1、9，重送 9 后摄取均值变成 19/3。只有整分钟对齐的 `GAUGE` MIN/MAX/LAST 使用可合并状态；LAST 用时间和 ID 定序；AVG 读原表 `FINAL`。epoch 分开历史原始段和新汇总段。详见 02 §2.2。当前实现见 `deploy/clickhouse/004_v1_indexes_and_rollups.sql`。

**Q17：为什么两处时间取整方向相反？**

告警 occurrence 用 BIGINT 保存纳秒并检查溢出；Agent 授权子窗向内取毫秒，怕越权多查；前端人工导航向外对齐并标 `windowRounded`，怕丢上下文。基线对比另查前置等长窗，不承诺基线在当前窗内。详见 02 §2.5。

**Q18：同一个 Redis 挂了，为什么有的请求 503、有的继续？**

三种语义：HTTP 令牌桶 fail-closed，配额未知就拒绝；短期读缓存 fail-open，回源并合并同 key；任务事件通知 best-effort，丢了靠 PG 游标补读。浏览器认证另用 JDBC Session + 服务端 CSRF，不共用机器凭证。详见 01 §7.2。

### 4.4 证据与评测

**Q19：“证据非空”是否证明“这条具体主张被证实”？**

不。`hasObservations` 只看结果列表是否非空；三个分位数都可能为 `null`，但底层仍有真实桶观测。引用校验能证明材料属于本次运行、不是知识库冒充，不能证明“P95 升高”。改进方向是把主张结构化为指标、序列、统计量、当前/基线值与可计算性，再逐项校验。详见 02 §1.3。

**Q20：冻结数据写成功，是否证明被测后端读到了它？**

不。loader 只装载 `rcagent_eval_*`；应用 `ClickHouseHttp` 固定 `database=rcagent`，且不允许 URL 自带 query。没有代理/表映射时不是同一个库。建议显式配置读库、写试验专属标识、经两个后端各自的查询 API 读回，并核对有效工具与子执行；失败标配置错误，不计模型分。详见 02 §1.2。

**Q21：有 handler、有配置页面，是否模型就能调用？**

不。`effectiveTools` 只放行 `LOGS`、`OBSERVATIONS`、`READ_EVIDENCE`；`DELEGATION` 看开关；其他 handler 为 `false`；最后再按策略过滤。即使策略 `AUTO`、部署打开工作区，当前生产装配也不会向诊断 Agent 放行 `search_knowledge`/`workspace`。现场要分别拿出 handler 实现、生产装配、本 run manifest、实际调用回执。详见 02 §1.1。

**Q22：为什么 `APPLIED` 之后还要等 80 多秒才做恢复校验？**

`APPLIED` 只代表模拟器接受并应用了预案指令，不代表系统真的恢复。例如 `DOWNSTREAM_SLOW_CASCADE` 下错选 `EXPAND_DB_POOL`，控制面仍返回 `APPLIED`，但底层故障并未解除。`VerificationWorker` 等过 5 秒稳定期 + 60 秒观察窗 + 20 秒入库宽限，再批量重查两个服务的请求数、错误率和连接池指标；观测充分但判据不通过是 `NOT_RECOVERED`，样本/覆盖不足是 `INSUFFICIENT_DATA`。详见 01 §6.2。

**Q23：真实接 DeepSeek 和真实数据库跑评测时踩过哪些坑？**

四个典型问题：

1. 上下文撑爆（`dcb7460`）：`aggregate_log_patterns` 返回约 1.89 万字符，后续 Trace/指标超过 60k 限额；改为折叠已落库工具正文为 `evidenceId` 索引。
2. OTLP 信封拆组 + 批预算误杀（`aa1d2af`）：SQL 对完整 OTLP JSON 信封做正则聚簇，同一条报错因时间戳被拆成 20 组；改为提取 `body` 正文后，25 条错误收敛为 1 组。模型剩 1–3 次工具额度时一次发多个工具会被 `AGENT_TOOL_BUDGET` 杀单；改为整批拒绝并切 `REPORT_ONLY`。
3. 真实 PG 物理列序错位（`5db388a` / `ceb4b51`）：`SELECT *`/`RETURNING *` 映射到 Java record，V9/V11 表多了 `deadline_at`、`claim_token` 等中间列；改为显式列清单 + JDBC 物理列序替身测试。
4. 报告 JSON 围栏与单次失误（`148be76`）：加入单个 Markdown 围栏剥离与预算内至多 1 次 `REPORT_REPAIR_REQUESTED`，不放宽证据引用校验；在真实评测的 `POOL_TIMEOUT` 用例上现场验证过一次自愈成功。

详见 03 §3。

**Q24：流量 ×10 先改什么？**

先问“流量是什么”：摄取量看 Kafka lag、ClickHouse 写入/扫描与排空对账；活跃诊断数看 model/tool/delegation 时间和排队；观看人数看按订阅读放大。优化后还要回归：旧 run 不发布、重复告警不多建、AVG 重放不偏、证据不足能拒答。详见 02 §7.2。

## 5. 现场 Demo（约 5 分钟）

1. **讲定位与架构**：打开 [README](../README.md) 架构图，区分数据面（ClickHouse）与控制面（PG + 租约 + Agent）。
2. **看真实运行效果**（`http://127.0.0.1:8080`）：
   - 登录工作台，展示 `/logs`、`/metrics`、`/traces` 的服务/指标真实发现与链路瀑布图。
   - 在 `/tasks` 发起一次手动诊断，进入详情页展示 SSE 实时工具调用、证据芯片点击定位和最终结构化报告。
   - 可选：切到 Mock 故障 `DOWNSTREAM_SLOW_CASCADE`。它与 `POOL_TIMEOUT` 共享模糊的 504 日志，需要靠 Trace/指标鉴别。演示错选 `EXPAND_DB_POOL` 返回 `APPLIED`，但独立观察窗判 `NOT_RECOVERED`；再执行正确预案 `ISOLATE_SLOW_DOWNSTREAM`，验证 `SIMULATED_RECOVERED`。
3. **带看 3 个核心源码文件**：
   - `backend/src/main/java/io/rcagent/task/TaskExecution.java`：租约 fencing 与完成；
   - `backend/src/main/java/io/rcagent/agent/DiagnosticRuntime.java`：有界 ReAct + 审批 + 报告；
   - `backend/src/main/java/io/rcagent/knowledge/HybridKnowledgeSearch.java`：RRF 与降级。

Demo 只证明当前环境能走通，不替代冻结评测；历史实测口径见 [02 第 5 节](interview/02-boundaries-and-evidence.md#5-历史实测简历口径与验证边界)。

## 6. 章节索引

| 你关心的问题 | 去哪读 |
|---|---|
| 系统由什么组成、四条链路怎样走、为什么这样取舍 | [01 系统与四条链路](interview/01-system-and-decisions.md) |
| 哪些说法看起来成立实际不成立、数据语义、性能与评测、已知缺口 | [02 边界、数据语义与实测](interview/02-boundaries-and-evidence.md) |
| 最短代码的边界、故障桌演、Git 演进、反直觉清单、白板取舍 | [03 故障、演进与追问](interview/03-failures-and-interview.md) |
| 实习经历简历定稿与面试追问口径（Java 后端 / Agent / 综合） | [06 实习经历成稿](interview/06-internship-resume-ready.md) |
| PoC 五项离线量化实验与复跑入口 | [05 PoC 量化菜单](interview/05-poc-experiment-menu.md) |
| 旧基线历史简历四段与数字口径 | [02 §5.1](interview/02-boundaries-and-evidence.md#51-可用的四段简历表述) |
| 验证边界与未验证项 | [02 §5.3](interview/02-boundaries-and-evidence.md#53-验证边界汇总) |
| 领域术语（任务、告警、occurrence、证据、恢复校验） | [GLOSSARY](../GLOSSARY.md) |
| 精简功能规格 | [spec-v0](spec-v0.md) |

## 7. 口径提醒

- **当前实现**按 `a9ec9f9` 核对；`interview-qa.md` 与三章中的代码坐标都以这个基线为准。
- **历史实测**（吞吐、缓存耗时、5 场景 DeepSeek）与旧版手册的 646 项测试记录，均未在当前提交重测。引用时必须说“历史实测”，不能包装成当前成绩。
- **历史提交**证明演进，不自动证明某人亲自排过线上事故；Git 故事要讲“问题—改动—验证”，不要讲成个人英雄叙事。
- **演示跑通**不等于冻结评测；**证据存在**不等于因果成立；**动作 `APPLIED`** 不等于恢复。
- `docs/onboarding-plain-guide.md` 是早期导读，其中任务 Outbox/Kafka 派发、85 秒验证等描述已被本手册取代；以本手册为准。
