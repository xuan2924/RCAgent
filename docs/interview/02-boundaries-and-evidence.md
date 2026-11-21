# 02 · 实现边界、评测与扩容

[手册入口](../interview-qa.md) · [核心链路](01-system-and-decisions.md) · [事故题](03-failures-and-interview.md)。基线 `a9ec9f9`。`J/` = `backend/src/main/java/io/rcagent/`，`R/` = `backend/src/main/resources/`，`F/` = `frontend/src/`。

## 1. 四个要先校正的说法

**① 有 handler、有配置页面，不等于模型能调用。** `J/agent/AgentRuntimeConfiguration.java#diagnosticExecutor` 注入知识与工作区 handler，却用 `ToolDefinitions.java:296–303#effectiveTools` 决定允许集合：放行 LOGS、OBSERVATIONS、READ_EVIDENCE；DELEGATION 看开关，其他 handler 为 false，再过滤策略。即使策略设 AUTO、部署打开工作区，也不会在当前生产装配里放行 `search_knowledge/workspace`。`J/workspace/WorkspaceService.java#capabilities` 的 available 等同于部署 enabled，不是 Docker 探活。管理端知识导入/索引和工作区材料/清理有独立 API。现场应分别拿出 **handler 实现 → 生产装配 → 本 run manifest 的 tools → 实际调用回执**，四种证据不能互换。

**② 冻结数据写成功，不证明被测后端读到了它。** `checks/evaluation/loader.mjs:38–59#loadFrozen` 只装载并核对 `rcagent_eval_*` 的 `logs/metrics/spans`；`J/telemetry/ClickHouseHttp.java:36#execute` 却固定 `database=rcagent`，`TelemetryProperties.java#isSafeEndpoint` 不允许 URL 自带 query。没有额外代理/表映射时两者不是同一库。`checks/evaluation/paired-eval.mjs#liveOptions` 核对不同 URL、相同 settings/policy/model，但 `J/agent/AgentConfigurationService.java#View` 不暴露模式开关。**建议**显式配置读库，写入试验专属标识并经两个后端各自的查询 API 读回；再核对各 run 的有效工具和实际子执行，失败标为配置错误，不计模型分。不要为图方便让 loader 写业务库。

**③ “证据非空”不是“这条具体主张被证实”。** `J/telemetry/MetricQueries.java#quantile` 对无 `+Inf`、无法有限估算等情况返回 null；`J/agent/MultiSignalDiagnosticTools.java:132–135` 用结果列表非空设置 `hasObservations`。即使三个分位数均为 null，也可能有真实桶观测。`RunEvidence.java#validate` 和 `DiagnosticReport.java#validate` 能检查引用与归属，不能证明“P95 升高”。改进时先把主张结构化为指标、序列、统计量、当前/基线值与可计算性，再对这些字段校验。

**④ 源查询截断和模型看到的截断不是同一标志。** `MultiSignalDiagnosticTools.java#sanitize/execute` 将数组裁至 30，并记录 `agentViewTruncated`、`scope.viewTruncated`；`J/agent/RunEvidence.java:65#restored` 检查根节点与 observations 的 `truncated`，不检查上述展示标记。代码只遍历保留下来的连通边，不会凭空授权被裁掉的节点，但也不能声称“所有参与扩域的视图都完整”。应明确是否允许以保留边授权，最好从类型化关系投影授权，而不是重新解析展示 JSON。

## 2. 六种容易讲错的数据语义

