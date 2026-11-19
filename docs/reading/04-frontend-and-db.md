# 源码走读 04：前端页面架构与数据库设计

> 阅读目标：理清前端视图、状态分层与时间/SSE 契约，并看懂 PostgreSQL 18 个增量迁移与 ClickHouse 三张核心表。

## 1. 前端工程（`frontend/src/`）

- **技术栈**：Vue 3 + TypeScript + Vite + Tailwind CSS v4（`style.css` 唯一 `@theme`）+ Reka UI + Vue Query + Pinia + ECharts。
- **状态分工**：
  - 服务端数据统一由 `@tanstack/vue-query` 管理（缓存、刷新、终态停表）。
  - Pinia 仅保存跨路由客户端状态：`stores/session.ts`（登录会话）与 `stores/embedding-intent.ts`（跨路由保留的向量请求幂等 ID）。
  - 共享基础边界：`api/client.ts`（统一 CSRF、401/403 类型化错误转换）、`observation-navigation.ts`（保留原始 UTC 时间防止夏令时重复小时偏移）、`run-event-synchronization.ts`（合并历史事件与 SSE 实时事件、去重、卸载释放）。

### 路由与核心页面（`frontend/src/router.ts`）

| 路由 | 视图组件 | 核心交互 |
|---|---|---|
| `/login` | `LoginView.vue` | 管理员表单登录 + CSRF 令牌获取 |
| `/tasks` | `TasksView.vue` | 任务列表（游标分页）、手动创建诊断任务（选服务与最长 24h UTC 窗口） |
| `/tasks/:id` | `TaskDetailView.vue` | 状态驱动布局：待审批置顶（`ApprovalPanel`）、已完结报告置顶、可点击证据芯片（`EvidenceChips`）、SSE 运行过程（`AgentRunPanel`）、观测可见性（`DataReadinessPanel`）、模拟修复与恢复校验统一时间线（`RemediationPanel` + `VerificationPanel` + `CriterionResultTable`） |
| `/logs` `/metrics` `/traces` `/evidence` | `LogsView` / `MetricsView` / `TracesView` / `EvidenceView` | 接入 `ServiceDiscoveryBar` / `MetricDiscoveryBar` 真实目录发现；调用链瀑布图与服务依赖拓扑（`TraceWaterfall` / `TopologyChart`） |
| `/alerts` | `AlertsView.vue` | 告警归档与关联诊断任务状态并列展示 |
| `/knowledge` | `KnowledgeView.vue` | 知识管理、RRF 检索测试与 `EmbeddingPanel` 单账本索引协调 |
| `/configuration` | `AgentConfigurationView.vue` | 模型地址/预算配置、工具策略（`AUTO` / `CONFIRM` / `DENY`）、子角色权限配置（密钥只写不回显） |

## 2. 数据库设计

### PostgreSQL（`backend/src/main/resources/db/migration/V1__...` 到 `V20__...`）

| 迁移阶段 | 核心表与设计意图 |
|---|---|
| `V1–V2` | `spring_session` / `spring_session_attributes`（会话持久化）、`diagnosis_task`、`outbox`（事务消息防丢）。 |
| `V3` | `alert_archive`（告警归档、发生周期与冷却关联）。 |
| `V4–V6` | `agent_event`、`agent_evidence`、`agent_report`、`child_execution`、`tool_approval`（运行事件、证据、报告草稿与一次性参数指纹审批）。 |
| `V7–V8` | `knowledge_entry`、`knowledge_vector`（pgvector 向量存储）。 |
| `V9–V11` | `remediation_action`（唯一动作意图）、`query_checkpoint`（安全恢复检查点）、`recovery_verification`（恢复观察记录）。 |
| `V12–V16` | `workspace_operation`、`workspace_session`、`workspace_network`（后在 V18 删除）及容器创建/清理账本。 |
| `V17–V18` | `embedding_request` 单执行账本；**V18 移除全部业务物理外键**（保留 Spring Session 框架外键）、移除 `workspace_network` 与向量表冗余租约列、新增失效触发器。 |
| `V19–V20` | `V19` 为 `embedding_request` 增加 `retry_released` 防止失败条目队头阻塞；`V20` 扩展 `simulated_remediation.action` 约束以支持 5 类预定义定向模拟预案（由 `MigrationVersionTest` 离线守卫版本唯一与连续）。 |

> **为什么 V18 去外键和去 SQL `JOIN`？** 本项目选择由应用短事务与行锁保障跨表一致性与独立生命周期（如删除知识条目触发清理向量、任务与告警各自归档），避免外键级联阻塞，代价是 Mapper 改成单表查询 + 应用层 `IN (...)` 批量装配和显式版本校验。

### ClickHouse（`deploy/clickhouse/001_logs.sql`、`002_metrics.sql`、`003_spans.sql`）

- 均采用 `ReplacingMergeTree` 配合 30 天 TTL（基于 `DateTime` 边界，输入窗口约束 `[1970-01-01, 2106-01-01)`）与查询 `FINAL` 去重，支撑至少一次消费幂等。
- `logs` 按 `(service, timestamp)` 排序；`metrics` 保留完整序列身份（服务、实例、名称、类型、单位、排序标签 JSON）；`spans` 保存 `trace_id`、`span_id`、`parent_span_id` 及纳秒级耗时。
