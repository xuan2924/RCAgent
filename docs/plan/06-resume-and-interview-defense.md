# 简历表达映射与中大厂后端 / Agent 实习高压拷问防御手册

> **用途**：本文件面向**人类求职者**（Coding Agent 无需执行）。待 Phase 1～5 改造完成后，结合实测压测/评测数据直接填入下方模板，用于投递**中大厂 Java 后端实习**或**AI Agent / AIOps 工程实习**。

---

## 一、项目定位怎么写最“真实且高级”？（避坑指南）

- **不要写**：`"从零自研一套替代 Prometheus/ES 的中大型企业全栈监控与多租户运维平台"` → 必被质疑“重复造轮子、实习生凭什么干这事”。
- **应该写**：`"面向中大型企业微服务运维的智能根因诊断平台（RCAgent）——核心负责多信号遥测数据链治理、高可靠分布式诊断调度底座，以及强证据约束的 RCA Agent 与中文知识库检索引擎"`。
- **范围坦诚原则**：
  - 认证/多租户：**不要主动写进简历亮点**；被问到时直接说明“公司内部已有统一 SSO 网关与 CMDB 权限体系，项目内部采用轻量会话/角色模型与服务别名目录，聚焦数据链、调度与 Agent 诊断内核”。
  - 审批/恢复闭环：**作为端到端工程完整性的 1 句收尾**（强调四眼审批 + 指纹 CAS + Transactional Outbox 保证高危操作不误执行），不喧宾夺主。
  - 量化数据：**严禁编造线上百万 QPS**！所有数字必须来自可现场解释口径的**实测结果**（Phase 5 离线故障评测集消融实验 + 本地多 Worker Testcontainers 并发压测 + ClickHouse 查询对比），面试官追问口径时直接报出环境规格、数据集规模和计算方法，反而极其加分。

---

## 二、双版本简历项目写法模板（按 JD 切换重点）

### 版本 A：投递「Java 后端开发实习生」（数据链 + 调度底座为主，Agent 为亮眼加分项）

**项目名称**：企业级微服务智能根因诊断平台（RCAgent） | 核心后端研发实习生  
**技术栈**：Java 21（Virtual Threads）、Spring Boot 3、PostgreSQL（pgvector / pg_trgm）、ClickHouse、Kafka、Redis、OpenTelemetry、Resilience4j、MyBatis

- **高可靠多信号遥测数据链（OTLP → Kafka → ClickHouse / Prometheus 联邦）**：
  - 设计 OTLP 日志/指标/链路及发布变更事件的统一接入与治理链路：Kafka 手动批确认 + 逐条坏数据异步隔离进 `.invalid` 死信 Topic（不拖垮同批有效数据）；基于确定性 `eventId` 与 `ReplacingMergeTree` 保障重放幂等，通过跨分区合批写入与真实存储故障按信号指数退避背压避免 ClickHouse 小分片与抖动。
  - 重构读写隔离与查询性能：拆分 UI / Agent / 恢复验证三路独立 Resilience4j 舱壁防止互抢；设计基于 Redis Hash + `ConsumerRebalanceListener` 的跨节点分布式消费水位；通过 `observation_catalog_1h`、Epoch 边界无缝拼接的 `metrics_1m` Rollup 及 ClickHouse 聚合下推，消除大窗口 OOM/截断；抽离 `MetricStore` Seam 并落地 `PrometheusMetricStore` PromQL 适配器，支持旁路接入企业既有监控体系。
- **水平可扩展分布式任务调度与防脑裂执行引擎**：
  - 基于 PostgreSQL `FOR UPDATE SKIP LOCKED` + 单服务并发配额取代全集群锁串行化，结合 Redis Pub/Sub 唤醒（PG 轮询兜底，兼容 PgBouncer）与 JDK 21 虚拟线程实现线性水平扩展；以单 SQL 租约围栏（`lease_token + lease_until + versioned runtime_config`）与独立心跳守护线程杜绝僵尸 Worker 脏写，并用部分索引消除心跳全表扫描。
  - 实现基于 PostgreSQL `(xid8, id)` 与 `pg_snapshot_xmin` 的 MVCC 安全 SSE 增量流，搭配 JVM 内单任务单拉取多端扇出架构，避免自增 ID 乱序漏推与作战室并发放大 DB 压力。
