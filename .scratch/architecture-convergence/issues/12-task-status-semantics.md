# 12: 任务状态按业务用途集中表达

**What to build:** 告警关联、任务执行和界面消费使用一致任务状态定义，明确不同场景的许可条件，不再依赖各处猜测通用终态。

**Blocked by:** None (can start immediately).

**Status:** resolved

- [x] 引入任务状态类型及场景化谓词，分别表达可领取、可接收告警上下文、可安全恢复等生命周期语义；工具执行另由逐调用授权及有效租约共同约束。
- [x] 保持API和数据库现有字符串格式，核对生产者、消费者与SQL条件更新，不削弱数据库并发护栏。
- [x] 保持NEEDS_ATTENTION继续接收告警上下文的现行设计；不可自动执行不等于调查终结。
- [x] 前端已知状态明确表达，未知服务端值有显式兼容展示，不静默当成健康或完成。
- [x] 用迁移与策略回归验证Java、SQL和界面行为一致；不引入跨告警、动作、工作区的通用状态机。

## Integration verification

前端状态契约已合入0a0d7b5。父级在主分支3800afd执行ApprovalPanel、RecoveryPanel、TaskDetailView三文件12项测试通过，覆盖NEEDS_ATTENTION及未知状态不授予操作权限。后端审查修正3e6e0bf保持聚合WAITING_APPROVAL下兄弟合法工具的逐调用许可，不以全局状态冻结它们；SQL契约与替身行为不冒充真实数据库锁竞争验证。

## Decisions
- TaskStatus 只表达诊断任务场景谓词，不推广到告警/审批/动作状态机。边界仍保持字符串，未知值映射 UNKNOWN 且不给权限。
- NEEDS_ATTENTION 保持可补充告警上下文，不可领取、执行、取消或自动恢复；WAITING_APPROVAL 保持租约，不可在中断后自动恢复查询；它不冻结其他已获合法授权的兄弟工具（见下方 P2 原错误纠正记录）。
- 安全恢复还必须满足 replay_safe/尝试次数以及 SQL 中的失效租约条件。所有 PostgreSQL 条件更新、迁移、发布护栏保持不动，Java 谓词不能替代持久化 fencing。
- 前端状态联合类型及未知值展示已交接协调者，不修改 frontend 或 map.md。

## Answer
- TaskStatus 集中能力语义；告警策略改为正向许可，任务生产与完成使用明确状态名。
- TDD：未知状态误关联回归先失败，修复后通过；既有 NEEDS_ATTENTION 上下文策略测试保留。
- 验证：`mvn -q -f backend/pom.xml -Dtest=TaskStatusTest,AlertTaskPolicyTest,TaskExecutionTest,TaskMapperTest,RecoveryTransitionsTest,ExecutionPublicationTest,TaskServiceTest test` 通过。
- SQL/迁移静态核对及 JDBC mapping/恢复替身回归不等于真实 PostgreSQL 并发测试；未启动服务。

## Review correction — Spec P2
- **原错误判断明确撤回**：本票初版声称“WAITING_APPROVAL 保持租约但不可执行工具”，并新增无生产消费者的 `TaskStatus.canExecuteTools()`（只接受 RUNNING）。这把聚合审批状态误当成每次工具调用的许可，和现有并行审批设计不一致；相应枚举测试也错误地固定了该说法。
- **依据与实际路径**：ADR0014 允许并行子角色共享父租约；ADR0015 明确每个审批分别决策。`DiagnosticRuntime` 逐调用执行 `ApprovalGate`，AUTO 不等候其他调用的审批，CONFIRM 仅在自己的申请被消费后返回，DENY 拒绝；`AgentMapper.active` 与 `ApprovalMapper.activeParent` 同时接受 RUNNING/WAITING_APPROVAL，并保留任务/run、租约到期及总超时条件。`ApprovalMapper.resume` 等全部有效 PENDING 结束才恢复聚合 RUNNING。
- **修复决策**：删除无生产消费者且无法凭状态单独表达权限的 `canExecuteTools`，而非接入消费者冻结兄弟调用，也不把 WAITING_APPROVAL 泛化成无条件可执行。保留领取、告警上下文、租约及安全恢复谓词；所有生产审批、执行流程和 SQL fences 不变。该修复纠正新增类型与票内描述，不变更规格或既有业务设计。
- **行为回归**：先增加并运行 `DiagnosticRuntime` + 真实 `ApprovalGate` 的确定性重入交错测试：一个子上下文的 CONFIRM 尚待审批时，同父运行的兄弟 AUTO 实际产生证据，DENY 不能派发；仅消费本调用审批后 CONFIRM 才执行。另验证 WAITING_APPROVAL 在模型返回后丢失租约仍阻止 AUTO 派发；SQL mapping 断言两种活动状态及 token/expiry/timeout 条件。
- 新行为测试在删除错误谓词前已经通过，证明既有生产行为正确；本次不伪造行为 red，不为满足旧谓词修改业务。删除后运行定向及全后端回归，结果见下。

### P2 验证结果与资源
- 修复前行为基线：`mvn -q -f backend/pom.xml -Dtest=DiagnosticRuntimeTest,ApprovalPersistenceTest test` 通过。
- 修复后定向：`mvn -q -f backend/pom.xml -Dtest=TaskStatusTest,DiagnosticRuntimeTest,ApprovalGateTest,ApprovalPersistenceTest,RoleDelegationsTest,AlertTaskPolicyTest,RecoveryTransitionsTest test` 通过。
- 后端全量：`mvn -q -f backend/pom.xml test` 通过，93 suites / 346 tests / 0 failures / 0 errors / 0 skipped。`git diff --check` 通过；`backend/src` 无 `canExecuteTools` 残留。
- 这是确定性交错行为与 SQL 契约验证，不声称真实 PostgreSQL 并发验证。无服务启动、容器/镜像/卷、新 worktree、付费模型或故障注入。仅本轮 `/tmp/worker-p2-*.log` 临时日志在交付前定向删除；Maven 报告保留供审查，活跃 worktree 交父级整合后处理。
