# 02 · 边界、数据语义与实测

[手册入口](../interview-qa.md) · [01 系统与四条链路](01-system-and-decisions.md) · [03 故障、演进与追问](03-failures-and-interview.md)

> 这一章专门拆“看起来成立、实际不成立”的说法。每个结论都给代码坐标，方便现场打开。
> 实现按基线 `a9ec9f9` 核对；历史实测单独标 `ceb4b51` 等旧基线，不代表当前提交重测。
>
> 符号同 01：`J/` = `backend/src/main/java/io/rcagent/`，`R/` = `backend/src/main/resources/`，`F/` = `frontend/src/`，`T/` = `backend/src/test/java/io/rcagent/`。
>
> 本章结构：1 四个校正 · 2 八种数据语义 · 3 传输与预算 · 4 评测与性能 · 5 历史实测与验证边界 · 6 缺口与验收 · 7 前端反例与扩容。

## 1. 先校正四个说法

### 1.1 有 handler、有配置页面，不等于模型能调用

`J/agent/AgentRuntimeConfiguration.java#diagnosticExecutor` 确实注入了知识与工作区 handler，但真正决定模型能看到哪些工具的是 `J/agent/ToolDefinitions.java:296–303#effectiveTools`：

- `LOGS`、`OBSERVATIONS`、`READ_EVIDENCE` 放行；默认是 9 个观测/发现工具 + `read_evidence`；
- `DELEGATION` 看 `allowDelegation` 开关；
- 其他 handler 一律 `false`；
- 最后再按策略过滤 `DENY`。

所以即使策略设成 `AUTO`、部署打开工作区，当前生产装配也不会向诊断 Agent 放行 `search_knowledge` 或 `workspace`。

`J/workspace/WorkspaceService.java#capabilities` 里的 `available` 等同于“部署启用了工作区”，不是 Docker 探活成功。管理端的知识导入/索引、工作区材料/清理也各有独立 API，不能拿管理端能用推导 Agent 能用。

现场要分别拿出四种证据，不能互换：

1. handler 实现存在；
2. 生产装配把它放进允许集合；
3. 本 run 的 manifest 里记录了它；
4. 实际调用回执里真的执行了。

### 1.2 冻结数据写成功，不证明被测后端读到了它

`checks/evaluation/loader.mjs:38–59#loadFrozen` 只装载并核对 `rcagent_eval_*` 数据库里的 `logs`、`metrics`、`spans`。`J/telemetry/ClickHouseHttp.java:36#execute` 却固定使用 `database=rcagent`；`J/telemetry/TelemetryProperties.java#isSafeEndpoint` 不允许 URL 自带 query 参数。

如果没有额外代理或表映射，这两个数据库不是同一个库。写入成功只能证明 loader 写成功了。

`checks/evaluation/paired-eval.mjs#liveOptions` 会核对两个后端使用不同 URL、相同 settings/policy/model，但 `J/agent/AgentConfigurationService.java#View` 不暴露“模式开关”，所以不能从配置推断两边跑的是同一种工具边界。

建议的验证方式：

- 显式配置读库，不要靠默认值；
- 写入试验专属标识；
- 分别通过两个后端自己的查询 API 读回；
- 核对各 run 的有效工具和实际子执行；
- 任何一步失败标为配置错误，不计入模型分。

不要为了图方便让 loader 写业务库。那会把评测数据和真实观测混在一起。

### 1.3 “证据非空”不是“这条具体主张被证实”

`J/telemetry/MetricQueries.java#quantile` 在缺少 `+Inf` 桶、无法有限估算等情况下返回 `null`。`J/agent/MultiSignalDiagnosticTools.java:132–135` 只用结果列表非空来设置 `hasObservations`。

结果可能是：三个分位数都是 `null`，但底层确实有真实桶观测，于是 `hasObservations=true`。这证明“查询返回了材料”，不证明“P95 升高”。

`RunEvidence.java#validate` 与 `DiagnosticReport.java#validate` 能检查：

- 引用是否存在；
- 证据是否属于本次运行；
- 候选原因是否引用了非空观测；
- 疑似来源服务是否出现在所引观测中。