| 面试官问 | 源码与可守住的答案 |
|---|---|
| OTLP 转换是改字段名吗？ | `J/telemetry/OtlpDecoder.java#logs/spans` 区分事件时间与观察时间，不把未知 severity 当 INFO；`OtlpValues.java#parse/attributes/unique` 限 protobuf 字节、递归与属性，规范化后同记录冲突拒绝，跨记录以原始 key 集 SHA-256 区分 `a.b` 和 `a_b`。排序解决顺序，不解决多对一映射；属性文本化仍是有损投影。`OtlpMetrics.java#decode/histogram` 拒绝不支持的 delta，整数检查 Float64 精度；显式桶转累计前缀和，核总 count；无 sum 不补零，sum 不假定单调。先校验完整 datapoint 才追加其全部派生行。 |
| Span 同 ID 为何不直接覆盖？ | `J/telemetry/ClickHouseSpans.java#append` 给规范化内部行算 contentHash，`deploy/clickhouse/003_spans.sql` 的键为 `(traceId,spanId,contentHash)`；相同投影可折叠、冲突变体保留。`TraceAssembly.java#assemble` 排除歧义父边；`ServiceTopology.java#query` 最多选 50 个 trace、2000 个 span、每边 20 个示例。边数不是请求数，哈希也不是完整原始 protobuf 的哈希。`checks/collector/tail_sampling_test.go` 还专测超大错误 trace 和容量溢出仍可能丢。 |
| 为什么两处时间取整方向相反？ | `J/alert/AlertInstantTypeHandler.java` 用 BIGINT 保存 occurrence 纳秒并检查溢出；`J/agent/ObservationWindow.java#resolve` 对授权子窗向内取毫秒；`F/observation-navigation.ts#correlationLocation` 对人工导航向外对齐并标 `windowRounded`。前者怕越权，后者怕丢上下文。`MetricQueries.java#compareBaseline` 显式查前置等长窗口，不应承诺基线也在当前窗内；`MultiSignalDiagnosticTools.execute` 单列 baseline scope。 |
| Mock 是诊断答案生成器吗？ | `mock/src/main/java/io/rcagent/mock/ScenarioGenerator.java#next/runtimeMetrics` 同帧生成相关日志、Span、累计指标及模拟器本身的真实 JVM 指标；`EmissionLoop.java#tick` 只保留一个 pending frame，按 signal 重试，不造新 ID、不无限积压，但慢帧拖稀后续观测。`checks/evaluation/loader.mjs#validateNoLeakage` 排除相位等提示，并要求特定外部调用是 CLIENT；在线 mock 子 Span 的 kind、pool 属性与冻结样本并非相同契约。演示跑通不是冻结评测结论。 |
| “模拟恢复”具体验证了哪些事？ | `J/remediation/RecoveryObservation.java#evaluate/points/coverage/delta` 一次构造 9 个 selection；按 `service:epoch`、kind、unit、完整标签唯一定位序列。检查两服务 revision、正请求增量、共同采样时刻上的错误比例，以及连接池 pending、峰值利用率。样本首尾跨度至少半窗，端点距窗沿不超过四分之一；有 INSUFFICIENT 时优先证据不足，不将零流量判健康。这不是 CPU、下游时延、部署版本等每种机制的专属验证，改进应为动作保存版本化判据。 |
| 失去租约后为什么还能写？ | `J/agent/MyBatisAgentJournal.java#fence/report/modelStart/modelFinish`：拒绝旧业务写，却允许补记已登记调用的费用；`InvocationLedger.java#finish` 仅按 invocation 从 STARTED 变终态，不赋予任务发布权。`R/mappers/AgentMapper.xml#restoreEvidence` 给采用的检查点新 ID，保留 collectedRunId、adoptedFromRunId 和 invocation 归属；采用材料不等于重放旧审批/调用。`backend/src/test/java/io/rcagent/FaultMatrixIT.java#leaseWindow` 分别断言业务写拒绝、迟到 usage 可记。 |

**传输层的另一道边界：**`J/common/BoundedResponseBody.java#onNext` 在复制 buffer 前检查累计字节，超限取消订阅。`J/agent/BoundedModelHttp.java#build` 限 1 MiB 请求、256 KiB 响应、至多 30 秒等待；`J/knowledge/QueryEmbeddingHttp.java#build` 的查询向量等待 2.5 秒。字节、字符、token 三种预算不能互代。两者按请求建/关 HttpClient，区别于 `ClickHouseHttp` 复用 client；先测 TLS/建连占比，再决定复用与取消的隔离粒度。

## 3. 有数字的地方，先报分母与环境

**历史性能实验，不是三轮分析重跑。** 原始产物：[low](../evidence/stage-5/perf-profiling/low.json)、[near](../evidence/stage-5/perf-profiling/near.json)、[high](../evidence/stage-5/perf-profiling/high.json)、[after](../evidence/stage-5/perf-profiling/after.json)。每档 120 秒。`checks/performance/compose.profile.yml` 使用 `PerfModel.java` 固定每轮等待 225ms，先查日志再返回证据不足，不测真实模型推理速度。

| 档位 | 建单 offered | PG 受理 / 发布 | HTTP 429 | 已开始样本排队 P95 桶上界 | 开始→草稿 P95 桶上界 |
|---|---:|---:|---:|---:|---:|
| low，1/s | 120 | 120 / 120 | 0 | 500ms | 1000ms |
| near，3/s | 360 | 342 / 342 | 18 | 5000ms | 1000ms |
| high，7/s | 840 | 332 / 332 | 508 | 5000ms | 1000ms |
| after，7/s | 840 | 341 / 341 | 499 | 5000ms | 1000ms |

