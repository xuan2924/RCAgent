# RCAgent 面试复盘与现场 Demo 手册

## 1. 一分钟项目定位

RCAgent 是一个**基于确定性围栏的运维多信号诊断原型**：
- **数据面**：把日志、指标和 Span 通过 HTTP/OTLP + Kafka 汇聚到 ClickHouse，配合 Prometheus/Alertmanager 接入告警。
- **控制面**：PostgreSQL 管任务事实与租约，自研 ReAct 运行时在轮次、字符预算、权限与审批边界内调用 LangChain4j（DeepSeek）做调查与证据综合。
- **核心卖点**：**不让 LLM 拥有生命周期和权限**——租约防脑裂、报告强引用当前运行真实观测、高风险动作绑参数指纹一次性审批、模拟修复后用后续真实观测独立校验是否恢复。

## 2. 简历表述（基于实际代码与实测，不虚构指标）

- 设计并实现多信号运维诊断平台：PostgreSQL + Outbox + Kafka 驱动任务调度，以数据库 `lease_token` fencing 阻止过期 Worker 回写与虚假报告发布。
- 实现受控 ReAct Agent 运行时：支持子角色并行委派（权限交集与共享预算）、一次性参数指纹审批、受证据图约束的跨服务扩域（上限 20 个服务）及严格 `network=none` 离线分析沙箱。
- 落地“关键词 + pgvector”RRF 混合检索与短超时关键词降级，并将向量生成收敛为 `embedding_request` 单请求账本，处理迟到响应与配置版本漂移。
- 使用 Redis Lua 令牌桶控制 HTTP 采集入口预算，采用 `AFTER_COMMIT` + Redis Pub/Sub 唤醒 + PostgreSQL 游标补读实现可靠 SSE 推送，并完成低资源 Compose 调优（核心常驻限额 3520 MiB）。

## 3. 面试高频深挖 Q&A

**Q1：为什么不用 LangChain4j `AiServices` 全托管，而要自己写 `DiagnosticRuntime`？**
> 模型只适合做“下一步查什么”的决策，不能持有状态和权限。自研运行时把租约检查、字符/轮次预算、子角色权限交集、中断/重试和报告引用校验掌握在确定性 Java 代码里，LangChain4j 只退化为模型协议适配器。

**Q2：Outbox 和 Kafka 是怎么保证不丢不乱的？做到了 exactly-once 吗？**
> 没有追求分布式 exactly-once。任务创建与写 `outbox` 在同一个 PG 事务里提交，保证消息不丢；`OutboxPublisher` 至少一次投递到 Kafka，允许重复；下游 `TaskExecution` 通过数据库条件抢占生成随机 `lease_token` 作为 `runId`，后续心跳和完成落库都校验令牌与状态，旧 Worker 即使从慢网络返回也写不进去。

**Q3：租约超时或中断后，恢复任务为什么不直接从断点继续执行所有工具？**
> 只读观测查询是幂等安全的，所以检查点只采用最近最多 64 条已完成的只读查询证据（保留原来源信息）；而外部副作用（如写入、触发动作）在网络超时后处于 `UNCERTAIN` 状态，盲目重放可能二次生效或计费，因此宁可丢掉未保存的推理过程，也不继承旧审批或未确认副作用。

**Q4：怎么防止 Agent 乱查全网服务或产生“带引用的幻觉”？**
> 两层防线：第一，初始只允许查目标服务；只有当 `CLICKHOUSE_GET_TRACE` 或拓扑查询真正保存为当前运行证据后，`RunEvidence` 才依据无歧义父子 Span 边把上下游服务加入可查列表（最多 20 个，时间窗不扩大）。第二，`DiagnosticReport` 校验候选原因必须引用本运行真实观测 ID（只引用知识库或子角色摘要会被拒）；当然，有引用只能证明证据真实存在，因果仍带有置信度与不确定性说明。

**Q5：为什么在 V18 去掉所有业务表外键，还把 Mapper 的 `JOIN` 改成单表查询？**
> 这是针对本项目的生命周期取舍，而不是“外键不好”的教条。告警归档、诊断任务、知识条目与向量各有独立生命周期，物理外键容易在并发清理或跨模块演进时造成级联锁阻塞。去外键后，一致性由应用层短事务 + 行锁 + 触发器（如更新/删除知识自动失效向量）显式维护，代价是查询改用单表 + 应用层 `IN` 批量装配和显式版本校验。

