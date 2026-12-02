# 领域术语表

- **诊断任务（Diagnosis Task）**：针对指定服务、现象和 UTC 时间窗口的一次独立故障调查。任务状态（如 `QUEUED`/`RUNNING`/`COMPLETED`/`FAILED`）只表示调查进度，不直接等同业务服务本身是否健康。
- **告警（Alert）**：同一来源与完整标签身份下的异常通知归档对象。告警是否 `resolved` 与关联诊断是否完成分别管理。
- **告警发生周期（Occurrence）**：同一告警自某次开始时间起的一次发作周期；迟到的通知沿用源发生时间归入对应周期。
- **诊断冷却（Cooldown）**：同一告警分组在冷却窗内暂缓新建诊断任务，但仍归档通知并把上下文并入已有运行中任务。
- **入库水位（Ingestion Watermark）**：消费者按分区记录已成功入库的时间水位；查询把窗口末端与水位比较，落后超过阈值标记 `INGESTION_LAGGING`，用于区分“异步数据尚未落库”和“确实没有异常”，不做等待式就绪探测。
- **指标序列（Metric Series）**：由服务、实例、指标名、类型（`GAUGE`/`COUNTER`）、单位和完整排序标签共同唯一标识的一组指标样本。
- **调用链与拓扑（Trace & Topology）**：依据 `trace_id`、`span_id`、`parent_span_id` 从已观测 Span 重建的调用树及跨服务无歧义父子边聚合图，受尾部采样策略和查询窗口限制。
- **单 Agent 只读护栏（Read-Only Guardrail）**：每次工具执行前的无状态服务端校验。策略 `DENY`、观测查询窗超过一小时、日志 `offset > 1000`、日志模式扫描未指定 `WARN`/`ERROR`/`FATAL` 时直接返回结构化 `executed:false` 与改写提示，不执行、不写库；不包含等待或审批状态。
- **工具策略（Tool Policy）**：管理员对已注册只读工具配置的 `AUTO`/`DENY` 集合，与固定只读白名单取交集；不能借此开放白名单外的工具或副作用。
- **运行（Run）**：一次 `lease_token` 领取对应的诊断执行。运行内写入以租约令牌与 `RUNNING` 状态为条件；租约中断后的重试开启全新运行，不复用旧运行的查询证据或对话。
- **阶段一预取（Phase 1 Prefetch）**：诊断开始时确定性并行执行的日志、指标目录与调用链三类只读查询；结果带工具调用身份保存为本运行证据，计入“至少一次真实观测查询”，但不代表数据完整。
- **报告提交（submit_report）**：模型提交结构化诊断报告的原生工具。报告不接受自由文本提取；结构或引用校验失败以结构化工具反馈返回，模型可在剩余预算内修正。
- **证据（Evidence）**：每次运行（以 `lease_token` 标识的 `runId`）内通过真实查询或工具保存、带有来源与观测范围的可引用材料；报告只能引用本运行已保存证据，任一外借引用即整份拒绝。
- **模拟阶段（Mock Phase）**：`mock-source` 当前用于合成观测的配置状态，包括正常基线 `NORMAL` 与五类预设场景：`POOL_TIMEOUT`、`DOWNSTREAM_SLOW_CASCADE`、`ERROR_SPIKE_BAD_DEPLOY`、`CPU_THROTTLE_PRESSURE`、`HEALTHY_NOISE_TRAFFIC`。
- **处突审批（Remediation Approval）**：针对已发布报告的一次预定义动作申请。`OPERATOR` 发起，另一位 `APPROVER` 审批，审批人不能是申请人；等待期间只保留数据库状态，不占用线程、事务或连接。
- **动作指纹（Action Fingerprint）**：对动作代码与规范化参数计算的 SHA-256。审批绑定该指纹，审批后修改参数会失配并被拒绝。
- **一次性消费（One-shot Consume）**：`APPROVED → CONSUMED` 的条件更新，同一审批被并发消费时只有一个请求成功，保证一次审批最多下发一次。
- **动作下发（Action Dispatch）**：审批通过后 `ActionDispatcher` Webhook 向外部动作接收方发起的一次调用；只有回执确认才记 `DISPATCHED`，结果不确定记 `UNCERTAIN` 且不自动重放。
