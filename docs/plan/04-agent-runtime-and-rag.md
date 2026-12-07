# Phase 4：Agent 诊断内核升级与企业级中文分块混合 RAG

> **目标**：把 Agent 运行时和 RAG 子系统从“单跳线性 Demo 级循环 + 零分块英文假设检索”，升级为**经得起大厂 Agent 面试官深挖每一个细节**的工业级诊断引擎（无幻觉漏洞、少轮次低延迟、变更关联、多跳排障、Token 重要度感知压缩、多模型 Failover、中文语义分块 + 蓝绿无中断混合检索）。
> **前置条件**：Phase 2 与 Phase 3 已全绿提交。执行过程严格遵循 [README.md](README.md) 的工程纪律。

---

## 一、必读现有文件

- Agent 核心：`backend/src/main/java/io/rcagent/agent/DiagnosticRuntime.java`、`backend/src/main/java/io/rcagent/agent/PromptAssembler.java`、`backend/src/main/java/io/rcagent/agent/RunEvidence.java`、`backend/src/main/java/io/rcagent/agent/ContextBudget.java`、`backend/src/main/java/io/rcagent/agent/RunBudget.java`、`backend/src/main/java/io/rcagent/agent/ToolFanout.java`、`backend/src/main/java/io/rcagent/agent/AgentLimits.java`、`backend/src/main/java/io/rcagent/agent/AgentSettings.java`、`backend/src/main/java/io/rcagent/agent/ReportKnowledgeService.java`
- 模型层与工具层：`backend/src/main/java/io/rcagent/agent/model/DeepSeekDiagnosticModel.java`、`backend/src/main/java/io/rcagent/agent/model/ModelGateway.java`、`backend/src/main/java/io/rcagent/agent/model/ModelProperties.java`、`backend/src/main/java/io/rcagent/agent/model/RestModelTransport.java`、`backend/src/main/java/io/rcagent/agent/tools/ToolDefinitions.java`、`backend/src/main/java/io/rcagent/agent/tools/DiagnosticToolDispatcher.java`、`backend/src/main/java/io/rcagent/agent/tools/LogDiagnosticTools.java`、`backend/src/main/java/io/rcagent/agent/tools/MultiSignalDiagnosticTools.java`、`backend/src/main/java/io/rcagent/agent/tools/KnowledgeDiagnosticTools.java`、`backend/src/main/java/io/rcagent/agent/tools/AttachmentDiagnosticTools.java`
- 附件与脱敏：`backend/src/main/java/io/rcagent/attachment/AttachmentController.java`、`backend/src/main/java/io/rcagent/attachment/AttachmentService.java`、`backend/src/main/java/io/rcagent/common/ObservationRedaction.java`
- 知识库与向量：`backend/src/main/java/io/rcagent/knowledge/HybridKnowledgeSearch.java`、`backend/src/main/java/io/rcagent/knowledge/KnowledgeService.java`、`backend/src/main/java/io/rcagent/knowledge/KnowledgeIndexWorker.java`、`backend/src/main/java/io/rcagent/knowledge/EmbeddingConfigurationService.java`、`backend/src/main/java/io/rcagent/knowledge/EmbeddingSettings.java`、`backend/src/main/java/io/rcagent/knowledge/EmbeddingVector.java`、`backend/src/main/java/io/rcagent/knowledge/OpenAiEmbeddingProvider.java`、`backend/src/main/java/io/rcagent/knowledge/QueryEmbeddingHttp.java`、`backend/src/main/resources/mappers/KnowledgeMapper.xml`、`backend/src/main/resources/mappers/EmbeddingMapper.xml`

---

## 二、Part A：Agent 诊断运行时升级

### 1. [BUG / ARCH] 堵住未读预取证据绕过防幻觉漏洞 + 预取摘要内联（省 1 轮 LLM 耗时）
- **当前双重问题**：
  1. `DiagnosticRuntime.prefetch()` 固定只查任务窗口最后 1 小时的 ERROR 日志、指标目录和 Trace，但 `PromptAssembler.prefetchedMessage` 只把 `{evidenceId, source, hasObservations}` 塞进上下文、**不给内容**。
  2. 幻觉模型可以直接引用未读的预取 UUID 调用 `submit_report`，`RunEvidence.validate()` 竟然放行；而守规矩的模型必须白花 Round 1 去调 `read_evidence` 才能看到预取内容。