- **告警风暴治理与强证据 Agent / 高危闭环**：
  - 将告警归档与任务准入拆为两阶段事务，配合主键有序锁防死锁、固定窗口冷却合并（`task_alert_context` 动态追加可见）、Caffeine 批量别名缓存与 Prometheus `severity` 优先级映射，抗住告警风暴不丢告警且不阻塞人工紧急排障。
  - 构建强证据约束的诊断 Agent 与四眼审批/Transactional Outbox 闭环（参数 SHA-256 指纹单次 CAS 消费 + `UNCERTAIN` 不盲目重试），在 `【填入实测】` 场景离线基准中实现根因定位 Top-1 准确率 `【X% → Y%】`、平均诊断耗时降低 `【Z%】`。

---

### 版本 B：投递「AI Agent / AIOps 工程实习生」（Agent 内核 + RAG + 评测飞轮为主，分布式后端为强工程背书）

**项目名称**：面向中大型企业运维的多信号故障根因诊断 Agent（RCAgent） | Agent 后端研发实习生  
**技术栈**：Java 21、Spring Boot 3、DeepSeek / OpenAI 兼容网关、Resilience4j、pgvector + pg_trgm、ClickHouse、Kafka、Redis、OpenTelemetry

- **强证据约束与最小权限的 RCA Agent 运行时**：
  - 设计工具驱动的有界诊断循环（拒绝自由文本结论，强制 `submit_report` 结构化校验 + 环内纠错）：实现 `viewedEvidenceIds` 强可读性追踪，杜绝模型幻觉引用未读证据；结合跨节点 Redis 消费水位拦截“数据入库滞后期间误判无异常”。
  - 引入自适应**预取摘要内联**（并发预取错误日志模式、错误 Trace 与近窗发布/K8s 变更事件并浓缩注入初始上下文），消除首轮无效 `read_evidence` 往返；基于无歧义 Trace/拓扑 BFS 实现最小权限多跳（≤3 跳）跨服务自动扩域，并打通上传附件清单发现与 ReDoS 安全脱敏。
  - 针对长对话与多模型稳定性：实现中英文 Token 估算与**重要度分级上下文压缩**（保护根因证据不被 FIFO 误踢）、工具超限可恢复收敛、主备模型熔断切换（厂商参数隔离 + `Retry-After` 抖动退避）及 `USAGE_UNKNOWN` 最坏成本保守计费。
- **企业级中文分块混合 RAG 与知识库无中断演进**：
  - 将运维 Runbook 与历史诊断复盘 Markdown 按标题/段落语义分块（带 `heading_path` 面包屑与重叠窗口），结合 `pg_trgm` 中文二元组关键词召回与 `pgvector` HNSW 向量召回做 RRF（`k=60`）融合；支持可配置向量维度（兼容 1024 维私有化中文模型与 1536 维模型）。
  - 设计按 `configuration_version` 隔离的**蓝绿版本向量索引**消除模型切换黑窗；后台索引 Worker 采用 `FOR UPDATE SKIP LOCKED` + 批量 Embedding + 长连接池复用 + 毒化死信隔离，与线上查询信号量严格隔离。
- **多信号可观测底座、分布式调度与离线评测闭环**：
  - 夯实后端数据链与水平可扩展任务调度（OTLP→Kafka→ClickHouse/Prometheus 联邦、`change_event` 发布变更信号、PG `SKIP LOCKED` 租约围栏、`xid8` SSE 扇出），确保高并发故障下 Agent 读不饿死、任务不脑裂。
  - 搭建 `【填入数量，如 20】` 场景离线故障评测基准与人工反馈聚合接口，针对预取摘要、变更事件关联、多跳追踪与分块 RAG 做消融实验：Top-1 根因准确率由 `【X%】` 提升至 `【Y%】`，证据合规率达 `【100%】`，平均 LLM 轮次由 `【M】` 轮降至 `【N】` 轮，单次诊断 Token 成本下降 `【Z%】`。

