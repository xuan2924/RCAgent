# 14: 统一工具定义与分发入口

**What to build:** 工具的执行入口、角色可用性、默认策略、证据类别和检查点资格有集中定义，管理员配置与主子运行使用一致语义，新增工具不会遗漏分散分类。

**Blocked by:** 13 — 显式声明运行授权与恢复能力。

**Status:** resolved

- [ ] 提供明确内部工具分发入口，修正包含副作用工具的查询集合命名，消除依赖实施历史才能理解的入口选择。
- [ ] 各种许可与类别独立表达，不压成单一安全布尔值；未知工具或来源不自动获得观测或可恢复资格。
- [ ] 从日志工具迁移并覆盖全部现有注册工具，迁移期间保持调用方可用，最终移除被替代的重复路由与分类。
- [ ] 保留授权、预算、观测范围、脱敏、副作用持久化和证据落库的原有正确时序，不强制套用通用流水线。
- [ ] 增加注册完整性、权限不扩大、角色配置及检查点正向许可回归；不引入插件发现或通用执行框架。

## Decisions
- 在13解决后实施。固定 ToolDefinitions 集中现有9个工具的 schema、分发目标、子角色可配置性、默认策略、强制确认、证据类别、来源和检查点资格；这些维度独立，不合并成安全布尔值。
- DiagnosticToolDispatcher 是唯一内部适配器路由入口。移除 Knowledge→MultiSignal→Logs、workspace.wrap 及 RoleDelegations 的隐式 fallback；主/子运行显式装配，子运行的委派入口明确拒绝。
- queryNames 改为 roleConfigurableNames，准确包含 workspace 的副作用能力；read_evidence 仍由运行时在授权后读取当前共享账本，不套用通用工具流水线。
- 查询检查点同时匹配已注册工具与固定来源；保存/采用时再次正向校验来源。未知/知识/工作区/委派摘要不是观测查询或可恢复证据。现有来源、持久化载荷、已发布报告读取及旧报告兼容不变。
- Workspace 副作用 prepare/execute/finish/cleanup 时序保持，默认 DENY、AUTO 强制收敛为 CONFIRM；无新增权限。

## Answer
- 红绿切片：未知来源观测资格、未知来源检查点保存、未知/非观测来源恢复、新公共分发入口；分别看到预期失败后实现并通过定向测试。
- 回归覆盖：全部工具分发、未知及运行时本地工具拒绝、模型注册完整列表、管理员默认策略、角色可配置集与默认角色、主子运行/审批/取消/预算、日志/指标/Trace/知识工具、工作区与检查点。
- 定向命令：`mvn -q -f backend/pom.xml -Dtest=ToolPolicyTest,DeepSeekDiagnosticModelTest,DiagnosticToolDispatcherTest,DiagnosticRuntimeTest,RoleDelegationsTest,SafeCheckpointTest test` 通过；此前工具/WorkspaceServiceTest/ApprovalGateTest 等定向组通过。
- 最终全后端：`mvn -q -f backend/pom.xml test` 通过，93 suites / 343 tests / 0 failures / 0 errors / 0 skipped；`git diff --check` 通过。MockMVC/JDBC/Docker 替身不代表实际部署或 PostgreSQL 并发验证。
- 资源清单：本线程未创建 worktree、容器、镜像或卷，未启动应用服务、调用付费模型或注入故障。Maven target 保留给独立审查；临时 worker 日志在交付前定向删除。活跃 worktree 由父级整合后处理，无全局 prune。