- **目标设计**：
  - **严格可读性追踪**：在 `RunEvidence` 中新增 `viewedEvidenceIds` 集合。只有实际被注入到模型对话上下文中的证据（工具返回正文、经过 `read_evidence`、或带摘要内联的预取证据）才加入 `viewedEvidenceIds`；`RunEvidence.validate()` 强制校验报告引用的每一条 `evidenceId` 必须属于 `viewedEvidenceIds`（否则以 `REPORT_UNREAD_EVIDENCE` 拒收并进入修补轮次）。
  - **自适应窗口 + 紧凑结构化预取摘要（Prefetch Digest）**：
    - 预取窗口覆盖任务窗口尾段（若任务窗口 ≤ 1h 则全覆盖，若 > 1h 且尾段无观测则允许模型按需查早期窗，并在摘要中显式告知预取起止时间），同时并行预取 Phase 2 新增的 **`query_change_events`（近窗变更事件）** 与 **错误/慢 Trace**（利用 Phase 2 新增的 `status=ERROR` 过滤，不再被健康 Trace 淹没！）。
    - 将每条预取结果浓缩为严格限长（如每条 ≤ 1,500 chars）的脱敏结构化摘要直接放进初始上下文，并标记为已读——模型 Round 0 就能看到核心异常日志模式、错误链路与最近变更，直接跳过无效 `read_evidence` 轮次，平均节省 1 轮 LLM 调用。

### 2. [BUG / FEAT] 打通附件自动发现、变更关联工具与多跳跨服务追踪
- **附件发现与安全加固**：
  - 在 `PromptAssembler.initialMessages` 中注入当前任务的附件清单（`filename`, `mediaType`, `byteLength`），并新增只读工具 `list_attachments`，使 Agent 能主动感知并读取用户上传的线程转储/堆日志/配置。
  - 加固 `AttachmentService`：校验 `filename` 非空、长度 ≤ 240、拒绝路径穿越（`..`/`/`/`\`）与控制/NUL 字符；使用严格 `StandardCharsets.UTF_8.newDecoder()` 校验合法文本编码；限制单任务附件数上限（如 20 个）；拒绝向已终态（`COMPLETED`/`FAILED`/`CANCELLED`）任务上传附件；入库前即经过脱敏或确保任意读取路径（含 API 回显）均脱敏。
  - 修复 `ObservationRedaction`：补齐 `redis(s)://`、`amqp(s)://`、`clickhouse://`、`mongodb(+srv)://` 连接串及常见云/LLM 令牌前缀；修复 `"password": "secret"` 替换后丢失引号破坏 JSON 合法性的边界 Bug（在 JSON 引号值内保留双引号产出 `"[REDACTED]"`）。
- **变更事件工具**：
  - 在 `ToolDefinitions` 与 `DiagnosticToolDispatcher` 新增只读工具 `query_change_events`（调用 Phase 2 的 `telemetry.changes` 查询当前已授权服务集合的发布/配置/K8s 变更事件），并将变更证据纳入 `RunEvidence` 合法观测来源。
- **多跳跨服务追踪（突破 1 跳天花板）**：
  - `ToolDefinitions` 中将 `search_traces` 和 `query_topology` 的 `serviceScoped` 放开为 `true`（仅允许查询已通过 BFS 加入 `RunEvidence.investigationServices` 的已授权服务），并设置最大拓扑跳数 `MAX_HOP_DEPTH = 3` 与服务上限 `20`；使 Agent 在查完 `A -> B` 后可继续下钻 `B -> C`（如 `gateway -> order -> payment/mysql`）。
  - 同时修复 `RunEvidence.restored` 漏检顶层 `agentViewTruncated` 的 Bug，并复用注入的 `ObjectMapper`（移除循环内 `new ObjectMapper()`）。

