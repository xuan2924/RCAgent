# Phase 5：修复闭环去 Mock 泄漏与离线评测飞轮（简历量化核武器）

> **目标**：分两件事收官——（1）保持 `mock/` 作为独立外部数据源与故障注入器，但彻底拔除 `backend` 生产代码/Schema/默认配置里的 Mock 泄漏并修掉审批/恢复状态机 Bug，让端到端闭环干净站得住脚；（2）搭建**可复现的离线 RCA 评测基准与人工反馈聚合闭环**，为简历产出真实、硬核、经得起核验的量化提升数据。
> **前置条件**：Phase 4 已全绿提交。执行过程严格遵循 [README.md](README.md) 的工程纪律。

---

## 一、必读现有文件

- 修复与审批：`backend/src/main/java/io/rcagent/remediation/RemediationActions.java`、`backend/src/main/java/io/rcagent/remediation/RemediationCatalog.java`、`backend/src/main/java/io/rcagent/remediation/RemediationApprovalService.java`、`backend/src/main/java/io/rcagent/remediation/RemediationRequestStore.java`、`backend/src/main/java/io/rcagent/remediation/HttpActionDispatcher.java`、`backend/src/main/java/io/rcagent/remediation/ActionDispatcherProperties.java`、`backend/src/main/resources/mappers/RemediationRequestMapper.xml`
- 恢复验证与出站：`backend/src/main/java/io/rcagent/remediation/RecoveryVerdict.java`、`backend/src/main/java/io/rcagent/remediation/RecoveryRuleSet.java`、`backend/src/main/java/io/rcagent/remediation/RecoveryVerifier.java`、`backend/src/main/java/io/rcagent/remediation/RecoveryVerificationWorker.java`、`backend/src/main/java/io/rcagent/remediation/RecoveryVerificationStore.java`、`backend/src/main/resources/mappers/RecoveryVerificationMapper.xml`、`backend/src/main/java/io/rcagent/outbox/HttpOutboundEventDelivery.java`、`backend/src/main/java/io/rcagent/outbox/OutboundDeliveryProperties.java`、`backend/src/main/java/io/rcagent/outbox/OutboundEventController.java`、`backend/src/main/java/io/rcagent/common/WebhookClient.java`
- 配置与护栏测试：`backend/src/main/resources/application.yml`、`backend/src/test/java/io/rcagent/remediation/NoMockHardcodingTest.java`、`compose.yml`、`frontend/src/features/remediation/remediation.ts`
- 反馈与回放：`backend/src/main/java/io/rcagent/agent/ReportFeedbackController.java`、`backend/src/main/java/io/rcagent/agent/ReportFeedbackService.java`、`backend/src/main/resources/mappers/ReportFeedbackMapper.xml`、`backend/src/test/java/io/rcagent/agent/ProtocolReplay.java`

---

## 二、Part A：彻底清除 `backend` 内的 Mock 泄漏并修复状态机漏洞

### 1. [ARCH] 生产域词表与配置彻底去 Mock 化（保留 `mock/` 作为独立外部源）
- **当前泄漏点**：
  1. 生产库约束与枚举把恢复成功写死为 `SIMULATED_RECOVERED`（前端显示“模拟恢复”）。
  2. `backend/src/main/resources/application.yml` 默认恢复验证规则硬编码 4 条 `mock.*` 指标，且 `RecoveryVerifier` 对任意服务强求全部 7 条全局规则均有数据，导致**任何真实服务永远卡死 `INSUFFICIENT_DATA`**。
  3. `RemediationActions` 枚举硬编码 `RESTORE_MOCK_OUTPUT`。
  4. `ActionDispatcherProperties` 与 `OutboundDeliveryProperties` 保留 `controlToken`（`MOCK_CONTROL_TOKEN`）静默回退逻辑。
