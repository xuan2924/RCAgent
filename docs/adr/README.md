# 架构决策记录（ADR）索引

共 27 份设计决策记录，按主题分组，便于结合源码查阅。

## 任务调度与数据架构
- [0001：以 PostgreSQL 租约令牌隔离失效 Worker](0001-task-lease-fencing.md) — 为什么不用 Redis 锁或 Kafka offset 作为唯一执行权。
- [0002：业务持久化统一采用 MyBatis](0002-mybatis-persistence.md) — 替换早期 `JdbcClient`，用显式参数化 SQL 表达租约条件更新。
- [0003：日志以不可变事件身份进入 ClickHouse](0003-log-ingestion-storage.md) — `ReplacingMergeTree` + `FINAL` 与 client-v2 流式 `JSONEachRow`、LZ4 压缩批量写入。

## 观测信号与采样
- [0004：指标序列保持类型、单位与标签身份](0004-metric-series-semantics.md) — `GAUGE` / `COUNTER` 语义边界与 `[1970, 2106)` 时间窗约定。
- [0005：只从已观测 Span 重建调用关系](0005-observed-trace-reconstruction.md) — 显式保留冲突版本与缺父信息。
- [0006：标识关联、时间上下文与服务依赖分别表达](0006-correlation-and-observed-topology.md) — 精确 Trace 关联 vs 时间窗关联 vs 拓扑聚合。
- [0007：OTLP 作为独立编码的数据源进入共享入库边界](0007-otlp-source-projection.md) — OTLP 为唯一遥测入口，逐条容错并进入 DLQ（已修订，删除自定义 JSON 入口）。
- [0008：复用有界尾部采样，查询保持总体覆盖未知](0008-bounded-tail-sampling.md) — Collector 优先保留 ERROR 与慢调用。
- [0009：模拟源独立部署并共享标准采集通道](0009-isolated-mock-source.md) — Mock 只生产合成观测，不生成预设诊断结论。

## 告警、Agent 运行时与安全边界
- [0010：告警归档与诊断关联使用独立业务身份和短事务](0010-alert-identity-and-task-linking.md) — 冷却期合并与告警/任务状态分离。
- [0011：数据就绪采用有界可见性检查](0011-observation-availability-not-completeness.md) — **已被 0021 取代**。
- [0021：入库水位与写入背压](0021-ingestion-watermark-and-backpressure.md) — 取代 0011：按分区入库水位、`INGESTION_LAGGING` 标记与 ClickHouse 写入背压。
- [0012：证据按租约运行隔离，报告发布服从任务完成](0012-run-owned-evidence-and-report-publication.md) — 运行证据隔离与草稿/发布分离。**注**：票 05 修订了其中与工作区相关的部分，Docker 沙箱已移除，改为 PG 只读文本附件工具 `read_attachment`（详见文末“修订”）。
- [0013：多信号工具复用观测查询，报告引用携带观测身份](0013-multisignal-evidence-scope.md) — 受证据约束的跨服务扩域。
- [0014：子角色独立上下文，共享父运行证据与总预算](0014-bounded-role-delegation.md) — **已被 0023 取代**：多角色委派已删除。
- [0015：审批绑定运行与参数，一次性消费](0015-lease-bound-single-use-approvals.md) — **票 12 注记**：运行中审批已删除；指纹与一次性消费迁至处突审批流（见 0018/票 17）。
- [0019：安全恢复采用查询证据，不恢复待执行调用](0019-adopt-query-evidence-not-tool-continuations.md) — **已被 0024 取代**：重试改为全新运行，不再采用旧查询证据。
- [0024：预取、并发工具、原生报告提交与单语句围栏](0024-prefetch-fanout-submit-report-and-atomic-fencing.md) — 取代 0019：Phase 1 并行预取、同轮并发工具、`submit_report`、租约条件写与报告完成不变量。

## 知识库、向量与处突动作
- [0016：知识显式变更，报告来源与版本可追溯](0016-confirmed-knowledge-provenance.md) — 报告需经人工确认才能沉淀为知识。
- [0017：向量空间按配置版本失效](0017-versioned-embedding-space.md) — **已被 0025 取代**：固定 1536 维空间、后台自动重建。
- [0018：处突动作双人审批、指纹绑定与不确定不重放](0018-durable-simulated-action-intent.md) — 零线程审批状态机、CAS 一次性消费与 ActionDispatcher Webhook；回执不等于恢复。
- [0020：向量生成按显式请求身份协调](0020-explicit-embedding-request-coordination.md) — **已被 0025 取代**：删除手动请求账本，改为后台批量索引。
- [0025：后台批量向量化与历史参考检索](0025-background-knowledge-index-and-hybrid-search.md) — 取代 0017/0020：每批 64 条自动索引、固定 1536 维 HNSW + pg_trgm 混合检索、Caffeine 热点查询缓存与可观测降级；`search_knowledge` 仅作历史参考。
- [0026：动作回执后的声明式恢复校验与追加版本](0026-declarative-recovery-verification.md) — 独立观察窗口、声明式聚合阈值规则、水位门控与不可覆盖的版本历史。
- [0027：事务性出站事件与独立租约投递](0027-transactional-outbox-for-outbound-events.md) — 业务事务内入队、稳定 `event_id`、事务外指数退避重试与可人工重投的 `DEAD` 终态。

## 工程治理
- [0022：仓库门栏与架构规则](0022-repo-guardrails-and-architecture-rules.md) — guard/verify/merge-ticket 的职责、密钥规则范围与直接强制的架构规则。
- [0023：单 Agent 与无状态只读护栏](0023-single-agent-read-only-guardrail.md) — 取代 0014：删除多角色委派与运行中审批，超窗/深翻页/无级别模式扫描零执行零写库。
