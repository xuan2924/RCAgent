# 源码走读 02：任务调度、Agent 运行时与 SSE 事件流

> 阅读目标：掌握诊断任务如何靠 PostgreSQL + Outbox + 租约防脑裂，Agent 如何在确定性围栏内调用工具、委派子角色、请求审批并通过 SSE 推拉推送进度。

## 1. 控制流全貌

```text
TaskController / AlertIngestion
  ──▶ MyBatisTaskStore (短事务写 task + outbox)
        ──▶ OutboxPublisher ──▶ Kafka (rcagent.diagnosis.v1) ──▶ KafkaTaskWorker
              ──▶ TaskExecution (领取 lease_token 作为 runId)
                    ──▶ DiagnosticRuntime (ReAct 循环 + RunBudget + RunEvidence)
                          ├── DiagnosticToolDispatcher (按 ToolDefinitions 路由)
                          ├── ApprovalGate (参数指纹 + 一次性审批)
                          ├── RoleDelegations (子角色独立上下文)
                          └── MyBatisAgentJournal (事务外调模型/查询，短事务写证据/事件)
                                ──(AFTER_COMMIT)──▶ TaskEventNotifications ──▶ AgentEventStreams (SSE)
```

## 2. 关键类按阅读顺序

| 顺序 | 路径 (`backend/src/main/java/io/rcagent/`) | 职责与核心看点 |
|---|---|---|
| 1 | `task/TaskService.java` / `MyBatisTaskStore.java` | 创建任务（锁定服务与最长 24h 的 `[start, end)` UTC 窗口），同事务写 `outbox`；取消或超时只改状态，不直接强杀远程调用。 |
| 2 | `task/OutboxPublisher.java` / `KafkaTaskWorker.java` | 扫描 `outbox` 投递 Kafka；允许至少一次重复投递，靠下游抢锁去重。 |
| 3 | `task/TaskExecution.java` / `LeaseMaintenance.java` / `MyBatisExecutionStore.java` | 核心 **Lease fencing**：领取时生成随机 `lease_token`（同时充当 `runId`），心跳/完成/失败 SQL 都带 `lease_token` 和状态校验；`cancel` 与 `finish`/`recover` 均保护 `replay_safe=false` 进入 `NEEDS_ATTENTION`（`SIDE_EFFECT_UNCERTAIN`）。`finish` 写入 `completed_run`，读取报告必须匹配该字段。 |
| 4 | `agent/DiagnosticRuntime.java` / `DeepSeekDiagnosticModel.java` / `RunBudget.java` | 自研有界 ReAct 循环（`RunBudget` 原子批量预留工具、轮次/字符/响应预算），LangChain4j 协议层透传真实 `Usage`；上下文超限折叠旧证据索引（`read_evidence` 回读同步纳入折叠与摘录截断），工具批次超预算/末轮切 `REPORT_ONLY`，最终报告支持围栏剥离与至多 1 次纠错，收尾发出 `RUN_METRICS` 记录真实 Token 与分阶段毫秒耗时。 |
| 5 | `agent/ToolDefinitions.java` / `DiagnosticToolDispatcher.java` | 所有工具的唯一元数据定义（含 `aggregate_log_patterns`、`compare_metric_baseline`、`query_histogram_quantiles` 等分析型工具、证据类别、恢复检查点标志）与显式分发入口。 |
| 6 | `agent/RunEvidence.java` | 按 `(task, run)` 隔离证据。只有在证据保存后，才从 `CLICKHOUSE_GET_TRACE` / `CLICKHOUSE_QUERY_TOPOLOGY` 的无歧义父子边扩展 `investigationServices`（上限 20 个服务）。 |
| 7 | `agent/DiagnosticReport.java` | 服务端强校验报告结构：候选原因必须引用当前运行非空观测 ID（不能只引用知识或子角色摘要），且 `suspectedSources` 所引非空观测必须包含对应服务。 |
| 8 | `agent/ApprovalGate.java` / `MyBatisApprovalStore.java` | 绑定 `(task, run, toolName, SHA-256(规范化参数))` 的一次性审批（含宽窗口、深翻页、未过滤日志扫描及工作区写/Shell 参数风控），等待期间不占事务，不阻塞同任务兄弟角色的合法 `AUTO` 工具。 |
| 9 | `agent/RoleDelegations.java` | 预定义子角色池：独立模型上下文，但共享父运行的 `RunEvidence`、受父租约和 `RunBudget` 约束、权限取父子交集。 |
| 10 | `agent/TaskEventNotifications.java` / `AgentEventStreams.java` | `@TransactionalEventListener(AFTER_COMMIT)` 发轻量 `taskId` 到 Redis Pub/Sub 唤醒 SSE（限 16 连接、单订阅串行 drain、丢通知由 10s 轮询与 `Last-Event-ID` 游标从 PG 补读）。 |