---

## 三、中大厂高频高压拷问 Top 12 与反杀话术

### Q1：「中大型企业本来就有 Prometheus / ES / SkyWalking，你们为什么还要做 OTLP → Kafka → ClickHouse 这条数据链？」
- **面试官意图**：考察你是否懂真实企业架构，还是闭门造车重复造轮子。
- **反杀回答**：
  1. **正面承认企业现状**：确实不可能要求中大型企业为了接一个 AIOps 工具而废弃已有监控或全量改埋点，所以我们在查询层抽出了 `MetricStore` 等可插拔 Seam，并且落地了直连 Prometheus HTTP API 的 `PrometheusMetricStore`（下推安全参数化 PromQL）来证明联邦旁路接入能力。
  2. **解释统一 OTLP 热存的价值**：但在真实排障中，Agent 一旦多轮并发深挖，直接打生产 Prometheus/ES 容易把业务监控集群打慢；而且多套孤立系统缺乏统一时间口径与消费水位保障。因此我们的 OTLP → Kafka → ClickHouse 管道定位为**面向诊断的短期（30 天）统一多信号热存与隔离缓冲层**（可由企业现有 OTel Gateway 旁路分流），配合 `ReadBulkheads` 和分布式水位，既隔离生产监控压力，又让 Logs/Metrics/Traces/Changes 在同一语义下做精准关联。

### Q2：「为什么任务队列用 PostgreSQL `FOR UPDATE SKIP LOCKED`，不用 Kafka / RabbitMQ / XXL-Job？」
- **面试官意图**：考察技术选型权衡能力（Trade-off），而不是背八股。
- **反杀回答**：
  1. 诊断任务的特点不是百万 QPS 的无状态流消息，而是**低频（每分钟数十到数百）、长耗时（30s～数分钟）、强状态机一致性**（排队、优先级插队、租约续期、取消、单服务去重、失败重试、完成时必须校验报告已存在且原子写 Outbox）。
  2. 如果任务状态放 PG、调度队列放 Kafka，就会立刻引入双写一致性、消息消费期间无法按优先级重排、长耗时触发 `max.poll.interval.ms` 假死 Rebalance、取消已入队任务困难等一堆问题。
  3. 用 PG `SKIP LOCKED` + 单服务并发约束 + 租约围栏，把任务状态机、准入配额、事件账本和事务外发箱全锁在同一个 ACID 事务边界内；再用 Redis Pub/Sub 做低延迟唤醒（PG 轮询兜底），既保证零双写漂移，又能随 Worker 节点线性水平扩容。当规模进一步扩大到每分钟上万任务时，再按业务域分库或拆出独立调度服务即可。

### Q3：「你说架构支持水平扩容，但你本地只有一台机器，怎么证明没有隐藏的并发瓶颈或并发 Bug？」
- **面试官意图**：防止你纸上谈兵吹“分布式”。
- **反杀回答**：
  1. 首先代码层面消灭了所有单机/全局串行假设：去掉了原全局 `diagnosis_claim` 咨询锁和并发=2 硬上限；把 `IngestionWatermark` 从 JVM 内存迁到 Redis Hash 并挂了 `ConsumerRebalanceListener`；把 SSE 改造成按 `taskId` 扇出 + Redis Pub/Sub 跨节点通知；把 `KnowledgeIndexWorker` 改造成 `SKIP LOCKED` 认领。
  2. 其次在本地用 **Testcontainers（真实 PG + Redis + Kafka + ClickHouse 容器）** 在同 JVM 内并发拉起多个独立 `TaskWorker` / 消费者实例跑并发集成测试：实证了多 Worker 无锁并发抢占零重复、单服务互斥、模拟 Worker 崩溃后租约超时接管、跨节点 Redis 取消、Kafka 分区 Rebalance 水位不冻结以及 `FaultMatrixIT` 故障注入矩阵。