### 3. [BUG / ARCH] 重要度感知上下文压缩 + 可恢复超限错误 + 强约束 `tool_choice`
- **当前缺陷**：
  - `ContextBudget` 每轮全量重新序列化 `messages` 按 UTF-16 字符数做盲目 FIFO 淘汰，可能把最重要的早期错误证据踢掉，且非工具消息超限直接 `AGENT_CONTEXT_LIMIT` 崩溃；
  - `MultiSignalDiagnosticTools` / `KnowledgeDiagnosticTools` 返回超 24,000 chars 抛出 `422 AGENT_TOOL_RESULT_LIMIT`，不在 `DiagnosticRuntime.recoverable()` 列表内，直接杀死整次诊断；
  - `LogDiagnosticTools` 存在不可达死代码以及先校验长度再追加 `scope`/`navigation` 导致超限；
  - `reportOnly` 轮次未发送 `tool_choice` 强约束；纯文本回复失败时未把 assistant 消息加入历史。
- **目标设计**：
  - **可恢复工具超限反馈**：把 `AGENT_TOOL_RESULT_LIMIT` / `KNOWLEDGE_VIEW_LIMIT` 纳入 `DiagnosticRuntime.recoverable()`，返回结构化工具错误指引模型缩小时间窗/加过滤条件或分页读取，绝不因单次大查询直接挂掉整次诊断。修复 `LogDiagnosticTools` 死代码与 `scope`/`navigation` 长度预留问题。
  - **Token 估算 + 重要度分级裁剪（`ContextBudget`）**：
    - 区分中英文混合 Token 估算（CJK 字符 ~1.3 token/字，ASCII ~0.28 token/字），不再用单一英文 `/4` 粗算（同步修复 `RunBudget` 在 `USAGE_UNKNOWN` 下的中文估算低估）。
    - 淘汰优先级改为：**空观测工具结果 > 已被后续同类查询覆盖的旧目录/重复查询 > 大体积原始日志正文（替换为保留 `evidenceId`、观测服务、核心错误摘要与 `traceIds` 的紧凑指针卡片）**，绝不盲目按 FIFO 踢掉唯一高信号根因证据；`read_evidence` 支持 `offset`/`limit` 分页读取被折叠的长证据。
  - **`reportOnly` 强制工具选择**：在 `DeepSeekDiagnosticModel.reportOnly` 请求体中显式传入 `tool_choice: {"type":"function","function":{"name":"submit_report"}}`；纯文本回复被拒时先追加 assistant 轮次再给 repair 提示，保持对话角色严格交替。

### 4. [BUG / ARCH] 模型网关高可用、JEP 444 虚拟线程修复与多模型成本核算
- **修复 `DeepSeekDiagnosticModel` Failover 破损**：
  - 引入端点能力/厂商配置（`providerType`: `DEEPSEEK` | `OPENAI_COMPATIBLE`，由配置或 endpoint 属性决定），**仅对 `DEEPSEEK` 端点附加 `thinking: {type: "disabled"}`**，彻底消除切到 OpenAI / Azure / vLLM 备用模型时因未知顶层字段直接报 HTTP 400 的致命故障。
  - 将 `RestModelTransport` 的硬编码 `30s` 读超时改为可配置（默认 `60s`）；记录结构化失败状态码与端点标识（不打印敏感请求/响应正文）；`ModelGateway` 重试加入**随机抖动（Exponential Random Backoff）**并尊重 HTTP `429 Retry-After` 响应头。
  - 按 `model` 维度配置单价表（主模型与备模型独立计费，并支持解析 `prompt_cache_hit_tokens`），避免主备切换后账本成本失真。
- **修复 `ToolFanout` 虚拟线程池化反模式**：
  - 将 `new ThreadPoolExecutor(..., Thread.ofVirtual().factory(), ...)` 替换为 `Executors.newVirtualThreadPerTaskExecutor()` + `Semaphore(concurrency)`（严格符合 JEP 444 且不触犯 `scripts/guard.sh` 的 `Executors.new*ThreadPool(` 规则）。
  - 对齐 `ReadBulkheads` Agent 并发预算（Phase 2 已提升 Agent Bulkhead 至 ≥ 8），消除并发预取/工具扇出时的自相争抢。

---

## 三、Part B：企业级中文分块混合 RAG 重构