- high 的受理后发布率 332/332，但 offered→发布仅 **39.5%**。`checks/performance/plateau.mjs:32–41` 排空最多等待 60 秒，完成指针关联到报告才有对应草稿时间，无时间的负值不计入分位数。不能说“所有用户一秒获得报告”。
- `J/task/PgTaskWorker.java#poll` 默认每 350ms、一次最多领一个。单实例若确用默认值，理想领取上界约 2.86 次/s，near 的受理数/发压时长约 2.85/s。数值接近是**下一轮实验假设**，不是识别唯一瓶颈；还需观测实配节拍、空领率、锁等待、执行槽占用及排空耗时。高/after 单次差 9 个发布，不足以承诺稳定提升。
- **规则评测不是模型评测。** `checks/evaluation/paired-eval.mjs#paired/summarize` 每病例重复 3 次。第二轮内存执行 rule 36/36，独立 holdout ID 6 个；[归档结果](../evidence/stage-5/holdout-eval/rule/results.json) 两个模型模式均标未跑。`scorer.mjs#scoreFrozen` 分开计引用有效、内容支持、健康误报、证据不足时拒答和 usage 覆盖。`paired.test.mjs` 的第 31 个 Span 负例要求仅见前 30 项时诚实拒答。
- `rule-baseline.mjs#project` 对正文只取最新 20 条，却从目标服务全部日志收集 traceId 并自动展开；模型收到的是任务而非同一份证据包。三轮正/反/正的全策略顺序也非完全位置平衡。比较的是端到端策略，不是纯推理能力；宜按病例配对，固定输入、真值、裁判版本，而非将 repeats 当独立样本。
- [故障矩阵摘要](../evidence/stage-5/fault-matrix/run-b0cf2a0b-9674-446b-bb95-f644bf3cf69c/summary.json) 记录 92 trials、基线 `db3e9f2…`、`dirtyWorktree:true`。`FaultMatrixIT.java#runMatrix` 是 9 个窗口各 10 次，再加两项验证；不是 92 种真实线上故障，也不是本次干净 HEAD 的运行证明。

## 4. 审查清单：把不足讲成可验证的改进

