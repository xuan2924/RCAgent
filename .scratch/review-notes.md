# RCAgent Review & 加固笔记（面试话术 + 演进备忘）

> 基线提交：`425cf78`（在 `ea8e270` 基础上由 `pi` 全量审查并完成 17 项核心修复；以下仅记录对后续面试、演进和实机联调有用的干货）。

---

## 一、面试高光素材：已落地的 17 个硬核工程修复

1. **Prometheus + OTel 自动告警标签失配（`ALM01`）**
   - **坑**：OTel Collector `prometheusexporter` 会从资源 `service.name` 生成导出的 `job` 标签，而 [prometheus.yml](deploy/prometheus/prometheus.yml#L12-L13) 原设 `honor_labels: true` 保留了它，导致 [alerts.yml](deploy/prometheus/alerts.yml#L8-L16) 过滤 `job="otel-applications"` 永远选不中 `mock-orders`/`mock-gateway`。
   - **修法**：改 `honor_labels: false` 保留抓取任务身份并将来源 `job` 重命名为 `exported_job`；同时将 `rules.test.yml` 夹具对齐真实抓取标签，用 `promtool test rules` 验证 4 组全绿。
2. **告警冷却合并上下文只写不读（`ALM02`）**
   - **修法**：[AlertMapper.xml](backend/src/main/resources/mappers/AlertMapper.xml) 补齐 `listTaskAlertContexts` 有界查询，[DiagnosticRuntime.java](backend/src/main/java/io/rcagent/agent/DiagnosticRuntime.java) 启动时把脱敏、限长的关联告警（含 `resolved` 与截断标记）作为不可信 JSON 注入模型输入。
3. **跨服务扩域安全围栏与截断保护（`OBS01`）**
   - **坑**：[TraceAssembly.java](backend/src/main/java/io/rcagent/telemetry/TraceAssembly.java) 先截断再判冲突；若第 1001 行才是冲突 Span 版本，残缺视图仍可能被用于自动扩域。
   - **修法**：[RunEvidence.java](backend/src/main/java/io/rcagent/agent/RunEvidence.java#L57-L66) 校验若响应 `truncated` / `agentViewTruncated` 为 `true`，禁止据此扩展可查服务范围。
4. **租约恢复证据不免除本轮真查（`RUN01`）**
   - **修法**：`RunEvidence` 区分 `restored(...)`（采用旧 checkpoint）与 `saved(...)`（本轮实际查询），交报告前强制 `hasCurrentRunObservationQuery()`。
5. **审批等待不饿死同批只读子角色（`RUN04`）**
   - **坑**：单批最多委派 3 个子角色，而 [RoleExecutorPool.java](backend/src/main/java/io/rcagent/agent/RoleExecutorPool.java#L12-L18) 原仅 2 线程且审批在线程内同步轮询。
   - **修法**：有界池核心/最大线程扩至 4（队列 2），并补充 `RoleDelegationsTest` 验证 2 个阻塞任务下第 3 个 `AUTO` 仍能立即执行。
6. **生产审批门保留只读参数自愈机会（`RUN03`）**
   - **修法**：[ApprovalGate.java](backend/src/main/java/io/rcagent/agent/ApprovalGate.java#L59-L66) 将只读 `AUTO` 工具的参数格式错误抛出受控 `InvalidAutoParameters`，让 `DiagnosticRuntime` 转成 `TOOL_ERROR` 引导模型自纠（非 `AUTO` / 拒绝 / 越权继续立即终止）。
7. **Reset-Aware Counter 交集掩盖重置修复（`REC01`）**
   - **坑**：求 `http.server.request.count` 与 `log.error.count` 时间戳交集后再判单调，交集外时刻的误差清零会被漏掉从而误报 `SIMULATED_RECOVERED`。
   - **修法**：[RecoveryObservation.java](backend/src/main/java/io/rcagent/remediation/RecoveryObservation.java#L139-L142) 在 `retainAll` 求交集**之前**先分别校验两条完整序列的单调性。
8. **Embedding 单执行账本防队头阻塞 & 只读查状态（`KNW01` / `KNW02`）**
   - **修法**：
     - [V19__embedding_retry_release.sql](backend/src/main/resources/db/migration/V19__embedding_retry_release.sql) 增加 `retry_released` 标志与部分索引，[KnowledgeMapper.xml](backend/src/main/resources/mappers/KnowledgeMapper.xml#L10-L17) 按 `(configuration_version, entry_id, entry_version)` 跳过未释放的 `FAILED` 条目，同时完整保留历史失败账本；
     - [EmbeddingController.java](backend/src/main/java/io/rcagent/knowledge/EmbeddingController.java#L17-L20) 新增纯只读 `GET /api/knowledge/embedding/requests/{requestId}`，[EmbeddingPanel.vue](frontend/src/components/EmbeddingPanel.vue) 新增“仅查询请求状态”按钮并在 404 时释放未受理意图。
9. **全链路时间线、SSE 唤醒与前后端契约对齐（`EVT01/02`、`API01/02/03/05`、`ARC02`）**
   - 审批/子执行/工作区写入事件统一发布 `TaskEventCreated` 保证 `AFTER_COMMIT` 立即唤醒 SSE；
   - 工具事件末尾附 `[call:<callId>]`，`RUN_METRICS` 区分 `scope` 与 `delegationWaitMs`；前端 [timeline.ts](frontend/src/utils/timeline.ts) 改为按事件 `id` 去重及 `callId` 并发配对；
   - [WorkspaceController.java](backend/src/main/java/io/rcagent/workspace/WorkspaceController.java) 导入/清理返回 `204`；[MultiSignalDiagnosticTools.java](backend/src/main/java/io/rcagent/agent/MultiSignalDiagnosticTools.java) 在 30 点裁剪前保留完整窗口 `windowLatest`/`windowMin`/`windowMax`；Trace 无报错映射为 `NO_MATCHED_ERROR`（匹配无报错）；任务分页改用 `limit=21` 探页；合并单一证据跳转白名单校验函数。

---

## 二、原型阶段有意做的取舍（未修的 37 项精华，面试被问“如何演进到生产”可这样答）

1. **数据库升级包袱（`MIG01`/`MIG02`）**：`V18` 会清理旧版外键及 `workspace_network`。开发原型从干净库初始化无感；**生产化**：须独占 schema、按关系白名单操作，并在升级前强制对账归档未结外部资源账本。
2. **多维数据标识精度（`OBS02`–`OBS05`）**：目前 OTLP AnyValue 类型归一化、`startTimeUnixNano` 累计起点、`metrics_1m` 物化计数去重键 `(timestampMillis, eventId)` 及 `le` 浮点解析碰撞做了简化；**生产化**：需保存规范化类型签名与重置起点并对超预算高基数标签拒绝而非前缀截断。
3. **跨机安全与认证加固（`SEC01`–`SEC03`、`OPS01`–`OPS04`）**：开发期 `.env.example` 带占位校验、`nginx` 静态 upstream、表单登录无防爆破限流、工作区审计编码顺序可进一步收口；**生产化**：接入外部网关限流、动态 DNS resolver、强制空秘密启动即失败、工作区审计仅存指纹与路径元数据。
4. **调度滚动配置与阻塞隔离（`TSK01`–`TSK04`、`ALM03`–`ALM04`、`REC02`–`REC03`）**：`NEEDS_ATTENTION` 需补人工核对结案迁移；`TaskMapper` 过期回收可加 `FOR UPDATE SKIP LOCKED` 分批防长锁阻塞；`VerificationWorker` 应逐条隔离坏回执解码失败。
5. **时间窗/游标细节（`TSK03`、`EVT03`、`API04`/`06`）**：统一前后端毫秒/纳秒比较契约、`401 UNAUTHENTICATED` 集中清会话停轮询、终态事件页改按高水位倒序拉最新 2000 条。
6. **模块依赖分层（`ARC01`）**：`agent`/`knowledge`/`workspace` 目前存在少量双向依赖与 Controller 直调跨模块 Mapper，后续演进可抽窄接口端口（保持短事务与原子 SQL 不拆分）。

---

## 三、待实机启动 Docker 后亲手验收的 3 条真实闭环

本次验证仅覆盖无外部依赖单测（后端 414、Mock 22、前端 181、部署静态 5）与 `promtool`（4 组）；启动 `docker compose --project-name rcagent --env-file .env -f compose.yml -f compose.low-resource.yml --profile mock up -d --build` 后建议补验：
1. **自动告警闭环**：Mock 切到 `POOL_TIMEOUT`，确认 Prometheus `ErrorLogRateHigh` 在 1–2 分钟内进入 Firing 并经 Alertmanager 推入 `/alerts`、自动创建任务且 Agent 能读到 `task_alert_context`；
2. **真实模型多角色与审批**：注入 `RCAGENT_MODEL_API_KEY` 后，配置工具策略为 `CONFIRM`，确认多子角色并发时等待审批不阻塞只读 `AUTO` 角色、SSE 实时推进无延迟、确认恢复后 `RecoveryObservation` 三态校验通过；
3. **压测与评测脚本**：按 [checks/evaluation/README.md](checks/evaluation/README.md) 跑通 5 类预设场景评测，按 [checks/performance/README.md](checks/performance/README.md) 区分 429 限流与 ClickHouse 真实持久化吞吐。
