# 05: Agent 跨服务证据扩域、只读工具自愈与 SSE 混合推拉事件流

**What to build:** 主 Agent 与子角色在诊断过程中能够先调用指标发现工具查看真实指标序列，并根据已保存的调用链或服务依赖拓扑中无歧义的跨服务调用关系，在原任务时间窗口内顺藤摸瓜查询上下游关联服务的日志与指标；当只读查询工具遇到参数错误或短暂异常时，模型能收到结构化错误提示并调整参数继续排查；同时浏览器通过“事务提交后 Redis Pub/Sub 唤醒 + PG 游标串行追赶 + 低频兜底”实时接收运行事件流。

**Blocked by:** 01 — HTTP 采集令牌桶限流与观测目录发现；03 — 隔离诊断工作区严格离线收敛与读写审批分级。

**Status:** resolved

## Answer

- `AgentMapper.finalReport(UUID)` 保持兼容 default 方法：先读取已完成运行身份，再按任务/运行读取报告；子执行一次查记录、一次查数据库时钟校验的活跃租约，Java 层映射 `INTERRUPTED`。两个 Mapper 均无 SQL JOIN。
- 新增 `list_metrics`，复用 `ObservationDiscovery`；未知指标目录不调用要求已知指标名的 readiness 探针，明确输出 `NOT_CHECKED`。生产模型和子角色允许工具集合在 workspace 禁用时移除该工具，执行入口仍拒绝禁用工作区。
- CONFIRM 工作区审批使用 `WorkspaceService.parse` 的真实操作区分 READ/LIST 与 WRITE/SHELL；DENY 始终拒绝，显式 AUTO 按本任务书放行，不再静默改写为 CONFIRM。删除旧 networkTarget Schema，透传知识检索覆盖/降级原因。
- `RunEvidence` 从保存后的结构化、保留图派生服务范围，不读取 `Result.services` 作为授权；Trace 仅采用无冲突且重建保留的父边，拓扑仅沿保留边从任务服务连通扩域，上限 20。Runtime 统一校验可选 service，再传入核定 TaskView，时间窗口不变；直接调用适配器仍不能接受任意扩域参数。
- 只读参数错误、存储繁忙/暂不可用返回结构化 TOOL_ERROR 并消耗原有预算，不保存有效证据；租约、取消、权限、范围和审批拒绝不吞掉。模型可以修正无效 JSON 后继续查询并完成报告。
- 保留任务行锁和锁后时钟复查。事务内发布 TaskEventCreated，AFTER_COMMIT 才本地唤醒并异步发布 Redis taskId；固定共享频道/容器，通知线程与队列有界，失败仅告警、保留 PG 路径。每个订阅串行 dirty/scheduled drain，100 条翻页、每轮最多 4 页，16 个连接/独立 drain 容量、10 秒 PG 兜底，销毁时释放资源。
- 展开 agent 主代码和测试的压缩排版，保留租约、预算与安全不变量注释。无新依赖，无边界外文件修改。

### Verification

- `mvn -f backend/pom.xml test`：**385 tests，0 failures，0 errors，0 skipped**，含 `ApplicationWiringTest` 3 项全部通过。
- 新增/更新测试覆盖单表报告读取与子执行映射、指标发现、有效/冲突/孤立节点扩域、20 服务上限、原窗口分发、只读错误自纠与预算、安全异常透传、模型工具隐藏、工作区读写审批、事务回滚不通知/提交后通知、Redis 发布失败降级、200 条追赶、并发尾部唤醒不丢、慢订阅隔离及 10 秒无通知 PG 兜底。
- `git diff --check` 通过。验证使用确定性替身及 Spring 事务同步测试，未宣称真实 PostgreSQL/Redis 集群并发验证；未启动容器、性能测试或故障演练，无新增测试专用容器/卷需要清理。
- 按任务书边界不修改 `map.md`，由 lead 汇总更新。

- [x] 移除 `AgentMapper` 与 `ChildMapper` 中的 SQL `JOIN`，改为通过单表查询 `diagnosis_task` 核对 `completed_run` 与子执行任务归属；展开 `agent/` 包内核心类的压缩代码排版。
- [x] 在 `ToolDefinitions` 与 `MultiSignalDiagnosticTools` 中新增 `list_metrics` 工具（复用 `01` 的指标序列目录查询）；根据 `03` 的工作区启用状态动态决定是否向模型提供 `workspace` 工具。
- [x] 在 `RunEvidence` 中独立维护可查询服务集合 `investigationServices`：仅从当前运行已持久化保存的 `get_trace` 或 `query_topology` 结果中，沿以任务初始服务为根、无歧义且保留的跨服务父子 `Span` 边派生关联服务（严格排除 `conflictingVariants` 冲突版本与孤立节点，限制集合上限如 20 个并记录来源 `evidenceId`）；允许 `query_logs`、`query_metrics`、`list_metrics` 传入可选 `service` 参数并由 `RunEvidence.requireQueryableService(service)` 强制校验，查询时间窗口始终锁定为原任务窗口。
- [x] 在 `DiagnosticRuntime` 中为无副作用的只读工具建立有界错误结果返回机制：参数无效或下游查询暂不可用时，封装结构化 `TOOL_ERROR` 消息返回给模型自纠（消耗原有轮次与工具调用预算，且不记为 `hasObservations=true` 观测证据）；租约丢失（`LEASE_LOST`）、取消中断与安全拒绝仍立即终止运行。
- [x] 在保持 `MyBatisAgentJournal` 写入事件时锁定 `diagnosis_task` 行以保证同任务事件序号严格按提交顺序递增的前提下，通过 `@TransactionalEventListener(phase = AFTER_COMMIT)` 向单一固定 Redis Pub/Sub 频道异步发送 `taskId` 唤醒信号（发送失败仅记录降级日志，不影响已提交事务）；`AgentEventStreams` 对每个连接采用单串行 Drain（含 `dirty + scheduled` 防丢尾部唤醒、满 100 条连续翻页追赶、10 秒低频 PG 兜底与 Redis 故障自动退化纯 PG 补扫）。
- [x] 测试覆盖无 `JOIN` 报告读取、指标发现工具调用、跨服务扩域正反例（冲突 Span 版本与孤立节点拒绝扩域、有效父子 Span 边允许扩域）、只读工具错误自愈与预算扣减、以及 SSE 的事务回滚不通知、提交后唤醒、>100 条连续追赶、慢客户端隔离与 Redis 故障兜底。
