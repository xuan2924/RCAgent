# 源码走读 03：知识库、任务附件与模拟恢复闭环

> 阅读目标：看懂知识混合检索与单账本向量协调、PG 只读文本附件，以及“模拟动作成功 ≠ 观测已恢复”的双段设计。

## 1. 知识库与 Hybrid RAG

| 顺序 | 路径 (`backend/src/main/java/io/rcagent/knowledge/`) | 职责与核心看点 |
|---|---|---|
| 1 | `KnowledgeService.java` / `KnowledgeMapper.java` | 知识条目显式增删改（报告不会自动入库）；`KnowledgeEntry` 更新/删除时通过 PostgreSQL 触发器自动清理失效向量。 |
| 2 | `EmbeddingService.java` / `EmbeddingMapper.java` | **单账本协调**：`embedding_request` 是唯一执行账本（部分唯一索引保证全局最多一个 `RUNNING`）。接受请求与发布向量分别在短事务内加锁核对配置版本与条目版本，外部 Embedding HTTP 请求放在事务外。超时由管理员显式恢复为 `UNCERTAIN`，不自动重放计费。 |
| 3 | `HybridKnowledgeSearch.java` / `QueryEmbeddingHttp.java` | 关键词与 pgvector 余弦相似度分别召回，按 `sum(1 / (60 + rank))` 做内存 RRF 融合；查向量 2.5s 超时或服务不可用时自动降级为纯关键词检索，单表按 ID 批量加载并二次核对版本。 |

## 2. 任务级只读文本附件

| 顺序 | 路径 (`backend/src/main/java/io/rcagent/attachment/`) | 职责与核心看点 |
|---|---|---|
| 1 | `AttachmentService.java` / `AttachmentMapper.java` | 附件存于 PG `task_attachment`：类型白名单（`text/*`、JSON、NDJSON）、单个 ≤ 1 MiB、同任务文件名唯一，超限分别返回 `ATTACHMENT_TOO_LARGE`(413) / `ATTACHMENT_TYPE_UNSUPPORTED`(415) / `ATTACHMENT_DUPLICATE`(409)。 |
| 2 | `AttachmentDiagnosticTools.java` | Agent 只读工具 `read_attachment`：严格校验参数，单次 ≤ 8000 字符并返回 `nextOffset`，输出先脱敏；结果来源 `TASK_ATTACHMENT`，`hasObservations=false`，由运行时保存为本运行证据。 |
| 3 | `AttachmentController.java` | 上传（multipart，需 CSRF，上传者取认证主体）与元数据列表，响应不含正文。系统不执行任何脚本，也不挂载 `docker.sock`。 |

## 3. 模拟修复与独立恢复校验

| 顺序 | 路径 (`backend/src/main/java/io/rcagent/remediation/`) | 职责与核心看点 |
|---|---|---|
| 1 | `RemediationService.java` / `HttpMockControl.java` | 仅在任务 `COMPLETED` 且报告已发布后允许管理员确认预定义动作 `RESTORE_MOCK_OUTPUT`。先落库唯一动作意图，再在事务外调用 `mock-source` 控制接口；网络不确定记为 `UNCERTAIN`，不换 ID 盲目重放。 |
| 2 | `VerificationWorker.java` / `RecoveryObservation.java` / `VerificationMapper.xml` | 回执拿到目标 `epoch/revision` 后，等待 `settle(5s) + observation(60s) + grace(20s)`，再用 `MetricQueries.queryBatch` 批量重查 `mock-orders` / `mock-gateway` 的真实请求量、错误率、连接池等待等指标，输出逐项 `CriterionResult` 和最终结论（`SIMULATED_RECOVERED` / `NOT_RECOVERED` / `INSUFFICIENT_DATA`）。`VerificationMapper.xml` 采用显式列清单防物理列序错位，并在 `claimRecheck` 与 `expire` 时原子清空历史 `observations`/`verdict`/`reason`/`checked_at`。 |
