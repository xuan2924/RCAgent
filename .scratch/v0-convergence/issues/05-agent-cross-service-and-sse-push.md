# 05: Agent 跨服务证据扩域、只读工具自愈与 SSE 混合推拉事件流

**What to build:** 主 Agent 与子角色在诊断过程中能够先调用指标发现工具查看真实指标序列，并根据已保存的调用链或服务依赖拓扑中无歧义的跨服务调用关系，在原任务时间窗口内顺藤摸瓜查询上下游关联服务的日志与指标；当只读查询工具遇到参数错误或短暂异常时，模型能收到结构化错误提示并调整参数继续排查；同时浏览器通过“事务提交后 Redis Pub/Sub 唤醒 + PG 游标串行追赶 + 低频兜底”实时接收运行事件流。

**Blocked by:** 01 — HTTP 采集令牌桶限流与观测目录发现；03 — 隔离诊断工作区严格离线收敛与读写审批分级。

**Status:** ready-for-agent

- [ ] 移除 `AgentMapper` 与 `ChildMapper` 中的 SQL `JOIN`，改为通过单表查询 `diagnosis_task` 核对 `completed_run` 与子执行任务归属；展开 `agent/` 包内核心类的压缩代码排版。
- [ ] 在 `ToolDefinitions` 与 `MultiSignalDiagnosticTools` 中新增 `list_metrics` 工具（复用 `01` 的指标序列目录查询）；根据 `03` 的工作区启用状态动态决定是否向模型提供 `workspace` 工具。
- [ ] 在 `RunEvidence` 中独立维护可查询服务集合 `investigationServices`：仅从当前运行已持久化保存的 `get_trace` 或 `query_topology` 结果中，沿以任务初始服务为根、无歧义且保留的跨服务父子 `Span` 边派生关联服务（严格排除 `conflictingVariants` 冲突版本与孤立节点，限制集合上限如 20 个并记录来源 `evidenceId`）；允许 `query_logs`、`query_metrics`、`list_metrics` 传入可选 `service` 参数并由 `RunEvidence.requireQueryableService(service)` 强制校验，查询时间窗口始终锁定为原任务窗口。
- [ ] 在 `DiagnosticRuntime` 中为无副作用的只读工具建立有界错误结果返回机制：参数无效或下游查询暂不可用时，封装结构化 `TOOL_ERROR` 消息返回给模型自纠（消耗原有轮次与工具调用预算，且不记为 `hasObservations=true` 观测证据）；租约丢失（`LEASE_LOST`）、取消中断与安全拒绝仍立即终止运行。
- [ ] 在保持 `MyBatisAgentJournal` 写入事件时锁定 `diagnosis_task` 行以保证同任务事件序号严格按提交顺序递增的前提下，通过 `@TransactionalEventListener(phase = AFTER_COMMIT)` 向单一固定 Redis Pub/Sub 频道异步发送 `taskId` 唤醒信号（发送失败仅记录降级日志，不影响已提交事务）；`AgentEventStreams` 对每个连接采用单串行 Drain（含 `dirty + scheduled` 防丢尾部唤醒、满 100 条连续翻页追赶、10 秒低频 PG 兜底与 Redis 故障自动退化纯 PG 补扫）。
- [ ] 测试覆盖无 `JOIN` 报告读取、指标发现工具调用、跨服务扩域正反例（冲突 Span 版本与孤立节点拒绝扩域、有效父子 Span 边允许扩域）、只读工具错误自愈与预算扣减、以及 SSE 的事务回滚不通知、提交后唤醒、>100 条连续追赶、慢客户端隔离与 Redis 故障兜底。