**Q6：向量生成一开始用 Redis 锁，后来为什么全删了改单账本？**
> 早期同时存在 Redis 锁、本地信号量、`knowledge_vector` 租约和 `embedding_request` 表，多账本之间容易因超时导致状态分叉。收官后收敛为仅 `embedding_request` 一张真相表（部分唯一索引保证全局最多 1 个 `RUNNING`），外部模型调用放事务外，发布时在同一个短事务里锁配置行、请求行和知识行校验版本，零行更新就回滚。如果外部请求超时，显式标为 `UNCERTAIN`，不自动重放计费。

**Q7：为什么用 RRF 融合关键词和向量，而不是直接把两种分数加权相加？**
> 关键词匹配分与向量余弦相似度的数值分布和尺度完全不同，直接线性加权极难调参且容易受极端值支配。RRF 按各自召回列表的排名计算 `sum(1 / (60 + rank))`，天然尺度无关；当 Embedding 未配置或查询超时（2.5s）时无缝降级为纯关键词检索。

**Q8：Redis Pub/Sub 本身会丢消息，为什么 SSE 事件流还用它？**
> 因为事实源在 PostgreSQL 的 `agent_event` 表。写事务成功后通过 `@TransactionalEventListener(AFTER_COMMIT)` 发一条仅含 `taskId` 的轻量唤醒通知到 Redis（不带正文），SSE 端收到唤醒就按游标从 PG 补读新事件；就算 Redis 通知丢了，还有 10 秒后备轮询和断线重连 `Last-Event-ID` 游标兜底。

**Q9：HTTP 限流令牌桶为什么要在 Lua 里调用 Redis `TIME`？**
> 避免多应用实例本地时钟不一致或发生小幅时钟回拨导致令牌补充错乱。Lua 脚本读取 Redis 服务器 `TIME` 并用 `max(serverNowMs, lastRefillMs)` 钳制倒退，原子完成补充、扣减、按缺额算 `Retry-After` 和动态续期 TTL。

**Q10：为什么模拟修复执行成功了，还要等 80 多秒才做恢复校验？**
> 调用 Mock 控制面返回 `APPLIED` 只代表模拟器接受了指令，不代表系统已经恢复。`VerificationWorker` 故意等过 `5s 稳定期 + 60s 观察窗 + 20s 入库宽限`，再去 ClickHouse 批量重查两个服务的真实请求数、错误率和连接池指标，输出逐项阈值对比（`CriterionResult`），把“动作回执”和“观测恢复”彻底解耦。

## 4. 现场 Demo 路线（约 5 分钟）

1. **讲定位与架构**：打开 `README.md` 架构图，区分“数据面（ClickHouse）”与“控制面（PG + 租约 + Agent）”。
2. **看真实运行效果（`http://127.0.0.1:8080`）**：
   - 登录工作台，展示 `/logs`、`/metrics`、`/traces` 的服务/指标真实发现与链路瀑布图。
   - 在 `/tasks` 发起一次手动诊断，进入详情页展示 SSE 实时工具调用、证据芯片点击定位和最终结构化报告。
   - （可选）切到 Mock 故障 `POOL_TIMEOUT`，演示告警自动归档与任务合并，再点击确认 `RESTORE_MOCK_OUTPUT` 展示恢复校验时间线。
3. **带看 3 个核心源码文件**：`TaskExecution.java`（租约 fencing）、`DiagnosticRuntime.java`（有界 ReAct + 审批）、`HybridKnowledgeSearch.java`（RRF 与降级）。

## 5. 验证边界汇总表（集中记录，不散落正文）

| 维度 | 当前已验证 | 尚未验证 / 需人工验收 |
|---|---|---|
| **单元测试与静态检查** | 后端全量单测（含 MyBatis 映射、状态机交错、安全扫描）、Mock 单测、前端 `typecheck` / `check:styles` / 单测 / `build`、部署静态校验 | 真实生产高并发、PostgreSQL 多连接真实锁等待 |
| **本地容器部署** | 低资源核心栈 + Mock 组合启动、Flyway `V1–V18` 迁移、ClickHouse 建表、Redis `PONG`、前端静态与未认证 401 门禁 | 持续高吞吐压测（`checks/performance/` 未跑负载）、跨机 TLS 接入 |
| **端到端与 AI 效果** | 离线确定性模型替身覆盖多轮/预算/审批/恢复逻辑 | 你本人登录浏览器的视觉与交互体验、真实 DeepSeek 推理效果、完整 `POOL_TIMEOUT` → `RESTORE_MOCK_OUTPUT` 模拟闭环、Linux Docker 28+ 工作区隔离 |