它们不能证明自然语言主张本身。改进方向是把主张结构化：

- 指标名与序列身份；
- 统计量（P95、均值、增量等）；
- 当前值与基线值；
- 可计算性（是否有 `+Inf`、样本是否足够、单位是否一致）；
- 再对这些字段逐项校验。

### 1.4 源查询截断和模型看到的截断不是同一个标志

`J/agent/MultiSignalDiagnosticTools.java#sanitize/execute` 会把数组裁到 30 项，并记录 `agentViewTruncated` 与 `scope.viewTruncated`。但 `J/agent/RunEvidence.java:65#restored` 检查的是根节点和 `observations` 的 `truncated`，不检查上述展示标记。

这意味着：

- 代码只遍历保留下来的连通边，不会凭空授权被裁掉的节点；
- 但也不能声称“所有参与扩域的视图都完整”。

扩域是否允许以保留边授权，需要明确成协议；更好的做法是从类型化关系投影授权，而不是重新解析展示 JSON。

## 2. 八种容易讲错的数据语义

### 2.1 OTLP 是投影，不是改字段名

`J/telemetry/OtlpDecoder.java#logs/spans` 区分事件时间与观察时间；未知 severity 不会被当成 INFO。

`J/telemetry/OtlpValues.java#parse/attributes/unique` 限制：

- protobuf 字节数；
- 递归深度；
- 属性数量与长度。

规范化后，同一记录内出现冲突键会拒绝。跨记录用原始 key 集的 SHA-256 区分 `a.b` 和 `a_b`，避免把不同属性名压成同一个键。

几个边界：

- 排序解决的是顺序，不解决多对一映射。
- 属性文本化仍然是有损投影。
- `OtlpMetrics.java#decode/histogram` 拒绝不支持的 delta。
- 整数检查是否超过 Float64 精确范围。
- 显式桶转累计前缀和，并核对总 count。
- 没有 sum 不补零；有 sum 也不假定单调。
- 先校验完整 datapoint，才追加它的全部派生行。

### 2.2 指标：counter 重置、直方图对齐与分钟汇总

`J/telemetry/MetricQueries.java#counterChanges/histogramQuantiles` 的边界：

- counter 观察 100 → 105 → 2 → 7，观察增量是 12：105→2 视为一次重置，增量加 2；2→7 再加 5。
- 速率用首尾样本的实际时间差作分母，不按名义窗口长度外推。
- 截断或序列身份有歧义时不硬算，返回明确错误，而不是把缺失当零。
- 直方图先对齐各桶的采样时间，再计算分位数。

分钟汇总的边界在 `J/telemetry/ClickHouseMetrics.java#selection/queryBatch` 与 `deploy/clickhouse/004_v1_indexes_and_rollups.sql`：

- `metrics_1m` 里虽然有 `avgState`，但 AVG 不读它。原因：重放会按摄取次数加权。真样本 1、9，重送一次 9 后，摄取均值变成 19/3。
- 只有整分钟对齐的 `GAUGE` MIN/MAX/LAST 使用可合并状态；LAST 用时间和 ID 定序。
- AVG 仍读原始表 `FINAL`，避免重放偏权。
- `metrics_1m_epoch` 把历史原始段和新汇总段分开。
- 一次最多 10 个查询可用带编号参数的 `UNION ALL` 合并往返；它省的是网络往返，不是把计算量降十倍。
- 指标标签最多 16 个，key 最长 64、value 最长 256；`trace_id`、`span_id`、`request_id`、`user_id` 等键会被拒绝，避免高基数标签撑爆指标表。非法样本写 `.invalid`，不拖累整批。

### 2.3 Kafka 重放与 ClickHouse 去重：不是 exactly-once

如果 ClickHouse 已写成功，消费者在提交 offset 前退出，消息可能重投。

日志表使用 `ReplacingMergeTree`，查询用 `FINAL`，依赖稳定的 `(service,timestampMillis,eventId)` 做折叠。`deploy/clickhouse/001_logs.sql` 定义了这个键。

必须说清的三个“不是”：

- 不是 `eventId` 全局唯一；
- 不是跨 Kafka/ClickHouse 的端到端 exactly-once；
- 不是所有信号都用同一套去重键。