- **目标设计**：
  - **裁决枚举规范化**：Flyway 迁移将 `recovery_verification` 与 `recovery_verification_job` 的 `CHECK` 约束更新为 `('RECOVERED', 'NOT_RECOVERED', 'INSUFFICIENT_DATA')`；同步更新 `RecoveryVerdict`、Java 引用、OpenAPI 契约与 `frontend/src/features/remediation/remediation.ts`（显示“已恢复”）。
  - **可配置动作目录 + 按服务/动作绑定的恢复规则**：
    - 移除 `RESTORE_MOCK_OUTPUT` 枚举值；将修复动作目录改为配置驱动（`RemediationCatalog` 默认内置标准运维动作如 `ROLLBACK_DEPLOYMENT`、`SCALE_REPLICAS`、`EXPAND_DB_POOL`、`RESTART_WORKLOAD`、`SHIFT_TRAFFIC`，并允许外部配置扩展），移除对 `mock` 特有术语的硬编码。
    - `RecoveryProperties` 规则模型支持可选匹配条件 `servicePattern` / `action` 与 `optional: boolean`（默认规则仅使用标准 OTel 指标如 `log.error.count` / `http.server.request.duration` / `db.client.connection.pending_requests`；`mock.*` 指标规则**仅放在独立 `mock` Spring Profile 或外部覆盖配置中**，绝不出现在默认 `application.yml`）。`RecoveryVerifier` 仅评估匹配当前 `(service, action)` 的规则集，且若无匹配规则显式返回 `INSUFFICIENT_DATA(NO_MATCHING_RULES)`，彻底解决真实服务永远无法通过恢复验证的问题。
  - **清理 `MOCK_CONTROL_TOKEN` 泄漏**：从 `backend` 的 `application.yml`、`ActionDispatcherProperties`、`OutboundDeliveryProperties` 与 `compose.yml` 的 `backend` 环境变量中移除 `MOCK_CONTROL_TOKEN` 回退（本地联调 `mock` profile 时显式将 `ACTION_DISPATCH_TOKEN` / `OUTBOUND_DELIVERY_TOKEN` 指向对应密钥即可）。
  - **升级 `NoMockHardcodingTest` 护栏**：扩展违禁词列表，覆盖 `SIMULATED_RECOVERED`、`RESTORE_MOCK_OUTPUT`、`MOCK_CONTROL_TOKEN` 与默认 `application.yml` 中的 `mock.` 指标前缀，从 CI 层面永久杜绝回退。

### 2. [BUG] 修复审批、恢复与出站投递的关键状态机及协议缺陷
- **Webhook 协议解耦（兼容企业真实 ITSM / 通知网关）**：
  - `HttpActionDispatcher` 接受标准 HTTP `200`/`201`/`202` 作为已受理回执（兼容异步工单/Ansible AWX/ArgoCD），保留对 4xx 明确拒绝（`FAILED`）与 5xx/超时（`UNCERTAIN`）的诚实分类；移除 `411` Mock 特有状态耦合。
  - `HttpOutboundEventDelivery` 接受任意 HTTP `2xx`（200/201/202/204）作为送达成功，不再强求 Mock 专属 JSON `{"status":"ACCEPTED"}`；`WebhookClient` 复用单例长连接 `HttpClient`（停止每次请求新建/关闭 `HttpClient`），允许 Webhook URL 携带合法查询参数（兼容钉钉/企微/飞书机器人），并支持按 `eventType` 配置路由映射（保留默认全局 URL 兜底）。
- **审批卡死态补偿（`APPROVED` / `CONSUMED` 孤儿巡检）**：
  - 新增轻量后台巡检（或在 `RemediationApprovalService` 旁增加定时扫尾任务）：
    - 将过期未消费的 `PENDING`/`APPROVED` 主动推进为 `EXPIRED` 并落 `REMEDIATION_EXPIRED` 外发事件（不再依赖惰性读）；
    - 将超过下发超时阈值（如 `consumed_at + 60s`）仍滞留 `CONSUMED` 的异常崩溃行推进为 `UNCERTAIN` 并落审计事件，允许 `APPROVER`/`ADMIN` 人工核对后终态收口。
- **修复 `RecoveryVerificationWorker` 租约越界双写与 `NO_INCREASE` 错报**：
  - 将 `store.appendVersion(...)` 与 `store.finish(...)` 合并入**单一 `@Transactional` 事务**，并在追加版本前用 `SELECT ... FROM recovery_verification_job WHERE request_id=#{id} AND lock_token=#{token} AND lock_until > clock_timestamp() FOR UPDATE` 强围栏校验，防止超时重领导致重复裁决与重复外发事件。
  - 修正 `RecoveryVerifier.counterOutcome` 中 `change.increase() == null` 误报为 `COUNTER_RESET` 的 Bug（正确返回 `NO_INCREASE`）。
  - `RecoveryVerificationMapper.xml` 改用 `r.consumed_at` 作为真实下发时间基准，并为 `remediation_request(state) WHERE state = 'DISPATCHED'` 增加部分索引避免 `scheduleMissing` 每秒全表扫描。
  - `OutboundEventController.retry()` 接收 `Principal` 并记录人工重试审计字段/日志。

---

## 三、Part B：离线 RCA 评测基准与人工反馈闭环（高含金量量化抓手）

> **为什么这一步能让简历含金量直接跳级？**
> 面试中大厂 Agent 实习，面试官必问：“你怎么知道你做的 Prefetch 摘要、变更事件工具、多跳追踪、中文分块 RAG 真的提升了根因定位效果？有没有数据？”有了这套可复现评测集与反馈统计，你的简历就能给出**有代码、有指标、可现场复现**的实测对比数据。

