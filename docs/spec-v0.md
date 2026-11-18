# 脉策（RCAgent）V0 精简规格

> **定位**：面向日志、指标与调用链的局部可控运维诊断原型。确定性工作流掌管接入、调度、租约、预算、审批与发布；受控 ReAct Agent 在围栏内负责查询、委派子角色与证据综合。

## 1. 技术栈与职责边界

| 层 | 选型 | 唯一职责 |
|---|---|---|
| 后端 | Java 21 + Spring Boot 3.5 + MyBatis + Flyway | 模块化单体：业务 API、调度状态机、Agent 运行时、ClickHouse 查询适配 |
| 模型协议 | LangChain4j（DeepSeek / OpenAI 兼容） | 仅承担模型与工具协议交互，不持有任务生命周期 |
| 业务库 | PostgreSQL 17 + pgvector | 任务、Outbox、告警归档、运行证据/报告、审批、知识与向量、恢复校验、会话 |
| 观测库 | ClickHouse（原生 HTTP `JSONEachRow`） | 不可变日志、指标样本与 Span 存储（30 天 TTL，`ReplacingMergeTree`，`logs` 跳表索引 + `metrics_1m` `GAUGE` 分钟物化视图） |
| 消息队列 | Apache Kafka（KRaft 单节点） | 解耦 HTTP/OTLP 三信号入库（高基数或非法载荷隔离至 `.invalid` 死信主题）与诊断任务通知 |
| 短期协调 | Redis | 仅易失性短期协调与防护：HTTP 采集 / 手动诊断令牌桶、20s 目录与查询向量防击穿缓存（Fail-open）、事务提交后 SSE 唤醒 |
| 采集与告警 | OTel Collector + Prometheus + Alertmanager | OTLP 尾部采样、错误率规则计算、告警分组与 Webhook 推送 |
| 隔离沙箱 | Docker 容器（可选 `compose.workspace.yml`） | 严格离线（`network=none`）分析导入材料与生成脚本 |
| 前端 | Vue 3 + TypeScript + Tailwind v4 + Reka UI + Vue Query + Pinia + ECharts | 观测查询、告警任务工作台、SSE 实时进度、审批与恢复时间线 |

## 2. 两条核心链路

```text
[观测数据面]
HTTP JSON / OTLP ─▶ Collector(尾部采样) ─┬─▶ Kafka ─▶ 批量消费者 ─▶ ClickHouse
                                        └─▶ Prometheus ─▶ Alertmanager ─▶ Webhook

[诊断控制面]
手动发起 / 告警 ─▶ PG (任务 + Outbox) ─▶ Kafka ─▶ Worker (领取租约 runId)
  ─▶ DiagnosticRuntime (ReAct + 预算 + 审批 + 子角色 + 离线沙箱 + RRF 知识)
  ─▶ PG (证据 + 草稿 + 条件发布报告) ─(AFTER_COMMIT)─▶ Redis Pub/Sub ─▶ SSE
  ─▶ 人工确认 RESTORE_MOCK_OUTPUT ─▶ Mock 控制面 ─▶ 独立观察窗口重查指标
```

## 3. 核心能力与硬性约束

1. **观测接入与查询**：
   - 支持自定义 HTTP JSON（受 Redis 令牌桶限流）与 OTLP protobuf 双入口；`202` 表示已入 Kafka，不代表 ClickHouse 立即可查。
   - 指标区分 `GAUGE`（瞬时值，支持均值/极值/最新）与 `COUNTER`（累计计数，仅支持原始值与最新值），绝不混用不同单位或标签。
   - 调用链与依赖拓扑严格基于已观测到的无歧义父子 Span 构建；尾部采样优先保留报错与慢调用，查询结果保留截断与未知覆盖标记。
2. **告警与任务调度**：
   - Alertmanager 负责分组去重，RCAgent 负责按完整标签归档、冷却期合并与有界数据就绪检查；告警 `resolved` 与诊断任务完成相互独立。
   - 任务领取生成随机 `lease_token` 作为 `runId`，心跳/完成/失败均带租约与状态条件校验；最终报告必须绑定 `completed_run` 才对外可见。
3. **Agent 运行时、审批与沙箱**：
   - 每次运行至少执行一次真实观测查询；提供日志模式聚合、重置感知 `COUNTER` 速率、直方图分位数及等长前置基线对比等分析工具；跨服务扩域仅由本运行已保存的 Trace/拓扑边授予，上限 20 个服务。
   - 上下文超限（默认 60k 字符）按最旧顺序把已入库旧工具正文折叠为 `contentOmitted` 引用（支持 `read_evidence` 有界回读）；工具批次超预算或只剩末轮时切 `REPORT_ONLY` 收口；最终 JSON 报告支持围栏剥离与预算内至多 1 次自愈纠错，`RUN_METRICS` 持久化真实 `TokenUsage` 与分阶段毫秒耗时。
   - 高风险操作（含参数级风险：超 1h 宽窗口、深翻页、未过滤 `INFO` 模式扫描、`WRITE`/`SHELL`）通过 `ApprovalGate` 绑定 `(task, run, toolName, SHA-256(参数))` 一次性授权；等待审批时不占用数据库事务，也不冻结同任务其他子角色的合法只读 `AUTO` 调用；任务取消时若存在未决副作用（`replay_safe=false`）进入 `NEEDS_ATTENTION`（`SIDE_EFFECT_UNCERTAIN`）。
   - 工作区默认关闭；开启后恒为 `network=none` 离线容器，仅挂载本运行临时卷（`READ`/`LIST` 自动放行，`WRITE`/`SHELL` 需审批），不接入宿主机或生产环境。
4. **知识库与混合检索**：
   - 诊断报告不自动入库，需管理员显式确认保存；`embedding_request` 为唯一执行账本（全局最多一个 `RUNNING`），在短事务内校验版本后原子发布向量。
   - 检索采用“多词相关性 + pgvector 余弦相似度”内存 RRF 融合；Embedding 未配置或 2.5s 超时自动降级为纯关键词检索。
5. **模拟修复与恢复校验**：
   - 预设故障/对照基准覆盖 5 类场景：`POOL_TIMEOUT`、`DOWNSTREAM_SLOW_CASCADE`、`ERROR_SPIKE_BAD_DEPLOY`、`CPU_THROTTLE_PRESSURE` 与 `HEALTHY_NOISE_TRAFFIC`。
   - 仅支持管理员对已发布报告确认固定动作 `RESTORE_MOCK_OUTPUT`；控制面回执后经过稳定期 + 观察窗口 + 入库宽限，由校验器重查真实指标输出逐项判定（`SIMULATED_RECOVERED` / `NOT_RECOVERED` / `INSUFFICIENT_DATA`），并在重查与过期时原子清空历史判据残留。