未知存储故障应重试，而不是当成脏消息跳过。坏记录走 `.invalid`，存储异常保留 offset，两条路径不能混。

`logs` 表另有 severity `set(16)` 与 message `ngrambf_v1` 跳数索引，用于过滤加速；它们不改变查询结果的语义。

### 2.4 Span 同 ID 不直接覆盖

`J/telemetry/ClickHouseSpans.java#append` 给规范化后的内部行计算 `contentHash`；`deploy/clickhouse/003_spans.sql` 的主键是 `(traceId,spanId,contentHash)`。

结果是：

- 相同投影可以折叠；
- 内容冲突的变体保留，不静默覆盖。

`TraceAssembly.java#assemble` 会排除歧义父边；缺父、环、时间不包含关系都会被标记。`ServiceTopology.java#query` 最多选 50 个 trace、2000 个 span、每条边 20 个示例。

Trace 按父指针建边，不从时序猜边。`SignalCorrelation.java#query` 里，`traceId` 匹配与服务时间上下文是两种不同强度的证据：前者说明同一条链路，后者说明时间相近；多次读取也不是共同快照。

四个边界：

- 边数不是请求数；
- 拓扑不是完整环境清单；
- `contentHash` 不是完整原始 protobuf 的哈希；
- 尾部采样仍可能丢数据。

`checks/collector/tail_sampling_test.go` 专测超大错误 trace 和容量溢出，结果仍可能丢；不能承诺“错误 trace 全保留”。

### 2.5 两处时间取整方向相反，是在保护不同的东西

`J/alert/AlertInstantTypeHandler.java` 用 BIGINT 保存 occurrence 纳秒，并检查溢出。告警源时间精度高，不能悄悄截断。

`J/agent/ObservationWindow.java#resolve` 对授权子窗向内取毫秒：

- 起点向上取整；
- 终点向下取整；
- 宁可少查一点，也不越过任务授权范围。

`F/observation-navigation.ts#correlationLocation` 对人工导航向外对齐，并标 `windowRounded`：

- 起点向下；
- 终点向上；
- 宁可多看一点上下文，也不丢边缘样本。

`MetricQueries.java#compareBaseline` 显式查询前置等长窗口；不能承诺“基线也在当前窗内”。`MultiSignalDiagnosticTools.execute` 会把 baseline scope 单列出来。

### 2.6 Mock 是观测源，不是答案生成器

`mock/src/main/java/io/rcagent/mock/ScenarioGenerator.java#next/runtimeMetrics` 在同一帧里生成相关的日志、Span、累计指标，以及模拟器自身的真实 JVM 指标。

`EmissionLoop.java#tick` 的约束：

- 只保留一个 pending frame；
- 按 signal 分别重试；
- 不造新 ID；
- 不无限积压；
- 慢帧会拖稀后续观测。

当前预设场景：`POOL_TIMEOUT`、`DOWNSTREAM_SLOW_CASCADE`、`ERROR_SPIKE_BAD_DEPLOY`、`CPU_THROTTLE_PRESSURE`、`HEALTHY_NOISE_TRAFFIC`。慢故障类场景会输出同症表层日志，需要结合调用链与指标下钻鉴别。

`checks/evaluation/loader.mjs#validateNoLeakage` 会排除相位等提示，并要求特定外部调用是 `CLIENT`。在线 mock 的子 Span kind、pool 属性与冻结样本也不是同一契约。

所以：

- 演示跑通不等于冻结评测结论；
- 在线 mock 的观测契约与离线样本要分别说明。

### 2.7 “模拟恢复”只验证了它声明的那几件事

`J/remediation/RecoveryObservation.java#evaluate/points/coverage/delta` 一次构造 9 个 selection，形成 8 项判据。

序列按 `service:epoch`、kind、unit、完整标签唯一定位。检查：

- 两个服务的 revision；
- 请求量正增量；
- 共同采样时刻上的错误比例；
- 连接池 pending 峰值；
- 连接池利用率峰值。

覆盖要求：

- 样本首尾跨度至少半个窗口；
- 端点距窗沿不超过四分之一；
- 有 `INSUFFICIENT` 时优先判证据不足；
- 不把零流量判成健康。

