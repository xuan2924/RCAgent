# 阶段 5：控制面收回 PG、可归因取证与可证伪自证

> **核心目标**：聚焦“从受理到发布都能对账的任务引擎”与“能区分答对、猜中与证据不足的取证评测”两个工程深水区，卸掉不必要的线上运维复杂度，通过真实容器对抗矩阵、冻结世界留出评测与低资源双链压测验证系统边界。

---

## 1. 受理幂等与 PG 任务引擎（`V21`–`V23`）

1. **手动建单全栈幂等（`V21__manual_task_idempotency.sql`）**：
   - `diagnosis_task` 新增可空 `request_id`、`request_digest` 与按操作者局部唯一索引；`TaskService.create()` 将幂等查重放在限流与配额之前，同键同规范化载荷返回既有任务，同键异参返回 `409 TASK_IDEMPOTENCY_CONFLICT`，并发碰撞后在事务外回查已提交记录。
   - 前端 `TaskForm.vue` 为草稿绑定稳定 `requestId`（失败复用、编辑或成功后轮换），`eval.mjs` 每次实验传独立 UUID。
2. **告警不可变分批与输入快照（`V22__immutable_task_input_snapshot.sql`）**：
   - 取消跨批次 `LINK_EXISTING` 与 `COOLDOWN` 合并；仅在同一接收事务内按 `groupId` 将本批新有效 `FIRING` 每 8 条切包建单（9 条得 `8 + 1`），`AlertTaskPolicy` 对重复、旧周期、`RESOLVED`、同周期仅改 `annotations`（`ANNOTATIONS_ONLY`）与缺服务事件严格只归档并返回 `Item.taskId = null`。
   - 受理时将固定 UTC 窗口与事件快照写入 `input_snapshot`/`input_digest`，`DiagnosticRuntime` 开局直接展开快照，不再 JOIN 可变的 `alert_record`。
3. **一步切换 PostgreSQL 任务队列与有界准入（`V23__pg_task_queue_and_admission.sql`）**：
   - 彻底移除诊断控制面的 `KafkaTaskWorker`、`OutboxPublisher`、三处写 `task_outbox` 逻辑与手动诊断 Redis 令牌桶（遥测数据面 Kafka 与 `RedisIngestionLimits` 保持不动）。
   - 新增单行准入锁表 `diagnosis_admission_guard`、`source_type`、`queue_deadline_at` 与局部索引。`PgTaskWorker` 先通过本地 `Semaphore` 预占槽位，再开短事务清理过期 `QUEUED`（`FAILED / QUEUE_TIMEOUT`，重试不刷新期限）、核验合法活跃租约 `< 2` 后以 `clock_timestamp()` 领单提交，并在事务外执行 `TaskExecution.executeClaimed()`；手动（`<= 8`，超额 `429`）与告警（`<= 56`，需建单超额时整批回滚返 `503`）统一按 `alert_ingestion_guard → diagnosis_admission_guard → diagnosis_task(id ASC)` 加锁。

---

## 2. 默认降险、调用账本与可归因证据（`V24`）

1. **指标身份防静默截短合并**：
   - 移除 `deploy/otel/collector.yml` 指标入 Kafka 前的 `truncate_all(attributes, 256)` 并将 `prometheus.yml` 标签值上限对齐 256；`OtlpMetrics` / `KafkaBatches` 改为按单条 datapoint 粒度校验隔离超界项进 `.invalid`，同批合法指标正常写入 ClickHouse。
2. **默认单 Agent 只读与零等待拒批**：
   - `AgentMode` 默认 `allow-delegation=false`、`interactive-approval=false`：默认工具集收敛为服务端只读观测白名单（9 个 ClickHouse 工具 + `read_evidence`）与 `ToolPolicy` 交集，系统提示词按实际目录动态拼接。
   - 高风险参数（`offset > 1000`、非 `WARN/ERROR/FATAL` 模式聚合、共用 `ObservationWindow` 判定的超 1 小时单次工具实际子窗）零执行、零审批写库、零阻塞睡眠，直接向模型返回结构化 `executed: false` 以便改写安全查询。
   - 修复前端 `LogsView.vue` 路由跳转丢失 `severity` 及 `timeline.ts` 同 `call_0` 跨角色串线问题。
3. **无业务写权调用账本与协议回放（`V24__agent_invocation_ledger_and_evidence_scope.sql`）**：
   - 新增 `agent_model_invocation` 与精简 `agent_run_manifest`，为 `agent_evidence`/`agent_event` 补充 `invocation_id` 与 `scope_json`。模型调用前记 `STARTED`，返回或失租迟到后在独立无租约围栏短事务内单次记 `COMPLETED`/`FAILED`/`USAGE_UNKNOWN`，严禁借此获取写证据或发布报告权限；工具调用全程携带唯一 `invocation_id` 与实际子窗/基线双窗/标签选择器元数据，前端同步补齐展示与标签筛选。
   - 测试侧 `ProtocolReplay` 实现脱敏合成轨迹 10 次确定性回放、零外部副作用，生产入口缺少 `RCAGENT_MODEL_API_KEY` 时仍明确报 `DIAGNOSTICS_NOT_CONFIGURED`。

---

## 3. 真实容器对抗、冻结世界评测与低资源剖面

- **真容器故障与并发矩阵（`FaultMatrixIT`）**：在隔离一次性 PG17、ClickHouse 25.3、Kafka 4、Redis 7 中对 9 类关键竞争窗口各跑 10 次加 2 项恢复对照共 92 条试验（含旧 Worker 跨过 2s 真实 PG 壁钟租约复活写证据/草稿/发布均被拦为 0、错预案 `APPLIED + NOT_RECOVERED`、缺样本 `INSUFFICIENT_DATA`），详见 [fault-matrix/README.md](../evidence/stage-5/fault-matrix/README.md)。
- **冻结世界评测与独立评分器（`checks/evaluation/`）**：构建 6 视角可控消融 + 6 个拓扑隔离留出案例（含第 31 个 Span 投影截断负例）与无 LLM 裁判 `scorer.mjs`，彻底剔除 `mock.revision`、JVM 噪声与误挂连接池属性；离线确定性规则基线在消融 18/18、留出 18/18 全过，撒网全列与共同症状硬猜均被判负。在线单/多角色实跑与人工盲审待配齐模型密钥与隔离库只读路由，详见 [holdout-eval/README.md](../evidence/stage-5/holdout-eval/README.md)。
- **低资源轻量开环压测（`checks/performance/`）**：在低资源 Compose + 专用 TLS 替身模型中完成低/近/高三档压测、JFR、PG `EXPLAIN` 与 CH 扫描量采样，证实当前瓶颈在诊断队列（`350ms` 轮询约 `2.86/s`）而非日志接入；实测将轮询缩至 `100ms` 后尾延迟与发压跳过恶化，按实证未采纳该改动，详见 [perf-profiling/README.md](../evidence/stage-5/perf-profiling/README.md)。

> 阶段 5 保留的未竟事项、M4 门槛与硬契约清单见 [阶段 5 后续演进指南](../plans/stage-5-followups.md)。