### 1. [FEAT] 闭合 `report_feedback` 人工反馈统计 Seam
- **现状**：`report_feedback` 表完全只写不读。
- **目标设计**：
  - 在 `ReportFeedbackService` / `ReportFeedbackController` 新增只读聚合接口 `GET /api/reports/feedback/summary`（支持按时间窗/服务过滤），返回：总反馈数、人工标注准确率（`accurateRatio`）、按服务维度准确率分布、高频误差/漏报样本列表，供运维团队持续把错题沉淀为知识库 Runbook 或评测集用例。

### 2. [FEAT] 搭建离线确定性 RCA 评测基准（Benchmark Harness）
- 在 `checks/` 下新增独立离线评测模块（如 `checks/eval/<eval-runner>` 或后端独立可执行的评估测试套件，绝不污染生产部署镜像）：
  - **标准故障评测集（≥ 15～20 个覆盖企业常见根因的用例 JSON/Fixture）**：覆盖数据库死锁/连接池耗尽、下游级联超时（2～3 跳跨服务）、错误发布引入异常峰值（需关联 `change_event`）、K8s CPU 限流/OOMKill、日志噪音干扰/无异常正常流量（测试不误报）、采样缺失/水位滞后（测试诚实输出 `INSUFFICIENT_EVIDENCE`）、长篇中文 Runbook 知识召回等场景。
  - **双模式运行**：
    1. **确定性协议回放模式（无外网、CI 可跑）**：复用/扩展 `ProtocolReplay` 验证规则护栏（证据归属、未读拦截、多跳授权、预算熔断）100% 回归通过；
    2. **真实模型基准模式（操作者显式授权注入模型 Key 后运行）**：对基准集执行消融实验（Baseline vs 开启 Prefetch 摘要 + 变更信号 + 中文分块 RAG），自动生成结构化 Markdown/JSON 评分卡，输出 5 个核心指标：
       - **Top-1 根因定位准确率（Root Cause Accuracy）**
       - **证据引用合规率 / 幻觉拦截率（Evidence Grounding Rate）**
       - **平均诊断轮次（Avg LLM Rounds）**
       - **平均单次 Token 消耗与预估成本（Avg Tokens / Cost USD）**
       - **端到端诊断延迟 P50 / P95（Latency ms）**

---

## 四、推荐垂直切片顺序（逐片红→绿）

1. **Slice 1（去 Mock 词表与配置解耦）**：新增 Flyway 迁移将 `SIMULATED_RECOVERED` 改为 `RECOVERED`；重构 `RemediationActions` / `RecoveryProperties` 按 `(service, action)` 匹配规则；剥离 `MOCK_CONTROL_TOKEN`；升级 `NoMockHardcodingTest`；同步前端枚举与 OpenAPI 契约。
2. **Slice 2（状态机与 Webhook 协议修复）**：先写红灯测试复现 `RecoveryVerificationWorker` 超租约双写、`NO_INCREASE` 错报、`APPROVED`/`CONSUMED` 孤儿卡死、202 异步 Webhook 被拒 → 逐项修复并复用 `HttpClient` 连接池。
3. **Slice 3（反馈聚合闭环）**：实现 `GET /api/reports/feedback/summary` 聚合查询与单测/IT，更新 OpenAPI 契约。
4. **Slice 4（离线 RCA 评测基准套件）**：沉淀标准故障评测集与双模式评分卡输出工具，验证无外网确定性模式在 CI/本地秒级跑通，并附清晰的操作者真模型消融实验运行说明（遵循 `checks/performance/README.md` 同款安全凭证隔离规范）。

---

## 五、验收标准（Completion Criteria — 全部勾选即完成全部 5 Phase）

- [x] `NoMockHardcodingTest` 扩展后全绿：`backend` 生产代码、Schema、默认 `application.yml` 与 OpenAPI 契约中不再存在 `SIMULATED_RECOVERED`、`RESTORE_MOCK_OUTPUT`、`MOCK_CONTROL_TOKEN` 与默认 `mock.*` 指标规则；`mock` profile 下仍可完整跑通模拟故障演练闭环。
- [x] `RecoveryVerifier` 仅评估匹配服务的规则集，真实服务可正常产出 `RECOVERED`；`NO_INCREASE` 不再误报为 `COUNTER_RESET`；`RecoveryVerificationWorker` 单事务围栏杜绝重复裁决；`APPROVED`/`CONSUMED` 孤儿态有明确巡检推进策略。
- [x] `HttpActionDispatcher` 与 `HttpOutboundEventDelivery` 兼容标准 HTTP `2xx` 异步回执并复用长连接 `HttpClient`。
- [x] `GET /api/reports/feedback/summary` 可返回准确率与分布统计；离线评测套件可一键跑通确定性协议回归，并支持真模型消融实验产出 5 维量化评分卡。
- [x] `OpenApiContractTest`、`ArchitectureTest`、`scripts/guard.sh`、`checks/deployment/static_test.py` 及完整 `scripts/verify.sh` 100% 全绿；完成双轴自审并按中文格式提交。