### Q4：「讲讲你的 PG Lease Fencing 和 SSE `xid8` 游标，具体解决了什么极端并发问题？」
- **面试官意图**：深挖你最硬核的分布式一致性细节，看是不是自己真懂。
- **反杀回答**：
  1. **Lease Fencing（防脑裂）**：假设 Worker A 发生长 GC 或 LLM 调用卡住导致租约过期，Worker B 接管了同一个 `taskId` 生成新的 `lease_token`。如果 Worker A 苏醒后继续写事件、证据或草稿报告，仅靠应用层 `if (stillRunning)` 检查存在 TOCTOU 竞态。我们把 `WHERE EXISTS (SELECT 1 FROM diagnosis_task WHERE id=... AND lease_token=#{run} AND status='RUNNING' AND lease_until > clock_timestamp() AND started_at > clock_timestamp() - runtime_config.timeout)` 直接放进每条写 SQL，0 行受影响立刻抛 `LEASE_LOST` 回滚事务，从数据库层彻底堵死僵尸写入。
  2. **`xid8` SSE 游标（防 MVCC 提交乱序漏推）**：PG 的 `bigserial id` 在事务开始时分配，但事务提交顺序可能倒挂（Tx1 拿到 `id=100` 还没提交，Tx2 拿到 `id=101` 先提交）。如果 SSE 只按 `WHERE id > last_id` 轮询，看到 `101` 后游标推到 `101`，等 Tx1 提交后 `100` 就永久丢了！我们每行带 `xid8 DEFAULT pg_current_xact_id()`，SSE 只推送 `xid < pg_snapshot_xmin(pg_current_snapshot())`（即所有比它早的并发事务都已提交或回滚的安全水位线），游标按 `(xid, id)` 严格单调推进，彻底消灭漏事件。

### Q5：「ClickHouse 为什么用 `ReplacingMergeTree` 而不是直接 `MergeTree`？查的时候老加 `FINAL` 性能不会崩吗？」
- **面试官意图**：考察 ClickHouse 实战深度。
- **反杀回答**：
  1. Kafka 消费者遵循 At-Least-Once 语义（写入成功后提交 offset 前崩溃会重放），因此我们在 OTLP 解码端对每条日志/指标生成确定性 `eventId`（Span 用 SHA-256 `contentHash`），落入 `ReplacingMergeTree(ingestedAt)` 保证重放最终幂等。
  2. 确实不能全靠查询带 `FINAL` 硬抗，所以我们做了三层优化：
     - **元数据发现**走 `observation_catalog_1h`（`AggregatingMergeTree` 集合型物化视图，重放天然幂等，不扫原表也不用 `FINAL`）；
     - **Trace 搜索**走 `PROJECTION by_service_time` 且聚合函数（`min`/`max`/`uniqExact`）重放不变，彻底免 `FINAL`；
     - **指标查询**用 `metrics_1m` Rollup（排序键把 `minuteMillis` 前置）+ `metrics_1m_epoch` 切分历史与分钟聚合，只对 `MIN`/`MAX`/`LAST`/`uniqExact` 等重放幂等状态走 Rollup，刻意避开在重放时会加权失真的 `avgState`。

