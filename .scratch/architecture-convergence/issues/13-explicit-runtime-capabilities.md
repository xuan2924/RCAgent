# 13: 显式声明运行授权与恢复能力

**What to build:** 每次诊断运行必须显式提供授权策略，证据检查点和批量查询能力不能因默认实现而静默缺失，生产与测试的权限边界可直接检查。

**Blocked by:** None (can start immediately).

**Status:** resolved

- [ ] 删除隐式使用测试授权的生产便利构造入口，生产及测试调用方显式提供策略。
- [ ] 必需检查点保存、恢复读取和批量查询能力由实现显式声明；有意不支持的场景明确表达，不用默认静默降级掩盖。
- [ ] 更新共享测试替身，保留任务执行、通知、存储等实际隔离边界，不按单实现或文件长度删除接口。
- [ ] 核对主运行、子角色、审批、证据恢复及批量查询回归；不改变持久化证据格式或扩大执行权限。
- [ ] 清理本范围内已无引用的测试便利代码与过时说明，记录全量调用方核查和测试结果。

## Decisions
- 删除 DiagnosticRuntime 和 RoleDelegations 自动选用测试授权的便利构造器；生产从 ApprovalGate 显式注入，测试通过仅 test classpath 的 TestAuthorization.ALLOW 显式选择。
- AgentJournal 的检查点保存/恢复和 MetricStore 批量查询成为必实现接口方法。子角色明确拒绝独立恢复（共享父运行证据），不会静默返回空检查点。
- 保留 DiagnosticExecutor、TaskNotification、AgentJournal、DiagnosticTools 等隔离边界；无依赖或证据格式变更。

## Answer
- 公共构造契约测试先红后绿，能力方法声明测试先红后绿；全量搜索并修订全部构造调用方与 concrete 实现。生产无 unrestrictedForTests。
- 测试日志/角色 journal 显式存储检查点，恢复场景显式提供已恢复证据，未将必需行为藏在默认方法中。
- 验证：`mvn -q -f backend/pom.xml -Dtest=RuntimeCapabilitiesTest,DiagnosticRuntimeTest,RoleDelegationsTest,ApprovalGateTest,ApprovalPersistenceTest,AgentPersistenceTest,SafeCheckpointTest,MetricStorageTest,RecoveryObservationTest test` 通过；全部测试源码编译通过。
- 无服务/容器/模型调用；本线程无新增卷、镜像或 worktree。