这不是 CPU、下游时延、部署版本等每种机制的专属验证。改进应为动作保存版本化判据，而不是继续往 8 项里塞所有可能性。

### 2.8 失去租约后为什么还能写

`J/agent/MyBatisAgentJournal.java#fence/report/modelStart/modelFinish` 的态度是：

- 拒绝旧业务的写入；
- 允许补记**已经登记过**的模型调用费用。

`InvocationLedger.java#finish` 只按 invocation 把 `STARTED` 改成终态，不赋予任务发布权。

`R/mappers/AgentMapper.xml#restoreEvidence` 给采用的检查点生成新 ID，并保留：

- `collectedRunId`；
- `adoptedFromRunId`；
- 原 `invocation_id`。

采用材料不等于重放旧审批或旧调用。

`T/FaultMatrixIT.java#leaseWindow` 分别断言：业务写被拒绝，迟到 usage 可以记录。

## 3. 传输层与预算边界

`J/common/BoundedResponseBody.java#onNext` 在复制 buffer 之前检查累计字节，超限就取消订阅。它不会先把整个响应读进内存再判断。

`J/agent/BoundedModelHttp.java#build` 的硬边界：

- 请求体最多 1 MiB；
- 响应体最多 256 KiB；
- 最多等待 30 秒。

`J/knowledge/QueryEmbeddingHttp.java#build` 的查询向量最多等待 2.5 秒。

三个预算不能互相替代：

- 字节预算限制传输；
- 字符预算限制上下文；
- token 预算限制模型计费。

`BoundedModelHttp` 与 `QueryEmbeddingHttp` 按请求创建/关闭 `HttpClient`；`ClickHouseHttp` 复用 client。是否复用要看 TLS/建连占比、取消隔离和连接池行为，不能只凭“复用更快”下结论。

## 4. 评测与性能：先报分母与环境

### 4.1 这是历史性能实验，不是三轮分析重跑

原始产物：

- [low](../evidence/stage-5/perf-profiling/low.json)
- [near](../evidence/stage-5/perf-profiling/near.json)
- [high](../evidence/stage-5/perf-profiling/high.json)
- [after](../evidence/stage-5/perf-profiling/after.json)

每档 120 秒。`checks/performance/compose.profile.yml` 使用 `PerfModel.java`，固定每轮等待 225ms，先查日志再返回证据不足。它测的是控制面与存储路径，不测真实模型推理速度。

| 档位 | 建单 offered | PG 受理 / 发布 | HTTP 429 | 已开始样本排队 P95 桶上界 | 开始→草稿 P95 桶上界 |
|---|---:|---:|---:|---:|---:|
| low，1/s | 120 | 120 / 120 | 0 | 500ms | 1000ms |
| near，3/s | 360 | 342 / 342 | 18 | 5000ms | 1000ms |
| high，7/s | 840 | 332 / 332 | 508 | 5000ms | 1000ms |
| after，7/s | 840 | 341 / 341 | 499 | 5000ms | 1000ms |

读这张表要带四个分母：

1. **high 的受理后发布率是 332/332，但 offered→发布只有 39.5%。** 大量请求在入口被 429，不能讲成“所有用户一秒拿到报告”。
2. **排空最多等 60 秒。** `checks/performance/plateau.mjs:32–41` 只等到这个上限；完成指针关联到报告才有草稿时间，没有时间的负值不计入分位数。
3. **单实例领取节拍是 350ms、一次最多一个。** 默认值下理想领取上界约 2.86 次/秒；near 的受理数/发压时长约 2.85 次/秒。数值接近只能作为下一轮实验假设，不能据此认定唯一瓶颈。还要看实际节拍、空领率、锁等待、执行槽占用和排空耗时。
4. **high 与 after 单次差 9 个发布，不足以承诺稳定提升。**

### 4.2 规则评测不是模型评测

`checks/evaluation/paired-eval.mjs#paired/summarize` 每病例重复 3 次。第二轮内存执行 rule 得到 36/36，独立 holdout ID 6 个。归档结果里两个模型模式都标“未跑”。