### 1. [ARCH] Markdown 语义分块 + 报告转 Markdown Runbook 导入
- **当前缺陷**：2 万字运维手册整篇塞 1 条向量（超 8191 token 永久失败且无限重试），检索返回硬截断前 1500 字；`ReportKnowledgeService` 把原始 JSON 报告直接导入 `knowledge_entry.content` 污染检索。
- **目标设计**：
  - 新增 Flyway 迁移表 `knowledge_chunk`（`id uuid`, `entry_id uuid REFERENCES knowledge_entry(id) ON DELETE CASCADE`, `entry_version bigint`, `chunk_index int`, `heading_path varchar(500)`, `content text`, `char_count int`，索引 `(entry_id, chunk_index)` 及 GIN 检索索引）。
  - 实现轻量确定性 **Markdown 标题/段落语义分块器（`MarkdownChunker`）**：按 `#`/`##`/`###` 标题切分并保留面包屑路径 `heading_path`，单块目标 `500~800` 字符、相邻块重叠 `80~120` 字符；入库/更新 `knowledge_entry` 时在同一事务内重建对应 `knowledge_chunk` 行。
  - `ReportKnowledgeService` 导入历史诊断报告时，通过结构化渲染器把 `DiagnosticReport` 转为干净的 **中文运维复盘 Markdown**（症状、影响服务、根因结论、关键观测摘要、排查步骤与回滚预案，剔除无意义 UUID/JSON 噪声）。
  - `KnowledgeDiagnosticTools` 返回命中的 **Top-K 语义块（含标题路径与所属文档来源）**，不再截断整篇文档前 1500 字！

### 2. [ARCH] 可配置向量维度 + 蓝绿无中断重建 + 中文混合检索修复
- **当前缺陷**：
  - 向量列写死 `vector(1536)`，无法接入 `BGE-M3`（1024 维）等企业私有化中文 Embedding 模型；
  - 切换 Embedding 配置时执行 `DELETE FROM knowledge_vector`，导致全站向量检索黑窗真空期；
  - `KnowledgeService.terms()` 按空格切词导致连续中文关键词查询几乎失效，且 `source ILIKE` 绕过 `pg_trgm` 索引；
  - `HybridKnowledgeSearch` 每次查询都对全表跑 2 次 `COUNT(*)`。
- **目标设计**：
  - **可配置维度 + 蓝绿版本向量表**：
    - `knowledge_chunk_vector` 表主键设为 `(chunk_id, configuration_version)`，使用无固定维度限制的 `vector` 列配合表达式部分 HNSW 索引或支持常用维度（`1024` / `1536`）配置切换；
    - 切换 Embedding 模型/维度生成新 `configuration_version` 时，**不立即删除旧版本向量**！检索优先读当前 `configuration_version` 就绪的向量，在后台索引完成率达到 100% 前平滑保留旧版本回退或显式标注 `REINDEXING` 并自动降级混合关键词，新版本就绪后再异步清理过期版本向量，实现零黑窗切换。
  - **修复中文关键词检索**：
    - 将关键词检索拆分为对 `knowledge_chunk` 的 `heading_path || ' ' || content || ' ' || source` 建 `pg_trgm` GIN 索引；查询侧支持中文字符二元组（bigram）/ `word_similarity` 匹配（不再依赖空格分词），与向量 Top-20 做 RRF（`k=60`）融合，并按 `entry_id` 适度去重保证结果多样性。
  - **消除热路径 `COUNT(*)`**：移除 `HybridKnowledgeSearch` 每次检索的全表 `COUNT(*)`，改由 `KnowledgeIndexWorker` 异步维护轻量索引状态缓存/统计（TTL 15s）或单行状态表。

