# 阶段 5 后续演进指南与硬契约速查

> 本文档保留阶段 5 加固收敛后**仍对后续开发、实验与上线前验收有效**的内容。已交付的 12 项重构历史见 [阶段 5 演进复盘](../evolution/stage-5-hardening.md)，实证数据见各证据包目录。

---

## 1. 当前唯一待闭环的未竟事项

### 1.1 在线大模型留出集配对评测与人工盲审（`NOT_RUN_PENDING_LIVE_MODEL`）

确定性规则基线已离线跑通（12 视图 × 3：消融 18/18、留出 18/18），**默认单 Agent 与隔离多角色对照**尚待注入在线模型密钥并在隔离环境执行。详细步骤与复验约束见 [冻结世界留出评测说明](../evidence/stage-5/holdout-eval/README.md)。

- **必须满足的执行前提**：
  1. 预置两套完全隔离的本机后端部署，分别关闭与开启 `rcagent.agent.allow-delegation`（均保持 `interactive-approval=false`），使用相同模型版本、工具策略、角色上限与共享总预算。
  2. **ClickHouse 冻结库只读路由**：当前原型后端固定发送 `database=rcagent`；在离线/隔离评测中，必须通过独立隔离环境或只读 ClickHouse 路由将查询映射到 `EVAL_CH_DATABASE`（格式固定 `rcagent_eval_*`，禁止指向开发库）。
  3. 通过环境变量注入 `EVAL_AUTHORIZED=yes`、`EVAL_FROZEN_ISOLATED=yes`、`EVAL_MODEL_VERSION`、`EVAL_SINGLE_URL`、`EVAL_MULTI_URL`、`EVAL_ADMIN_PASSWORD`、`EVAL_CH_DATABASE` 后运行：
     ```sh
     node checks/evaluation/paired-eval.mjs --mode all
     ```
  4. **人工盲审**：在已封存盲包 `docs/evidence/stage-5/holdout-eval/rule/blind-packets.json` 与 `blind-review.csv` 的**副本**上由两位审阅者独立登记分歧与理由，不修改原始 `SHA256SUMS` 封存件。

---

## 2. M4 演进接缝与解冻门槛（未达条件前保持冻结）

| 能力域 | 当前默认状态 | 重新启用 / 投入开发的硬门槛 |
|---|---|---|
| **离线工作区沙箱** | 冻结关闭（`WORKSPACE_ENABLED=false`） | 先完成资源创建状态机 `NOT_SUBMITTED / SUBMITTED_UNKNOWN / BOUND_ID` 拆分，并证明「执行后果未知、容器/卷已清理、人工已结案」三件事可同时成立。 |
| **多角色默认入口** | 关闭（`rcagent.agent.allow-delegation=false`） | 仅在隔离 `paired-eval.mjs` 留出集实测证明相对默认单 Agent 有明确质量或成本收益后，才考虑放开默认入口。 |
| **竞争假设与判别查询** | 保留 `CaseBundle`、`DiagnosticModel`/`DiagnosticTools`、`scorer.mjs` 接缝 | 至少出现两个独立坏例证明瓶颈是“缺下一条判别查询”（而非采集或投影缺数据），再做离线对照实验；未离线击败基线前不替换 `DiagnosticRuntime` 主循环。 |
| **长结果分页（`get_trace`）** | 保留 `scope_json` 与截断标记 | 若留出案例反复表明末尾 30 项展示裁剪直接改变最终根因结论，仅给 `get_trace` 增加有界分页/快照寻址，不把工具改造成通用查询语言。 |
| **失败模拟预案沉淀** | 仅保留 `(task, run, action, epoch, revision, verification)` 来源关系 | 积累足够可比较失败样本后仅做只读案例投影；禁止把 `NOT_RECOVERED` 自动翻译为根因证伪，也不自动写回知识库。 |

---

## 3. 阶段 5 固化的硬契约红线（后续改动不可破坏）

### 3.1 受理与输入快照（`V21` / `V22`）
- **手动幂等先于限流与配额**：`POST /api/tasks` 强制校验 `(created_by, request_id)` 与载荷 `request_digest`；同键同载荷直接返已有任务（不扣配额），同键异载荷返 `409 TASK_IDEMPOTENCY_CONFLICT`。
- **告警不可变分批真值表**：取消跨批次 `LINK_EXISTING` 与 `COOLDOWN` 吞并，运行时仅直读任务固化的不可变 `input_snapshot`，不 JOIN 可变 `alert_record`：
  - 重复 `eventId` → 仅增投递计数，`Item.taskId = null`；
  - `RESOLVED` / 旧周期 / 同 `(alertId, startsAt)` 仅改 `annotations`（`ANNOTATIONS_ONLY`） / 缺 `service` → 只归档不建单，`Item.taskId = null`；
  - 本批新有效 `FIRING` → 仅在同一接收事务内按组最多 8 条切包（9 条得 `8 + 1`），`Item.taskId` 只指向事件实际落入的新建任务。