`scorer.mjs#scoreFrozen` 分开计：

- 引用是否有效；
- 内容是否被支持；
- 健康样本是否误报；
- 证据不足时是否拒答；
- usage 覆盖。

`paired.test.mjs` 的第 31 个 Span 负例要求：只看到前 30 项时，必须诚实拒答。

`rule-baseline.mjs#project` 对正文只取最新 20 条，却从目标服务的全部日志收集 traceId 并自动展开。模型收到的是任务，不是同一份证据包。

三轮正/反/正的策略顺序也不是完全位置平衡。比较的是端到端策略，不是纯推理能力。正确做法是按病例配对，固定输入、真值、裁判版本，而不是把 repeats 当独立样本。

尾延迟口径：`eval.mjs` 在首次观察到终态时定格 `elapsedMs`，再输出 P50/P95；它不是把每秒采样都当成独立请求。

### 4.3 故障矩阵不是 92 种线上故障

[故障矩阵摘要](../evidence/stage-5/fault-matrix/run-b0cf2a0b-9674-446b-bb95-f644bf3cf69c/summary.json) 记录：

- 92 trials；
- 基线 `db3e9f2…`；
- `dirtyWorktree:true`。

`T/FaultMatrixIT.java#runMatrix` 是 9 个窗口各 10 次，再加两项验证。它不是 92 种真实线上故障，也不是本次干净 HEAD 的运行证明。

## 5. 历史实测、简历口径与验证边界

> 以下数字来自旧基线，未在 `a9ec9f9` 重测。写简历或面试引用时必须带“历史实测”与基线，不能包装成当前提交的成绩。

### 5.1 可用的四段简历表述

**① 统一遥测治理与 ClickHouse 建模**

设计 OTLP → Kafka → ClickHouse 异步管道，接入 OTel Collector `:8888` 自监控与 Mock 真实 JVM 指标；实施指标标签数量/长度限制及特定高基数键拦截（写入 `.invalid` 隔离）；做 Kafka 批消费调优；为 `logs` 建跳过索引（severity 用 `set(16)`，message 用 `ngrambf_v1`）；按 OTLP `body` 正文模式聚合，构建 `metrics_1m` GAUGE 分钟级物化视图（AVG 保留原始 `FINAL`，防重放偏差）。

历史实测（`batchSize=500`，20 秒稳态）：HTTP `202` 接入 80,500 行（3,997.6 rows/s）；Redis Lua 令牌桶拒绝超额 136 次 `429`。旧评测只在开始和结束时记录 0 积压、0 `.invalid` 死信，不代表整个过程中从未积压。

**② 受控 ReAct Agent 运行时与工具体系**

以 PostgreSQL 有界任务队列和 `lease_token` fencing 驱动异步诊断；任务取消同步保护 `replay_safe=false` 进入 `NEEDS_ATTENTION`；提供日志模式聚合、重置感知 `COUNTER` 增量/速率、直方图分位数、等长基线对比等分析工具。

实现参数级指纹一次性审批、不可信数据边界、上下文超限折叠旧证据 ID（含 `read_evidence` 有界摘录与折叠）、`RunBudget` 原子批量预留、工具批次超预算/末轮转 `REPORT_ONLY`、报告 JSON 围栏剥离与单次有界自愈，并通过 `RUN_METRICS` 持久化真实 Token 与分阶段毫秒耗时。

历史实测（HEAD `ceb4b51`，5 类 Mock 场景真实接入 DeepSeek）：5/5 `PUBLISHED`；4/4 故障根因命中；1/1 健康拒诊；ClickHouse 强引用率 99.07%（106/107）；终态延迟 P50 19.28s / P95 21.35s；5 场景共消耗 346,803 Tokens，工具 0 报错。

**③ Redis 热路径优化与混合检索收敛**

新增 `VolatileReadCache`（20 秒易失 TTL + 单机请求合并 + Fail-open 降级）加速服务发现与查询向量缓存。历史实测 `/api/telemetry/services` 冷→热耗时从 160.35 ms 降至 6.92–24.92 ms；稳态压测 Redis 命中 160 hits / 1 miss。