### Q6：「如何防止 Agent 产生幻觉（编造根因、乱引日志、数据没入库完就胡说无异常）？」
- **面试官意图**：大厂 Agent 面试必考题，区分“调 API 写 Prompt”和“真做 Agent 工程”。
- **反杀回答**：我们不靠“在 Prompt 里求大模型别撒谎”，而是做了 **4 层确定性服务端护栏**：
  1. **结构化工具提交协议**：禁解析纯文本，强制 `submit_report` 工具 JSON Schema 严格反序列化（关闭标量隐式类型转换），失败走有界环内自修补。
  2. **可读性与归属强校验**：`RunEvidence` 追踪本次运行且**真正进入过模型上下文（`viewedEvidenceIds`）**的证据 ID，禁止引用空查询、非观测类结果或未读预取 UUID，并校验报告里提到的 `relatedTraces` 与 `affectedServices` 必须真实出现在对应证据里。
  3. **消费水位诚实性校验**：若 Redis 分布式 `IngestionWatermark` 显示当前窗口仍有采集滞后，服务端直接拒收 `NO_ANOMALY_OBSERVED` 结论，迫使模型输出 `INSUFFICIENT_EVIDENCE` 而不是谎报健康。
  4. **最小权限动态扩域**：初始只允许查告警服务本身，只有出现无截断、无歧义的 Trace/拓扑证据，服务端才按 BFS（≤3 跳）解锁下游服务查询权限，并且工具执行前由服务端覆盖服务参数、向内取整时间窗。

### Q7：「多轮工具调用把 Context 撑爆了怎么办？Token 成本和模型宕机怎么控？」
- **面试官意图**：考察 Agent 生产稳定性与成本控制。
- **反杀回答**：
  1. **上下文治理**：放弃简单的按字符 FIFO 截断（容易把最早最关键的报错踢掉），改用中英文混合 Token 估算 + **重要度分级压缩**——优先折叠空结果和重复查询，其次把大体积原始日志替换成保留 `evidenceId` + 摘要 + `traceIds` 的紧凑指针卡（模型需要细节时可带 `offset/limit` 分页回查 `read_evidence`）；同时单次工具返回超限走可恢复工具错误反馈引导模型缩窗，而不是直接崩溃。
  2. **少轮次降本**：通过首轮自适应**预取摘要内联**（含错误日志模式、错误 Trace、近窗变更事件），让模型 Round 0 就具备高密度上下文，减少 1～2 轮无效交互。
  3. **成本与高可用**：每次 LLM 调用用 `REQUIRES_NEW` 独立落账，主备模型按各自单价表核算（支持识别缓存命中 Token），遇到 `USAGE_UNKNOWN` 按最坏消耗保守记账防超额；`ModelGateway` 用 Resilience4j Retry（带抖动与 `Retry-After`）+ 主备熔断切换，并按厂商 Profile 隔离 DeepSeek 特有参数防止备模型 400。

### Q8：「你的 RAG 针对中文企业运维文档做了什么针对性优化？为什么不用现成向量数据库如 Milvus？」
- **面试官意图**：考察 RAG 细节功底与架构克制。
- **反杀回答**：
  1. **中文分块与混合检索**：运维 Runbook 动辄上万字且带层级排查步骤，整篇嵌入会超 8191 token 上限且召回粒度过粗。我们实现了保留 `heading_path` 面包屑的 Markdown 语义分块（500～800 字 + 滑动重叠）；同时把历史诊断报告转为结构化中文 Markdown 再入库（绝不把原始 JSON 塞进知识库）；检索层结合 `pg_trgm` 中文二元组关键词与 `pgvector` HNSW 余弦召回做 RRF（`k=60`）融合，彻底解决纯向量搜精确错误码/配置项不准、纯空格分词搜连续中文失效的问题。
  2. **蓝绿无中断与扩展性**：支持可配置维度（适配 1024 维私有化 BGE-M3 与 1536 维 OpenAI），向量表按 `(chunk_id, configuration_version)` 蓝绿隔离，切模型不停服务不删旧向量；多节点索引 Worker 用 `SKIP LOCKED` 批处理 + 死信计数 + 与查询隔离的信号量。
  3. **为什么选 `pgvector` 而非独立 Milvus**：企业运维知识库规模通常在几万到几十万分块量级，远未到十亿级向量规模；用 PG 同库可以把知识条目 CRUD、审计日志、分块更新、版本一致性锁（`embedding_configuration -> knowledge_entry -> vector`）收在同一个 ACID 事务内，免去跨库双写同步与额外运维组件。