| 位置 | 当前缺口 | 演进与验收方式（非已实现） |
|---|---|---|
| `R/mappers/TaskMapper.xml:99–106#recover` | `queue_deadline_at` 先于 `NOT replay_safe` 判定。已经运行且副作用未知的任务，可能被记为 `FAILED/QUEUE_TIMEOUT`。cancel/finish 的优先级不同。 | 明确排队期限是否约束已领取任务，补“已过队列期限 × 租约过期 × unsafe”测试再调 CASE。 |
| `J/task/MyBatisExecutionStore.java#claimNext`、`SchedulingProperties.java`、`DiagnosisPool.java` | 单例锁、`@Max(2)` 和固定线程池；加实例不等于全局并发 ×N。 | 若锁/领取时间占主导，拆扫过期与领取，使用显式容量槽位；不能只替成 `SKIP LOCKED` 就丢了总配额。 |
| `J/telemetry/TelemetryKafkaConfiguration.java#factory`、`KafkaBatches.java#consumeDecoded`、`StorageAdmission.java#acquire` | 主 topic 两分区一副本；存储失败无限固定退避。本机 4 读/2 写保护 CH。单 record 有界，但整个 poll 会展开对象、再构造大字符串。 | 看分区 lag、解码行数/字节和分配量再扩副本、分区、批次；按编码字节分存储批次，保留重放语义。 |
| `deploy/otel/tail-sampling.yml`、`deploy/otel/collector.yml` | 尾采样在导出 Kafka 之前；导出时按 traceId 分区不能补救进入不同 Collector 的碎片。 | 扩采样器前先按 traceId 路由，再测迟到与溢出；不可承诺错误 trace 全保留。 |
| `J/agent/AgentEventStreams.java`、`F/run-event-synchronization.ts` | 每实例 16 个订阅名额，热门任务重复读页；客户端事件频繁失效 task/tasks/recovery，历史从 0 最多拉 20×100。 | 按 task 合并读取与客户端失效，支持尾页和向前翻；不取消持久游标。 |
| `J/knowledge/EmbeddingService.java#counts`、`HybridKnowledgeSearch.java#search`、`R/mappers/EmbeddingMapper.xml#nearest` | 查询前把发布版本与全部条目版本拉到 JVM 比对，连关键词降级前也做；最近邻先 materialize 合格集合再算分。 | coverage 用 SQL 聚合/统计；再按空间评估 ANN 的计划、召回率和版本隔离，不以 `LIMIT 20` 断言只算 20 次。 |
| `J/agent/ApprovalGate.java#authorize`、`R/mappers/TaskMapper.xml#activeRuns` | 500ms 轮询不持长事务，但审批等待占 worker 和活跃配额。 | 需要大量人工审批才引入持久 continuation，并证明恢复的是精确参数的一次调用，而不是重放对话。 |
| `J/telemetry/VolatileReadCache.java#read`、`ClickHouseLogs.java#query/patterns` | 本机合并，pending 达阈值直接回源；关键词、`FINAL`、OFFSET 和模式聚合仍可能贵。 | 按扫描字节与回源数定位；重查询独立预算、键集分页、热点 TTL 抖动。 |
| `J/agent/AgentRuntimeConfiguration.java#diagnosticExecutor`、`DeepSeekDiagnosticModel.java` | manifest 与 SDK 各写一遍 temperature/maxTokens；主循环多职责。 | 共用不可变 EffectiveRunConfig，再拆模型轮、工具批与报告发布，不先引入重型工作流框架。 |
| `R/application.yml#rcagent.alerts`、`J/alert/AlertConfiguration.java#alertPlanner`、`AlertTaskPolicy.java#decide` | cooldown 字段存在，当前建单按 occurrence/novel 等判定，未用冷却秒数。 | 废弃无效配置或先定义不同 occurrence 的冷却语义。 |
| `R/db/migration/V18__v0_convergence_simplification.sql:1–13`、`V24__agent_invocation_ledger_and_evidence_scope.sql` | V18 按 schema 枚举外键，非业务表白名单；V24 新表又有 FK。 | 专用 schema、升级前检查、从存量库测试，不能说“全库无 FK”。 |
| `J/remediation/VerificationWorker.java#tick/register` | 坏回执 JSON 的异常能跳出整次 tick，批尾才推进游标；可能重复卡同一批。 | 逐条隔离坏回执，独立注册与回收/领取；补坏记录不拖其他任务的测试。 |
| `J/agent/MultiSignalDiagnosticTools.java#execute`、`DiagnosticRuntime.java#recoverable` | 超 24000 字符的合法多信号结果报 `AGENT_TOOL_RESULT_LIMIT`，不属于可修正的 422 白名单。 | 返回缩窗提示或有界摘要与续读，不靠盲目加上下文。 |
| `J/knowledge/KnowledgeService.java#fromReport/text`、`J/agent/DiagnosticReport.java#text`、`MyBatisAgentJournal.java#report` | 导入知识会处理文本，但原始报告持久化校验长度/引用并直接序列化，非任意输出落库前统一脱敏。 | 按字段治理模型输出、保持证据标识稳定，用合成数据测，不承诺识别所有秘密。 |
| `J/auth/SecurityConfig.java#users`、`J/task/TaskService.java#get/list`、`compose.workspace.yml` | 单 ADMIN 语义、无租户查询条件；可选控制面可接触 Docker socket。 | 多团队前先做资源归属、读写与 SSE 一致授权；隔离 Docker 控制面，不把容器内降权当控制面安全。 |

### 前端的四道反例题

| 当出现…… | 证据 | 应如何修 |
|---|---|---|
| DST 回拨的第二个 01:30 点击“近一小时” | `F/components/TimeRangePicker.vue:27–33#applyPreset` 将精确时间戳转为本地墙钟串；`F/observation-navigation.ts:23–39#useObservationWindow` 对新输入本地解析。两端可能都显示 01:30。 | 预设传 instant，仅手输需要消歧；测试点击预设而非只测深链恢复。 |
| 提交 A 尚未返回，用户改出草稿 B | `F/components/TaskForm.vue:34–59#submit/onSuccess` 虽换 requestId，成功仍 emit；`F/views/TasksView.vue#onCreated` 会导航。 | 建单幂等不保证 UI 所有权；导航前核对提交代次或锁住整份编辑意图。 |
| 证据页从第 2 页切到数据很少的新深链 | `F/views/EvidenceView.vue:51–66,96–107,673–696`，route watcher 不像 search 那样清 `samplePage`。 | 将页码绑定已提交查询，身份变化统一复位；区分数据空与切片空。 |
| 另一标签页发布 embedding 新版本 | `F/components/EmbeddingPanel.vue:17–30` 的 watcher 用新 settings 替换未保存表单；后端版本检查来不及保护草稿。 | 分离 serverSnapshot/baseVersion/dirtyDraft，新版本到达提示合并。 |

**回答“流量 ×10”前先问流量是什么。** 摄取量看 Kafka lag、CH 写入/扫描与排空对账；活跃诊断数看 `DiagnosticRuntime.Metrics.summary` 的 model/tool/delegation 时间和排队；观看人数看按订阅读放大。优化后还要回归旧 run 不发布、重复告警不多建、AVG 重放不偏、证据不足能拒答。提升了吞吐却改变这些语义，不算成功。