落地“关键词 + pgvector”RRF 混合检索与 `embedding_request` 单账本管理。检索模块无向量 Key 时返回 `KEYWORD` / `EMBEDDING_NOT_CONFIGURED`；当前 `ToolDefinitions.effectiveTools` 不向诊断 Agent 开放知识或工作区工具。补齐管理员只读 `/api/telemetry/kafka-health` 与 PG 建单准入：手工队列满返回 429，告警队列满返回 503。

**④ 可靠状态推送、模拟恢复闭环与低资源落地**

基于 `AFTER_COMMIT` + Redis Pub/Sub 唤醒 + PostgreSQL 游标补读实现可断线续传 SSE。历史环境启动过含 Mock 的观测栈；3520 MiB 只是核心服务的内存限额之和，不是全栈实测占用。

实测完成 `POOL_TIMEOUT` 诊断 → `RESTORE_MOCK_OUTPUT`（`APPLIED`）→ 默认 5 秒稳定期、60 秒观察窗、20 秒入库宽限后独立重查 `SIMULATED_RECOVERED`（8/8 判据 PASS）→ `/recheck` 复核 PASS 的全链路闭环。

### 5.2 测试计数：旧版手册的历史记录

旧版手册记录 646 项离线测试通过：

- 后端 Maven 419，含 `MigrationVersionTest`、JDBC 列序、多维指标下钻、元数据发现隔离、`NO_ANOMALY_OBSERVED`、审批拒绝恢复、定向预案回归；
- Mock 23；
- 前端 `typecheck` / `check:styles` / 40 个文件 182 单测 / `build`；
- 部署静态 5；
- Collector Go 6；
- 评测 7；
- 压测 4。

这些是历史记录，不能替代当前提交的测试结果。

### 5.3 验证边界汇总

| 维度 | 已有验证记录 | 尚未验证 / 需人工验收 |
|---|---|---|
| 单元测试与静态检查 | 旧版手册记录 646 项离线测试通过；后端 419 含迁移版本、JDBC 列序、多维指标下钻、元数据发现隔离、`NO_ANOMALY_OBSERVED`、审批拒绝恢复、定向预案回归 | 真实生产多节点高并发；PostgreSQL 多连接复杂锁竞争 |
| 本地容器与性能压测 | 历史基线 `ceb4b51` 验证低资源 Compose + Mock 10 容器全栈运行、Flyway `V1–V18`、`004` ClickHouse 索引/物化视图、`v1-burst`/`v1-steady` 压测、Redis 冷/热缓存命中、无向量 Key 降级；后续 `FlywayMigrationIT` 覆盖空 PG17 库迁移及校验 V1–V24 | 带存量数据的升级与定向预案端到端联调未在本次核对中重跑；跨机 TLS、长周期磁盘淘汰、真实外部 Embedding 模型索引 |
| 端到端与 AI 效果 | 历史基线 `ceb4b51` 真实 DeepSeek API 跑通 5 场景 Live Eval（5/5 `PUBLISHED`，4/4 故障命中，1/1 健康拒诊，99.07% 强引用，P50 19.28s / P95 21.35s）及 `POOL_TIMEOUT → RESTORE_MOCK_OUTPUT → SIMULATED_RECOVERED` 闭环 | 冻结评测归档仅为离线规则 36/36（独立 holdout 6 个）；单角色/多角色 live 对照均未运行；人工登录浏览器走查与 Linux Docker 28+ 工作区隔离 |

## 6. 审查清单：把不足讲成可验证的改进

以下都是“当前缺口 → 验收方式”，除特别说明外均**未实现**。

### 6.1 调度与租约

**① `recover` 的判定顺序可能掩盖副作用**

位置：`R/mappers/TaskMapper.xml:99–106#recover`。

现状：`queue_deadline_at` 先于 `NOT replay_safe` 判定。已经运行且副作用未知的任务，可能被记成 `FAILED/QUEUE_TIMEOUT`。`cancel`/`finish` 的优先级不同。

验收：先明确“排队期限是否约束已领取任务”，补“已过队列期限 × 租约过期 × unsafe”的测试矩阵，再调整 `CASE`。

**② 单例锁与固定线程池限制扩容**