### 3.2 PG 调度与有界准入（`V23`）
- **唯一加锁顺序**：事务 1 按主键升序 upsert `alert_group` → `alert_record` → `alert_event`；事务 2 先取 `diagnosis_admission` advisory lock，再按 `id` 升序插入 `diagnosis_task`，随后升序 upsert `alert_group`、`alert_record`，最后按 `(task_id, event_id)` 升序追加 `task_alert_context`（见 ADR 0010）。
- **到达方式无关性（I5）**：重复、乱序、拆批、合批下告警/事件状态与各时间戳一致；`deliveries` 等于实际收到的投递次数（重投累加）；`task_id` 只在重复与乱序下比较，合批与拆批的差异由 ADR 0010 解释。
- **准入上限与排期语义**：本地槽位 `Semaphore` 预占后才开事务领取；全局合法活跃租约 `<= 2`（`claim` 用 `clock_timestamp()`）；未结任务按来源隔离留位不互借（手动 `<= 8` 超额 `429`，告警 `<= 56` 需建单超额时整批回滚返 `503`）；排队过期（`queue_deadline_at <= clock_timestamp()`）显式转 `FAILED / QUEUE_TIMEOUT`，重试绝不刷新该期限；诊断侧不再保留 Kafka listener 或 Outbox 写入。

### 3.3 Agent 账本、只读安全与独立评测（`V24` / `scorer.mjs`）
- **审计不等于执行许可**：`agent_model_invocation` 在每次模型请求前先记 `STARTED`，返回或中断后无租约围栏单次更新 `COMPLETED` / `FAILED` / `USAGE_UNKNOWN`；迟到回执绝不能借此写证据或发布报告。
- **零等待只读与唯一身份**：默认 `allow-delegation=false`、`interactive-approval=false`；风险参数与单次查询超 1h 子窗零等待返回结构化 `executed: false`；每次工具调用贯穿内部唯一 `invocation_id` 与结构化 `scope_json`。
- **评测反幻觉红线**：`CaseBundle` 彻底剥离 `mock.revision`、`mock.scenario.revision`、JVM 噪声及非连接池故障误挂的连接池属性；共同 504 / 超时日志不算支持证据，第 31 个 Span 不可见时诚实拒答得分高于硬猜，慢下游不奖励编造不存在的服务端实例。

---

## 4. 阶段 5 实证归档入口

- **真容器 9 窗口故障与并发对抗矩阵（Ticket 09）**：[docs/evidence/stage-5/fault-matrix/README.md](../evidence/stage-5/fault-matrix/README.md)
- **冻结世界消融、留出集与独立评分器（Ticket 10 / 11）**：[docs/evidence/stage-5/holdout-eval/README.md](../evidence/stage-5/holdout-eval/README.md)
- **低资源双链开环压测与 JFR/PG/CH 剖析（Ticket 12）**：[docs/evidence/stage-5/perf-profiling/README.md](../evidence/stage-5/perf-profiling/README.md)

---

## 5. 门栏冻结的架构违反（7 处，待还账）

`backend/src/test/resources/archunit_store/` 冻结了两条 ArchUnit 规则下的 7 处现存违反。门栏允许它们暂时存在，但不允许重新冻结；每修一处，下一次 `ArchitectureTest` 运行会把它从 store 中移除，随改动一起提交。

| 规则 | 违反 |
|---|---|
| Controller 不得依赖基础设施适配器 | `AgentController`、`VerificationController`、`RecoveryController`、`AttachmentController` 直接注入或持有 Mapper/账本适配器 |
| Controller 不得返回或接收 Mapper 行类型 | `AgentController.invocations`、`EmbeddingController.configure`、`EmbeddingController.status` |

修复方向：为每个 Controller 抽取窄端口与 DTO，保持短事务与原子 SQL 不拆分；改完运行 `mvn -f backend/pom.xml test -Dtest=ArchitectureTest` 确认基线收缩，再跑 `scripts/guard.sh --all` 与 `scripts/verify.sh`。禁止用 `freeze.refreeze` 或新增 store 条目“消除”违反。
