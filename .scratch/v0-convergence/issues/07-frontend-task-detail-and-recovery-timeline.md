# 07: 诊断详情页状态驱动改版、可点击证据芯片与修复校验时间线

**What to build:** 运维人员进入诊断任务详情页时，页面按当前任务状态（运行中、待审批、已完成、失败）动态突出最关键的操作或结论；诊断报告中的证据引用与调用链标识可直接点击定位到原始证据或跳转调用链页面；模拟修复与模拟恢复校验合并为一条按动作串联的清晰时间线，直观展示逐项指标判定表与只读重查入口。

**Blocked by:** 02 — 业务表去外键、单请求表向量协调与混合检索降级；03 — 隔离诊断工作区严格离线收敛与读写审批分级；04 — 告警/任务/修复应用层关联组装与可解释模拟恢复校验；05 — Agent 跨服务证据扩域、只读工具自愈与 SSE 混合推拉事件流。

**Status:** resolved

- [x] `TaskDetailView.vue` 与 `AgentRunPanel.vue` 改为状态驱动布局：`WAITING_APPROVAL` 将工具审批卡片置顶并显示审批剩余有效期及具体参数；`COMPLETED` 将诊断报告（摘要、候选原因、疑似故障源、修复建议）置顶，将运行事件流水与子角色明细折叠至可展开的审计区；`FAILED` 展示可读的失败解释与下一步操作建议。
- [x] `WorkspacePanel.vue` 对接 `03` 的离线沙箱与能力摘要（移除已废弃的按目标联网面板），当工作区未启用且无已导入材料/历史操作时默认收纳至次要折叠区，不挤占主屏空间；`EmbeddingPanel.vue` 对接 `02` 的简化请求状态与部分索引覆盖展示。
- [x] 报告与子分析中的 `evidenceIds` 渲染为可点击证据芯片（展示短 ID 与来源标签），点击后自动选中对应运行并滚动/展开目标证据卡；`relatedTraces` 渲染为带任务时间窗口的调用链直达链接。
- [x] 在 UI 上将 `RemediationPanel` 与 `VerificationPanel` 按 `actionId` 串联为同一条时间线（确认动作 → 模拟回执 → 观察窗口倒计时 → `CriterionResult` 逐项指标实测值/阈值/样本数对比表），并提供只读重查按钮（保留“模拟动作已执行 ≠ 观测已恢复”的清晰区分）。
- [x] 停止终态任务的 3–5 秒重复轮询（仅在活动状态轮询，终态执行一次对账）；提炼前端公共卡片、提示框、表单项与空状态样式 Recipe，消除模板中重复的百字符 Tailwind 类名并清理 `TraceCoverageNotice` 的过时可选兼容。
- [x] 通过前端类型检查、样式检查、组件测试与生产构建。

## Answer

已完成诊断详情页状态驱动改版、可点击证据芯片、统一模拟恢复与校验时间线、工作区与 Embedding 契约同步、终态停表以及公共样式 Recipe 提炼：

- **API 契约同步**：
  - `frontend/src/api/embedding.ts`：`IndexResult.state` 收敛并支持 `'READY' | 'STALE' | 'NO_PENDING' | 'RUNNING' | 'RETRY_REQUIRED' | 'UNCERTAIN' | 'FAILED'`（兼容 `'PROCESSING'`）。
  - `frontend/src/api/workspace.ts`：移除 `networkTargets` 与 `networks`，新增 `available`、`disabledReason`、`hasMaterials`、`hasOperations` 及操作级 `requiresApproval`。
  - `frontend/src/api/remediation.ts`：新增 `CriterionResult` 接口、`Verification.criterionResults` 与 `verification.recheck` 接口调用。
- **状态驱动详情页与终态停表**：
  - `TaskDetailView.vue`、`ApprovalPanel.vue`、`AgentRunPanel.vue`、`RecoveryPanel.vue`、`WorkspacePanel.vue`：待审批置顶并展示审批剩余有效期与具体参数；终态（`COMPLETED` / `FAILED` / `CANCELLED` / `NEEDS_ATTENTION`）停止 `refetchInterval` 周期轮询并保留对账，已结束任务将诊断报告置顶、运行审计默认折叠，`FAILED`/`CANCELLED`/`NEEDS_ATTENTION` 展示可读解释与下一步建议。
- **可点击证据芯片与调用链直达链接**：
  - 新增 `EvidenceChips.vue`，点击报告或子分析中的证据芯片自动展开审计区、加载对应 `runId` 证据、展开并高亮滚动到 `#evidence-${id}`；`relatedTraces` 渲染为携带任务 `[start, end]` 窗口的 `/traces` `<RouterLink>`；保留并完善 `evidenceNavigation` 链接标签。
- **统一模拟恢复与校验时间线**：
  - `RemediationPanel.vue` 与 `CriterionResultTable.vue`（并同步升级 `VerificationPanel.vue`）按 `actionId` 串联动作确认、模拟回执、观察窗口倒计时、`CriterionResult` 逐项指标对比表与“只读重查此窗口”按钮（含 409 冲突提示与终态停表）。
- **工作区与 Embedding 面板**：
  - `WorkspacePanel.vue`：明确传达严格离线沙箱（`network=none`）与只读免审批 / 写命令需审批边界，支持禁用且无历史记录时默认单行折叠收纳、禁用但有历史数据时展示历史只读归档并禁用新建导入。
  - `EmbeddingPanel.vue`：修复 `RUNNING` 保留 `requestId` 幂等意图、`UNCERTAIN` 显式恢复引导及部分索引覆盖（不阻断检索）展示。
- **公共 Recipe 与 `TraceCoverageNotice` 清理**：
  - 新增 `frontend/src/components/ui/recipes.ts`，消除各详情面板中重复的百字符 Tailwind 类名，并将 `TraceCoverageNotice.vue` 清理为必填 `coverage: TraceCoverage` 契约。

### 离线单测与校验结果
- `npm --prefix frontend run typecheck`：通过（0 错误）
- `npm --prefix frontend test`：37 个测试文件、158 个测试用例全部通过（含 `EmbeddingCoordination.test.ts`、`WorkspacePanel.test.ts`、`RemediationPanel.test.ts`、`VerificationPanel.test.ts`、`AgentRunPanel.test.ts`、`ApprovalPanel.test.ts`、`TaskDetailView.test.ts` 等）
- `npm --prefix frontend run check:styles`：通过
- `npm --prefix frontend run build`：通过（Vite 生产构建完成）