位置：`J/task/MyBatisExecutionStore.java#claimNext`、`SchedulingProperties.java`、`DiagnosisPool.java`。

现状：单例锁、`@Max(2)` 和固定线程池。加实例不等于全局并发 ×N。

验收：若锁/领取时间占主导，先拆“扫过期”与“领取”，再使用显式容量槽位。不能只替成 `SKIP LOCKED` 就丢掉总配额。

### 6.2 摄取与存储

**③ 单 record 有界，整个 poll 仍会膨胀**

位置：`J/telemetry/TelemetryKafkaConfiguration.java#factory`、`KafkaBatches.java#consumeDecoded`、`StorageAdmission.java#acquire`。

现状：主 topic 两分区一副本；存储失败无限固定退避；本机 4 读/2 写保护 ClickHouse。单 record 有界，但整个 poll 会展开对象，再构造大字符串。

验收：先看分区 lag、解码行数/字节和分配量，再决定扩副本、分区或批次；存储批次按编码字节切分，保留重放语义。

**④ 尾采样在导出 Kafka 之前**

位置：`deploy/otel/tail-sampling.yml`、`deploy/otel/collector.yml`。

现状：尾采样发生在导出 Kafka 之前；导出时按 traceId 分区不能补救进入不同 Collector 的碎片。

验收：扩采样器前先按 traceId 路由，再测迟到与溢出；不可承诺错误 trace 全保留。

### 6.3 Agent 运行时

**⑤ SSE 订阅名额与重复读页**

位置：`J/agent/AgentEventStreams.java`、`F/run-event-synchronization.ts`。

现状：每实例 16 个订阅名额；热门任务重复读页；客户端事件频繁失效 `task/tasks/recovery`；历史从 0 最多拉 20×100。

验收：按 task 合并读取与客户端失效，支持尾页和向前翻；不要取消持久游标。

**⑥ 审批等待占用 worker 与活跃配额**

位置：`J/agent/ApprovalGate.java#authorize`、`R/mappers/TaskMapper.xml#activeRuns`。

现状：500ms 轮询不持长事务，但审批等待占 worker 和活跃配额。

验收：只有大量人工审批成为现实需求时，才引入持久 continuation，并证明恢复的是“精确参数的一次调用”，不是重放对话。

**⑦ manifest 与 SDK 各写一遍配置，主循环职责过多**

位置：`J/agent/AgentRuntimeConfiguration.java#diagnosticExecutor`、`DeepSeekDiagnosticModel.java`。

现状：manifest 与 SDK 各写一遍 temperature/maxTokens；主循环多职责。

验收：共用不可变 `EffectiveRunConfig`，再拆模型轮、工具批与报告发布；不要先引入重型工作流框架。

### 6.4 检索与缓存

**⑧ 版本比对与最近邻的执行方式偏重**

位置：`J/knowledge/EmbeddingService.java#counts`、`HybridKnowledgeSearch.java#search`、`R/mappers/EmbeddingMapper.xml#nearest`。

现状：查询前把发布版本与全部条目版本拉到 JVM 比对，连关键词降级前也做；最近邻先 materialize 合格集合再算分。

验收：coverage 用 SQL 聚合/统计；再按空间评估 ANN 的计划、召回率和版本隔离，不要以 `LIMIT 20` 断言只算了 20 次。

**⑨ 重查询仍可能贵**

位置：`J/telemetry/VolatileReadCache.java#read`、`ClickHouseLogs.java#query/patterns`。

现状：本机合并，pending 达阈值直接回源；关键词、`FINAL`、OFFSET 和模式聚合仍可能贵。

验收：按扫描字节与回源数定位；重查询独立预算、键集分页、热点 TTL 抖动。

### 6.5 配置、迁移与安全

**⑩ cooldown 字段存在但未使用**

位置：`R/application.yml#rcagent.alerts`、`J/alert/AlertConfiguration.java#alertPlanner`、`AlertTaskPolicy.java#decide`。

现状：cooldown 字段存在，当前建单按 occurrence/novel 等判定，未使用冷却秒数。

验收：废弃无效配置，或先定义不同 occurrence 的冷却语义。

