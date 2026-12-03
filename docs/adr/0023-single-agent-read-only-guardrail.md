# 单 Agent 与无状态只读护栏

本决策取代 [0014](0014-bounded-role-delegation.md)。诊断运行时不再包含嵌套 LLM 多角色委派，也不再在运行中轮询人工审批；每次诊断由一个受控 ReAct Agent 在任务租约内完成查询、证据关联与报告草拟。

工具集合是服务端只读白名单（观测/发现工具、`read_evidence`、`read_attachment`、历史参考工具 `search_knowledge`）与 `ToolPolicy` 的交集；策略只有 `AUTO` 与 `DENY` 两种结果，管理员不能通过策略扩大白名单。票 16 已重新开放 `search_knowledge`，其证据类型固定为 `REFERENCE`，不计作观测查询，也不能单独支撑 `CANDIDATES` 或 `NO_ANOMALY_OBSERVED`；`INSUFFICIENT_EVIDENCE` 可按需引用本运行历史知识说明缺失。`delegate_roles`、子执行记录、`RoleExecutorPool`、`RoleSettings` 及前端子角色展示均已删除。

每次工具执行前由 `ReadOnlyGuardrail` 做无状态校验：策略为 `DENY` 时拒绝；任何观测查询窗超过一小时、`query_logs` 的 `offset > 1000`、`aggregate_log_patterns` 未明确指定 `WARN`/`ERROR`/`FATAL` 时，返回结构化的 `executed:false`、工具名与改写提示，不执行查询、不写业务库、不保存证据。护栏不持有审批表、不等待、不消费一次性授权。工具执行仍要求当前租约 `active.run()` 有效，`read_evidence` 与 `read_attachment` 保持运行时本地处理。

原有的轮次/工具/字符预算、报告发布与 `AGENT_NO_QUERY`（每次运行至少执行一次真实观测查询）保持不变。运行中审批删除时，DB 基线中的 `tool_approval` 与 `agent_child` 表一度保留为未使用历史结构；票 32 已将它们连同其他死表从 V1 基线删除，现行代码与契约不再引用。处突动作的人工确认属于独立的双人审批流（票 17，见 [0018](0018-durable-simulated-action-intent.md)），其参数指纹与一次性消费语义不受本决策影响。