### Q9：「你怎么评估你的 Agent 真的比纯 LLM 或基础版更准、更快？有量化指标吗？」
- **面试官意图**：区分“跑通 Demo”和“有工程评测闭环”。
- **反杀回答**：
  - 我们在离线搭建了覆盖数据库连接池耗尽、多跳下游级联超时、错误发布引发报错、K8s CPU 限流、噪音流量不误报、水位滞后诚实拒答等场景的基准评测集，结合 `report_feedback` 人工标注聚合统计，做了严格消融实验对比：
    - 重点展示 **Top-1 根因准确率、证据引用合规率（100%）、平均诊断轮次、单次 Token 成本、P50/P95 延迟** 5 个指标的实测变化（由 Phase 5 实测填入）。

### Q10：「告警风暴瞬间涌来几百条告警，你的系统哪里最容易被打挂？怎么防的？」
- **面试官意图**：考察高并发链路瓶颈识别能力。
- **反杀回答**：分 4 层防御：
  1. **入口与解析层**：独立无状态 Webhook 鉴权链 + `BearerBodyBoundary` 反序列化前限字节（256 KiB）防 OOM + 放开合理 Webhook 并发；服务别名走 Caffeine 缓存批量解析，把 50 条告警的 50 次 DB 查询降到 0～1 次。
  2. **存储与建单解耦**：两阶段事务——Tx1 先把告警无条件归档（按主键排序加行锁防死锁，纳秒时间戳防乱序），Tx2 再申请任务准入配额；即使诊断队列满（`ALERT_QUEUE_FULL`），告警绝不丢失。
  3. **风暴收敛**：固定窗口冷却合并（非滑动窗口，防止持续风暴无限延展单任务生命周期），合并进来的新事件写入 `task_alert_context` 并在 Agent/UI 侧可读；同时 `ALERT` 与 `MANUAL` 准入锁分离，告警风暴绝不阻塞值班 SRE 手动拉起紧急排障。
  4. **优先级保障**：解析 Prometheus `labels.severity` 与 `annotations.priority`，确保 P0/P1 严重故障优先出队。

### Q11：「修复审批和高危操作下发时，如果网络超时了怎么办？为什么不自动重试？」
- **面试官意图**：考察分布式幂等与高危操作风控意识。
- **反杀回答**：
  - 运维变更是典型高危写操作（如扩容、回滚、重启），收到 5xx 或超时并不代表下游没执行成功，盲目重试可能引发二次事故。
  - 我们用 DB 约束强制四眼审批（`decided_by <> requested_by`）、对规范化参数计算 SHA-256 指纹绑定单次 CAS 消费（`APPROVED -> CONSUMED`），在事务外调用外部执行网关（兼容 200/201/202 异步回执）：明确 4xx 落 `FAILED`，超时/5xx 显式落 `UNCERTAIN` 绝不自动重发；并配孤儿状态巡检防止进程崩溃卡死在 `CONSUMED`。外部通知统一走 `Propagation.MANDATORY` 事务外发箱 + `Idempotency-Key` 指数退避投递；恢复验证则独立查目标服务的新观测窗，绝不把执行回执当成恢复证据。

### Q12：「你们为什么没做完整的 OIDC SSO 和多租户数据隔离？」
- **面试官意图**：测试你是否能诚实划定工程边界，以及是否了解真实企业怎么做。
- **反杀回答**：
  - 实习期项目聚焦在**核心技术难点（多信号数据链、分布式调度、Agent 诊断与 RAG）**，鉴权采用 Redis 分布式 Session + 4 级层次 RBAC 满足内部工作台诉求，并将 `domain`/`service_alias` 诚实定位为 CMDB 资产分组元数据，不强行包装成安全多租户。
  - 如果要在全司多 BU 正式推广，演进路径也很清晰：认证层接入公司统一网关/OIDC（`spring-boot-starter-oauth2-client` / JWT 透传实名身份，让四眼审批真正落到个人）；数据层在任务、知识库与 ClickHouse 表补充 `tenant_id/domain_id` 并在查询 Seam 与工具鉴权层强制注入租户上下文。