**⑪ V18 去外键不是“全库无外键”**

位置：`R/db/migration/V18__v0_convergence_simplification.sql:1–13`、`V24__agent_invocation_ledger_and_evidence_scope.sql`。

现状：V18 按 schema 枚举外键，不是业务表白名单；V24 新表又有指向任务的外键。

验收：使用专用 schema、升级前检查、从存量库测试；不能说“全库无 FK”，也不能把 V18 理解成永久禁用外键。

**⑫ 坏回执会拖住整次验证 tick**

位置：`J/remediation/VerificationWorker.java#tick/register`。

现状：坏回执 JSON 的异常能跳出整次 tick，批尾才推进游标；可能重复卡同一批。

验收：逐条隔离坏回执，独立注册与回收/领取；补“坏记录不拖其他任务”的测试。

**⑬ 合法多信号结果也会撞字符上限**

位置：`J/agent/MultiSignalDiagnosticTools.java#execute`、`DiagnosticRuntime.java#recoverable`。

现状：超过 24000 字符的合法多信号结果报 `AGENT_TOOL_RESULT_LIMIT`，不属于可修正的 422 白名单。

验收：返回缩窗提示，或有界摘要与续读；不要靠盲目加上下文。

**⑭ 模型输出没有统一脱敏**

位置：`J/knowledge/KnowledgeService.java#fromReport/text`、`J/agent/DiagnosticReport.java#text`、`MyBatisAgentJournal.java#report`。

现状：导入知识会处理文本，但原始报告持久化只校验长度/引用并直接序列化，不是任意输出落库前统一脱敏。

验收：按字段治理模型输出、保持证据标识稳定、用合成数据测试；不承诺识别所有秘密。

**⑮ 单管理员、无租户、可选 Docker 控制面**

位置：`J/auth/SecurityConfig.java#users`、`J/task/TaskService.java#get/list`、`compose.workspace.yml`。

现状：单 ADMIN 语义、无租户查询条件；可选控制面可接触 Docker socket。

验收：多团队前先做资源归属、读写与 SSE 一致授权；隔离 Docker 控制面，不把“容器内降权”当成控制面安全。

## 7. 前端反例与“流量 ×10”

### 7.1 四个前端反例

**① DST 回拨后的第二个 01:30 点击“近一小时”**

证据：`F/components/TimeRangePicker.vue:27–33#applyPreset` 把精确时间戳转成本地墙钟串；`F/observation-navigation.ts:23–39#useObservationWindow` 对新输入按本地时间解析。两端可能都显示 01:30。

修法：预设传 instant，只有手输需要消歧；测试要点击预设，不能只测深链恢复。

**② 提交 A 尚未返回，用户改出草稿 B**

证据：`F/components/TaskForm.vue:34–59#submit/onSuccess` 虽然换了 `requestId`，成功仍 `emit`；`F/views/TasksView.vue#onCreated` 会导航。

修法：建单幂等不保证 UI 所有权；导航前核对提交代次，或锁住整份编辑意图。

**③ 证据页从第 2 页切到数据很少的新深链**

证据：`F/views/EvidenceView.vue:51–66,96–107,673–696`，route watcher 不像 search 那样清 `samplePage`。

修法：页码绑定已提交查询，身份变化统一复位；区分“数据为空”和“当前切片为空”。

**④ 另一标签页发布 embedding 新版本**

证据：`F/components/EmbeddingPanel.vue:17–30` 的 watcher 用新 settings 替换未保存表单；后端版本检查来不及保护草稿。

修法：分离 `serverSnapshot`、`baseVersion`、`dirtyDraft`；新版本到达时提示合并。

### 7.2 回答“流量 ×10”前先问流量是什么

- **摄取量**：看 Kafka lag、ClickHouse 写入/扫描、排空对账。
- **活跃诊断数**：看 `DiagnosticRuntime.Metrics.summary` 的 model/tool/delegation 时间和排队。
- **观看人数**：看按订阅读放大。

优化后还要回归四个语义：

- 旧 run 不发布；
- 重复告警不多建任务；
- AVG 重放不偏；
- 证据不足能拒答。

提升了吞吐却改变这些语义，不算成功。
