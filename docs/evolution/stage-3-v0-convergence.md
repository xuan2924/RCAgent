# 阶段 3：V0 收官与去冗减负（8 张收官切片）

> **核心目标**：删掉不必要的多余状态机、物理外键和重型联网控制面，补齐 Redis 令牌桶、SSE 混合推拉与低资源运行体验，让系统真正收敛成清晰、可讲透的原型。

## 1. 关键减法与收敛动作

1. **数据库去业务外键 + 单请求账本向量协调（V18）**：
   - `V18__v0_convergence_simplification.sql` 移除业务表之间的物理外键（仅保留 Spring Session 框架外键 `spring_session_attributes`），并将 11 处 Mapper `JOIN` 改为单表查询 + 应用层批量装配（`IN (...)`）。
   - 删除 `RedisEmbeddingCoordination`、本地信号量及 `knowledge_vector` 上的状态/租约字段；仅保留 `embedding_request` 作为唯一执行与幂等账本（部分唯一索引约束全局最多一个 `RUNNING`），在同一个事务内按序加锁校验版本并原子发布向量。
   - 知识检索（`HybridKnowledgeSearch`）取消因未全量索引返回 409 的全局阻断：关键词与已就绪向量分别召回后做内存 RRF（`k=60`）融合；外部 Embedding 不可用或超时（2.5s）时自动降级为纯关键词检索。
2. **工作区收敛为严格离线沙箱**：
   - 移除 `workspace_network` 表、动态桥接网络与代理容器，工作区恒为 `network=none` 的离线分析沙箱。
   - 工具授权清晰分级：`READ`/`LIST` 无需人工审批，`WRITE`/`SHELL` 必须逐次参数审批。
3. **中间件各司其职（Redis 令牌桶 + SSE 混合推拉）**：
   - `RedisIngestionLimits` 使用单 Hash Key + 单段 Lua 脚本（基于 Redis `TIME` 钳制时钟回拨）实现 HTTP 采集入口令牌桶，超限按缺额返回 `Retry-After`（429），Redis 异常 fail-closed（503）。
   - 任务事件采用 **PG 持久化 + 事务提交后（`AFTER_COMMIT`）Redis/内存唤醒 + 游标补读** 的混合推拉模式（`TaskEventNotifications` + `AgentEventStreams`），兼顾实时性与断线重放（附 10 秒后备轮询兜底）。
4. **观测发现、Agent 跨服务扩域与恢复可解释性**：
   - 新增 `ObservationDiscovery`（`/api/telemetry/services`、`/api/telemetry/metrics`），让前端和 Agent 先发现真实服务与指标目录，不再盲猜名字。
   - `RunEvidence` 只在查询真正保存后，依据无歧义父子 Span 边和拓扑可达关系扩展跨服务调查范围（上限 20 个服务）。
   - `RecoveryObservation` 对外返回逐项 `CriterionResult`（实测值、阈值、样本数）与只读重查入口，前端将模拟修复与恢复校验串联为统一时间线，终态停止无效轮询。
5. **低资源编排与资源清理**：
   - 新增 `compose.low-resource.yml` 与 `deploy/clickhouse/low-resource-memory.xml`，将核心栈内存限额压到 3520 MiB（ClickHouse 1536 MiB、backend `-Xmx384m`、Kafka 堆 `192–320m`），实测空闲稳态约 1.3–1.6 GiB。

## 2. 收官后的系统面貌

经过三轮演进，系统边界非常干净：
- **PostgreSQL**：唯一业务事实源（任务、租约、审批、证据、报告、单账本向量请求）。
- **ClickHouse**：独立三信号观测仓（日志、指标、Span）。
- **Kafka**：解耦采集入库与诊断派发。
- **Redis**：只管两件易失性/短期协调事——HTTP 接入令牌桶与事件唤醒（加 10 秒后备轮询，不丢失任务事实）。
- **工作区**：严格 `network=none` 的离线容器分析沙箱。
