# 阶段 1：V0 垂直切片与完整诊断闭环

> **核心目标**：从零搭建一套可本地运行的多信号运维诊断平台，把“采集 → 告警 → 任务调度 → Agent 分析 → 审批/沙箱 → 知识检索 → 模拟修复与恢复校验”打通为完整闭环。

## 1. 这阶段做了什么

1. **三信号观测面（ClickHouse + Kafka）**：
   - 接入日志、指标（`GAUGE`/`COUNTER`）和 Span（`trace_id`/`span_id`/`parent_span_id`），支持自定义 HTTP JSON 与标准 OTLP（经 OTel Collector 尾部采样）两条通道。
   - 查询层提供日志检索、指标分桶聚合、调用链瀑布图重建、TraceID 跨信号关联以及基于无歧义父子 Span 的服务依赖拓扑。
   - 配套独立 `mock/` 模块（`mock-orders`、`mock-gateway`）生成正常流量与 `POOL_TIMEOUT` 故障场景数据。
2. **告警与任务控制面（PostgreSQL + MyBatis + Outbox）**：
   - Prometheus 计算错误率规则 → Alertmanager 去重并推送 Webhook → 后端归档告警、按发生周期合并冷却期内的重复告警，并在任务创建前做有界数据就绪检查。
   - 任务状态与 Outbox 同事务提交，Kafka 异步通知 Worker；Worker 通过 PostgreSQL 租约令牌（`lease_token`）抢占和心跳续租，防止旧 Worker 覆盖新运行。
3. **受控 ReAct Agent 运行时（LangChain4j 协议 + 自研护栏）**：
   - LangChain4j 只负责与 DeepSeek 的模型/工具协议交互，任务状态、轮次/字符预算、权限、审批与证据持久化全由自研运行时掌控。
   - 每次运行以租约令牌作为 `runId` 隔离证据，报告草稿保存后必须经任务完成条件更新（绑定 `completed_run`）才对外发布。
   - 支持主 Agent 按需委派预定义子角色（日志/指标/链路等，独立上下文、共享父证据与总预算），支持租约到期后的安全检查点恢复（仅采用已完成只读查询结果）。
4. **安全边界与知识/修复闭环**：
   - **工具审批**：高风险操作按 `任务 + 运行 + 工具名 + 参数 SHA-256 指纹` 一次性授权，等待审批期间不挂起数据库事务。
   - **隔离工作区**：早期版本通过 `compose.workspace.yml` 拉起受限 Docker 容器做文件/脚本分析，并一度支持 `workspace_network` 精确目标联网与 Squid 代理。
   - **知识库**：支持人工确认后将报告或经验写入 `knowledge_entry`，并接入基于 PostgreSQL `pgvector` 的可选向量索引与检索。
   - **模拟修复与恢复校验**：用户对已发布报告确认 `RESTORE_MOCK_OUTPUT` 后先落库动作意图，再调用 Mock 控制面；随后独立按稳定期 + 观察窗口 + 入库宽限重查真实观测指标，给出 `SIMULATED_RECOVERED` / `NOT_RECOVERED` / `INSUFFICIENT_DATA`。

## 2. 为什么这样设计（关键取舍）

- **业务库（PostgreSQL + MyBatis）与观测库（ClickHouse HTTP）分离**：事务状态机和租约抢占需要强一致条件更新；海量三信号查询需要列存和原生 HTTP `JSONEachRow` 批量写入。
- **确定性围栏优先于提示词**：模型只负责“查什么、怎么推理”，不能自己决定“是否有权限、是否已恢复、报告能不能发布”。

## 3. 留给下一阶段的痛点

在一天内快速叠加 23 个垂直切片后，系统虽然功能完整，但也积累了明显的接线与维护成本：
- 局部单元测试全绿，但首次本地冷启动时仍暴露出 Spring Security Bean 命名冲突、Kafka 全新数据卷权限、前端路由返回时 UTC 时间在夏令时重复小时被本地时间改写等问题。
- 前端同时存在旧全局 CSS 与新 Tailwind 视觉改版两套样式，工具装饰链通过 `@Primary` 隐式覆盖入口，状态字符串分散在多处。
