# 12: 任务状态按业务用途集中表达

**What to build:** 告警关联、任务执行和界面消费使用一致任务状态定义，明确不同场景的许可条件，不再依赖各处猜测通用终态。

**Blocked by:** None (can start immediately).

**Status:** resolved

- [x] 引入任务状态类型及场景化谓词，分别表达可执行、可接收告警上下文、可安全恢复等语义。
- [x] 保持API和数据库现有字符串格式，核对生产者、消费者与SQL条件更新，不削弱数据库并发护栏。
- [x] 保持NEEDS_ATTENTION继续接收告警上下文的现行设计；不可自动执行不等于调查终结。
- [ ] 前端已知状态明确表达，未知服务端值有显式兼容展示，不静默当成健康或完成。
- [ ] 用迁移与策略回归验证Java、SQL和界面行为一致；不引入跨告警、动作、工作区的通用状态机。

## Decisions
- TaskStatus 只表达诊断任务场景谓词，不推广到告警/审批/动作状态机。边界仍保持字符串，未知值映射 UNKNOWN 且不给权限。
- NEEDS_ATTENTION 保持可补充告警上下文，不可领取、执行、取消或自动恢复；WAITING_APPROVAL 保持租约但不可执行工具或恢复查询。
- 安全恢复还必须满足 replay_safe/尝试次数以及 SQL 中的失效租约条件。所有 PostgreSQL 条件更新、迁移、发布护栏保持不动，Java 谓词不能替代持久化 fencing。
- 前端状态联合类型及未知值展示已交接协调者，不修改 frontend 或 map.md。

## Answer
- TaskStatus 集中能力语义；告警策略改为正向许可，任务生产与完成使用明确状态名。
- TDD：未知状态误关联回归先失败，修复后通过；既有 NEEDS_ATTENTION 上下文策略测试保留。
- 验证：`mvn -q -f backend/pom.xml -Dtest=TaskStatusTest,AlertTaskPolicyTest,TaskExecutionTest,TaskMapperTest,RecoveryTransitionsTest,ExecutionPublicationTest,TaskServiceTest test` 通过。
- SQL/迁移静态核对及 JDBC mapping/恢复替身回归不等于真实 PostgreSQL 并发测试；未启动服务。
