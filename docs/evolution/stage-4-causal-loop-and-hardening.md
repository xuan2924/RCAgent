# 阶段 4：调查能力解绑、因果闭环与深度审查加固

> **核心目标**：扭转早期“控制面围栏极厚、调查面手脚受限、模拟恢复像万能开关”的结构失衡；通过两轮高强度架构与代码审查，修掉阻断启动的迁移冲突与逻辑穿帮点，把系统收敛为真正可下钻、可鉴别诊断、可证伪错误预案的内部预研原型。

---

## 1. 打破“日志喂饭 + 万能复位”的假闭环

1. **去剧透的同症不同因靶场（`ScenarioGenerator`）**：
   - 移除 4 类故障日志中的直白根因描述：`POOL_TIMEOUT`、`DOWNSTREAM_SLOW_CASCADE`、`CPU_THROTTLE_PRESSURE` 统一输出模糊的网关 `HTTP 504` 与订单 `exceeded 2500ms processing deadline` 表层日志，迫使 Agent 必须结合 Trace 子 Span（`connection.acquire` / `HTTP mock-inventory` / `compute.order`）与指标完成鉴别诊断。
   - `ERROR_SPIKE_BAD_DEPLOY` 新增按 `version=v1/v2` 分群的 `mock.release.error_ratio` 指标，支撑按标签下钻对照。
2. **分故障定向模拟预案（`V20` + `MockControl` + `RemediationService` + `RemediationPanel`）**：
   - 将单一的 `RESTORE_MOCK_OUTPUT` 扩展为 5 个封闭预定义动作：`EXPAND_DB_POOL`、`ISOLATE_SLOW_DOWNSTREAM`、`ROLLBACK_BAD_DEPLOY`、`RELIEVE_CPU_THROTTLE` 与兜底 `RESTORE_MOCK_OUTPUT`（由 `V20__targeted_remediation_actions.sql` 扩展表约束）。
   - 控制面新增 `POST /api/mock/remediate`：若所选预案与当前真实故障不匹配（如对下游慢执行连接池扩容），控制面依然返回 `APPLIED` 并递增 `revision`，但底层故障继续保持激活，由 `VerificationWorker` 在独立观察窗口重查 ClickHouse 后客观判定 `NOT_RECOVERED`——真正打通 `APPLIED ≠ RECOVERED` 的因果验证。
   - 收紧 `MockControl` 契约：默认 `execute(...)` 不再静默降级为 `restore`；回执校验按动作区分（`RESTORE_MOCK_OUTPUT` 仍须校验 `phase == NORMAL`，定向动作校验 `revision + 1` 与 `changed`）。

---

## 2. 解开 Agent 调查与人机协作枷锁

1. **指标多维下钻与子窗口（`MetricQuery` / `ClickHouseMetrics` / `MultiSignalDiagnosticTools`）**：
   - 开放 `instance`、成对参数化 `labelKey/labelValue`（基于 ClickHouse `JSONHas` / `JSONExtractString` 参数化防注入）以及严格钳制在任务窗口内的 `start/end` 子窗口。
2. **展示裁剪不再误杀跨服务扩域（`RunEvidence`）**：
   - 解除 `agentViewTruncated`（展示数组 >30 项裁剪）对跨服务扩域的拦截，仅在底层源截断（`truncated`）或存在冲突 Span 变体时禁止扩域。
3. **元数据与观测隔离 + 正常结论类型（`ToolDefinitions` / `DiagnosticReport`）**：
   - 将 `list_metrics` 独立归类为 `EvidenceKind.DISCOVERY` 且 `hasObservations = false`，既不充当候选根因支撑证据，也不再满足本轮样本查询门槛（`hasCurrentRunObservationQuery()`）。
   - 报告 `Verdict` 新增 `NO_ANOMALY_OBSERVED`（要求引用非空观测），健康流量对照不再被迫报 `INSUFFICIENT_EVIDENCE`。
