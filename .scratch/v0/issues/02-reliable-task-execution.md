# 02: 诊断任务可靠派发与执行状态

**What to build:** 手动任务可靠进入 Worker，管理员查看执行状态并取消任务；通知重复或 Worker 中断不会产生重复执行。

**Blocked by:** 01 管理员登录与手动诊断任务建档。

**Status:** ready-for-agent

Execution: claimed

## Comments

- 采用 PostgreSQL 条件更新 + 租约 fencing token；任务通知允许至少一次投递。发布确认前不删除 Outbox。默认租约 60 秒、心跳 10 秒、任务超时 10 分钟、最多 3 次领取。取消是终态，旧 Worker 不能覆盖。设计详见 `docs/adr/0001-task-lease-fencing.md`。
- 测试边界：调度公开接口 + 确定性存储替身，不把替身测试当成 PostgreSQL 并发集成结果。
- 按用户追加要求使用 MyBatis 实现任务与租约 SQL，统一 UUID 处理及参数绑定。现已接通 Outbox 批量发布、Kafka 消费、独立心跳恢复和取消界面。详细参数与状态竞争见 `docs/task-execution.md`。模型运行时仍属 12；当前明确失败 DIAGNOSTICS_NOT_CONFIGURED，不假装生成报告。正在执行本票完整检查和独立审查。

- [ ] PostgreSQL 任务与 Outbox 同事务提交，发布失败可重试；Kafka 诊断通知与采集 Topic、消费资源隔离。
- [ ] 按任务 ID 幂等领取，落实租约、心跳、超时、取消和有上限的重试；Redis 不作为唯一状态存储。
- [ ] 明确状态转换、竞争处理及中断任务的识别策略，不承诺任意步骤续跑或重放副作用。
- [ ] 界面显示持久化执行状态与失败原因；测试执行器明确仅为测试替身，不输出伪诊断。
- [ ] 用单元测试覆盖重复通知、发布失败、租约失效及取消竞争；记录实现参数和未验证项。