### 3. [BUG / ARCH] `KnowledgeIndexWorker` 多节点并发安全、批量 Embedding 与连接池复用
- **当前缺陷**：单线程逐条发 HTTP（`maxSegmentsPerBatch(1)`）、每次调用新建 `OpenAiEmbeddingModel` + `java.net.http.HttpClient` 无连接池、多节点无 `SKIP LOCKED` 重复计费、强制 `https://` 阻断内网 `http://` 私有化 Embedding、单条超长/毒化文档无限重试、共享 `Semaphore(2)` 导致后台建索引把线上查询挤成降级。
- **目标设计**：
  - **连接池复用与内网协议支持**：长生命周期单例 `HttpClient` 复用 TLS/HTTP 连接池，允许配置开启内网 `http://` 私有化 Embedding 端点（与 `RestModelTransport` 保持一致）。
  - **独立并发配额**：拆分后台建索引并发许可与线上查询并发许可，彻底隔离。
  - **多节点无冲突批处理 + 死信隔离**：`KnowledgeIndexWorker` 使用 `FOR UPDATE SKIP LOCKED` + 短期租约认领待向量化的 `knowledge_chunk` 批次（如每批 16～32 块），单次批量调用 `/v1/embeddings`；记录失败次数 `index_attempts` 与 `last_error`，连续失败达阈值标记为 `FAILED` 死信状态避免无限消耗 API 配额。

---

## 四、推荐垂直切片顺序（逐片红→绿）

1. **Slice 1（Agent 防幻觉漏洞 + 预取摘要内联）**：先写红灯测试复现“模型不调 `read_evidence` 直接引用预取 UUID 提交报告竟被接受” → 落地 `viewedEvidenceIds` 强校验 + 紧凑预取摘要内联（含变更事件与 ERROR Trace 预取）。
2. **Slice 2（附件发现、变更工具、多跳追踪与脱敏修复）**：先写红灯测试验证附件清单注入、`query_change_events`、A→B→C 两跳跨服务追踪、`ObservationRedaction` JSON 引号完整性 → 逐项实现并加固 `AttachmentService`。
3. **Slice 3（上下文重要度压缩 + 422 可恢复 + `tool_choice` + Failover + 虚拟线程）**：写红灯单测复现 422 杀死整次运行、备模型 400 拒绝 `thinking` 字段、FIFO 误踢最早根因证据 → 落地改造并改写 `ToolFanout`。
4. **Slice 4（Markdown 分块 + 报告转 Markdown 导入 + 中文检索）**：新增 `knowledge_chunk` 迁移与 `MarkdownChunker`，改造 `ReportKnowledgeService` 与中文 `pg_trgm` 检索（写中文无空格查询红灯测试 → 绿灯）。
5. **Slice 5（蓝绿版本向量 + 多节点批处理 Worker + 连接池复用）**：新增可配维度版本向量存储、`FOR UPDATE SKIP LOCKED` 批处理建索引、死信计数、独立查询/索引信号量与热路径去 `COUNT(*)`，补齐 Testcontainers 集成测试（`KnowledgeIndexIT` 验证模型切换无黑窗、多 Worker 不重复嵌入）。

---

## 五、验收标准（Completion Criteria — 全部勾选方可进入 Phase 5）

- [ ] 模型若未读某条证据（包括预取但未内联的证据）直接引用其 `evidenceId`，`RunEvidence.validate()` 必拒绝；预取摘要内联后正常故障场景可减少 ≥ 1 轮模型交互。
- [ ] Agent 初始上下文包含附件列表并支持 `list_attachments`、`query_change_events` 工具；支持经 BFS 授权的多跳（≤ 3 跳）跨服务 `search_traces`/`query_topology` 下钻；`ObservationRedaction` 脱敏 JSON 字符串后仍可被 Jackson 正常解析。
- [ ] `AGENT_TOOL_RESULT_LIMIT` 作为可恢复工具反馈交回模型收敛而非中断运行；`reportOnly` 携带 `tool_choice`；`DeepSeekDiagnosticModel` 切换 OpenAI 兼容备用端点不再发送 `thinking` 字段；`ToolFanout` 不再使用 `ThreadPoolExecutor` 池化虚拟线程。
- [ ] 长篇中文 Markdown Runbook 自动语义分块入库且支持 1024/1536 可配维度；报告转知识库产出干净中文 Markdown 而非原始 JSON；无空格中文关键词查询稳定命中相关分块；切换 Embedding 模型不清空在线向量，多节点 `KnowledgeIndexWorker` 无重复调用且复用长连接 `HttpClient`。
- [ ] `OpenApiContractTest`、`ArchitectureTest`、`scripts/guard.sh` 及完整 `scripts/verify.sh` 全绿；完成双轴自审并按中文格式提交。
