# 06: 前端观测查询与告警工作台接入真实信号发现

**What to build:** 运维人员在日志查询、指标查询、调用链查询、关联与拓扑、告警归档及诊断工作台页面中，不再看到硬编码且查不到数据的假服务名与假指标快捷按钮，而是直接通过后端观测目录接口点击真实已接入的服务与指标序列芯片发起查询；在调用链页面选中链路可同步到 URL 供刷新与分享，在告警页面可查看去重后的活跃诊断统计并从告警一键预填发起手动诊断。

**Blocked by:** 01 — HTTP 采集令牌桶限流与观测目录发现。

**Status:** resolved

- [x] 移除 `LogsView.vue`、`MetricsView.vue`、`TracesView.vue`、`EvidenceView.vue`、`AlertsView.vue`、`TasksView.vue` 中硬编码的 `order-service`、`gateway-service`、`payment-service`、`pool_active_connections` 等假预设按钮；接入 `01` 提供的真实观测目录接口，动态渲染已入库服务与常用指标序列快捷芯片（当前窗口无数据时展示清晰的空状态与数据接入引导，不伪造未接入服务）。
- [x] `TracesView.vue` 选中候选 Trace 查看瀑布图时同步更新路由 URL Query（保留时间窗口与 `traceId`），支持页面刷新与链接分享；当输入框填写了直查 `Trace ID` 时，互斥禁用被忽略的服务、实例与操作关键字输入框并给出清晰提示。
- [x] `AlertsView.vue` 的“关联诊断运行中”统计卡片按 `taskId` 去重计数（或明确标注口径）；对未关联诊断任务的告警展示明确原因说明，并提供“手动发起诊断”快捷按钮（自动带入该告警的服务名称、现象摘要与围绕发生时间的观测窗口）。
- [x] 遵循前端统一 Tailwind 设计规范与无障碍要求，覆盖正常加载、真实发现芯片点击、空目录状态、URL 恢复与互斥表单交互的组件/视图单元测试。

## Answer

已完成前端观测查询与告警工作台的真实信号发现改造及关联交互增强：

1. **真实观测目录发现与假预设清理**
   - 新增 [discovery.ts](file:///frontend/src/api/discovery.ts) 封装 `/api/telemetry/services` 与 `/api/telemetry/metrics` 请求、毫秒精度 UTC 窗口校验（`normalizeDiscoveryWindow` / `createDefaultDiscoveryWindow`）及服务名校验；新增 [discovery.ts](file:///frontend/src/discovery.ts)（`useServiceDiscovery`、`useMetricDiscovery`）交给 `@tanstack/vue-query` 统一管理缓存与刷新。
   - 新增复用组件 [ServiceDiscoveryBar.vue](file:///frontend/src/components/ServiceDiscoveryBar.vue) 与 [MetricDiscoveryBar.vue](file:///frontend/src/components/MetricDiscoveryBar.vue)，区分加载态、空目录引导、截断提示（`truncated`）与目录降级错误提示。
   - 彻底移除 `LogsView.vue`、`MetricsView.vue`、`TracesView.vue`、`EvidenceView.vue`、`AlertsView.vue`、`TasksView.vue` 与 `TaskForm.vue` 中的 `order-service`、`gateway-service`、`payment-service`、`pool_active_connections`、`pool_pending_requests`、`http_server_errors_total` 等硬编码假按钮与假占位符；在 `MetricsView.vue` 与 `EvidenceView.vue` 中支持点击已发现服务后加载对应真实指标芯片并自动填充指标 `name` 与 `kind`（并同步将不兼容 `COUNTER` 的 `AVG/MIN/MAX` 聚合重置为 `RAW`）。

2. **TracesView URL 分享同步与直查互斥**
   - 在 `TracesView.vue` 中点击候选 Trace 的“查看调用链”或直接发起查询时，通过 `router.replace` 同步 `{ traceId, start, end }`（以及服务查询参数）至 URL Query，支持刷新与分享恢复；当 `Trace ID` 输入框非空时，互斥禁用服务、实例与操作关键字输入框并展示 `HelpTip` 及状态提示说明。

3. **AlertsView 去重统计与一键发起诊断**
   - `AlertsView.vue` 的“关联诊断运行中”统计按非空 `taskId` 去重计数并明确标注“按任务去重”口径。
   - 对 `!row.taskId` 的未关联告警提供冷却期/已恢复原因说明与 `HelpTip`，并提供“手动发起诊断”按钮，跳转 `/tasks?create=1&service=...&symptom=...&start=...&end=...` 自动打开并预填 `TasksView.vue` 与 `TaskForm.vue`（围绕告警时间生成毫秒精度且 `<= 24h` 的 UTC 窗口）。

4. **全套验证结果**
   - `npm --prefix frontend run typecheck`：通过
   - `npm --prefix frontend test`：37 个测试文件、150 个测试全部通过
   - `npm --prefix frontend run check:styles`：通过
   - `npm --prefix frontend run build`：通过
