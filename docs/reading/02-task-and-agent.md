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
| 3 | `task/TaskExecution.java` / `LeaseMaintenance.java` / `MyBatisExecutionStore.java` | 核心 **Lease fencing**：领取时生成随机 `lease_token`（同时充当 `runId`），心跳/完成/失败 SQL 都带 `lease_token` 和状态校验。`finish` 写入 `completed_run`，读取报告必须匹配该字段，防止迟到或已取消的运行产生假发布。 |
| 4 | `agent/DiagnosticRuntime.java` / `DeepSeekDiagnosticModel.java` | 自研有界 ReAct 循环（轮次、字符预算、总超时），LangChain4j 只负责协议调用；参数错误或暂时查询失败会脱敏回喂给模型自愈，租约丢失或越权直接中止。 |
| 5 | `agent/ToolDefinitions.java` / `DiagnosticToolDispatcher.java` | 所有工具的唯一元数据定义（名称、策略、证据类别、是否可作恢复检查点）与显式分发入口。 |
| 6 | `agent/RunEvidence.java` | 按 `(task, run)` 隔离证据。只有在证据保存后，才从 `CLICKHOUSE_GET_TRACE` / `CLICKHOUSE_QUERY_TOPOLOGY` 的无歧义父子边扩展 `investigationServices`（上限 20 个服务）。 |
| 7 | `agent/DiagnosticReport.java` | 服务端强校验报告结构：候选原因必须引用当前运行真实观测 ID（不能只引用知识或子角色摘要）。 |
| 8 | `agent/ApprovalGate.java` / `MyBatisApprovalStore.java` | 绑定 `(task, run, toolName, SHA-256(规范化参数))` 的一次性审批，支持脱敏展示；等待审批期间释放数据库事务，不阻塞同任务其他子角色的合法 `AUTO` 工具。 |
| 9 | `agent/RoleDelegations.java` | 预定义子角色池：独立模型上下文，但共享父运行的 `RunEvidence`、受父租约和 `RunBudget` 约束、权限取父子交集。 |
| 10 | `agent/TaskEventNotifications.java` / `AgentEventStreams.java` | `@TransactionalEventListener(AFTER_COMMIT)` 发轻量 `taskId` 到 Redis Pub/Sub 唤醒 SSE（限 16 连接、单订阅串行 drain、丢通知由 10s 轮询与 `Last-Event-ID` 游标从 PG 补读）。 |
