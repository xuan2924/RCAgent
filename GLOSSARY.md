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
- **证据（Evidence）**：每次运行（以 `lease_token` 标识的 `runId`）内通过真实查询或工具保存、带有来源与观测范围的可引用材料。
- **模拟阶段（Mock Phase）**：`mock-source` 当前用于合成观测的配置状态，包括正常基线 `NORMAL` 与五类预设场景：`POOL_TIMEOUT`、`DOWNSTREAM_SLOW_CASCADE`、`ERROR_SPIKE_BAD_DEPLOY`、`CPU_THROTTLE_PRESSURE`、`HEALTHY_NOISE_TRAFFIC`。
- **模拟恢复校验（Recovery Observation）**：管理员确认预定义模拟预案（`EXPAND_DB_POOL`、`ISOLATE_SLOW_DOWNSTREAM`、`ROLLBACK_BAD_DEPLOY`、`RELIEVE_CPU_THROTTLE` 或兜底 `RESTORE_MOCK_OUTPUT`）并收到控制面回执后，校验器在独立观察窗口内重查后续真实指标，综合请求量、错误率与连接池压力给出 `SIMULATED_RECOVERED`、`NOT_RECOVERED` 或 `INSUFFICIENT_DATA` 结论。