4. **人机协作与策略对齐（`DiagnosticRuntime` / `AgentRuntimeConfiguration` / `RoleSettings`）**：
   - 人工拒绝或审批过期（`APPROVAL_REJECTED` / `APPROVAL_EXPIRED`）改为记录 `TOOL_APPROVAL_DENIED` 事件并向模型回传 `{"executed": false}` 结构化反馈，允许 Agent 改用只读替代路径继续完成调查。
   - 装配模型工具目录时按 `ToolPolicy` 预过滤 `DENY` 工具；默认子角色补齐 `aggregate_log_patterns`（`LOGS`）与 `list_metrics` / `compare_metric_baseline` / `query_histogram_quantiles`（`METRICS`）。

---

## 3. 深度审查挖出的真问题与死代码清理

1. **阻断启动的 P0：Flyway 双 `V19` 冲突**：
   - 审查发现 `425cf78` 的 `V19__embedding_retry_release.sql` 与本阶段初版定向修复迁移同占 `V19`（因装配测试关闭 Flyway 而未在单测暴露）。已将未发布的定向修复迁移迁至 `V20__targeted_remediation_actions.sql`，并新增离线 `MigrationVersionTest` 永久守卫版本号唯一且连续。
2. **数据面、控制面与知识库边界纠偏**：
   - **OTel 尾采样管道**：修正 `deploy/otel/tail-sampling.yml` 覆盖丢失 `transform/governance` 与 `batch` 的问题，固定为 `[memory_limiter, transform/governance, tail_sampling, batch]` 并同步 Go 测试。
   - **告警不再挂回死任务**：将 `NEEDS_ATTENTION` 移出 `TaskStatus.canReceiveAlertContext()`，防止未决副作用暂停的任务无限吞噬后续新告警。
   - **改检索阈值不清空向量**：`EmbeddingService.configure()` 区分“向量空间变更（模型/维度/Provider）”与“检索策略变更（阈值/开关）”，后者通过 `carryForwardVectors` 平滑迁移 `configuration_version` 保留已发布向量。
   - **评测脚本防否定词误判**：`checks/evaluation/eval.mjs` 增加否定前缀守卫（“已排除连接池问题”不再计为根因命中），并兼容 `NO_ANOMALY_OBSERVED`。
3. **前端契约诚实化与死代码清理**：
   - `EvidenceInspectorCard.vue` / `evidence-parser.ts` 区分 `sourceTruncated`（底层 100 点上限截断）与 `agentViewTruncated`（仅视图裁剪），不再对截断样本宣称“完整窗口统计”；日志证据导航完整保留 `keyword`/`instance`/`traceId`/`severity`；`ApprovalPanel.vue` 将 `CONSUMED` 标为信息蓝“授权已消费（结果见时间线）”。
   - `timeline.ts` 补齐 `CLICKHOUSE_LOG_PATTERNS`、`CLICKHOUSE_METRIC_BASELINE`、`CLICKHOUSE_HISTOGRAM_QUANTILES` 与 `TOOL_APPROVAL_DENIED` 配对。
   - 删除零生产调用的死代码：前端孤儿组件 `TraceChart.vue` / `VerificationPanel.vue`（有效零时长与错误断言已迁入 `TraceWaterfall.test.ts` 与 `RemediationPanel.test.ts`），以及后端 `ToolDefinitions.Definition.requiresConfirmation`、`RunBudget.toolCall()`、`RunEvidence.hasObservationQuery()`。

---

## 4. 本阶段刻意不做（第一性原理取舍）

在审视架构评审提案后，明确拒绝了四项超出内部预研原型收益边界的重型改造：
- **不做 `EvidenceV2` 双读/影子对比框架**：现有证据模型修掉 `DISCOVERY` 分类与 100 点截断误表述后已清晰自洽，避免引入新旧两套持久化负担。
- **不做统一的 `QueryPlan` 两阶段编译 AST**：通过装配期按 `ToolPolicy` 预过滤 `DENY` 工具即可消除大部分无效调用，无需重写全部 13 个工具的参数解析链路。
- **不做 PG 事件 JSONB `payload` 重构与异步挂起状态机**：本地小并发原型沿用有界同步循环与租约 fencing 更易读可靠；前端 `timeline.ts` 补齐映射即可解决展示失真。
- **不推翻 `V18` 去外键设计、不新建多进程业务微服务靶场、不做 30 变体论文级消融矩阵**：保持低资源 10 容器栈的轻量与可复现性。
