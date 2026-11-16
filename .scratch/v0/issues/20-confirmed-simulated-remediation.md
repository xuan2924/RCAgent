# 20: 人工确认的模拟修复动作

**What to build:** 管理员查看诊断建议并确认预定义模拟动作，模拟器随之改变数据输出，执行过程关联原诊断任务。

**Blocked by:** 09 首个场景的 Mock 数据源；15 任务内工具策略审批。

**Status:** ready-for-agent

Execution: resolved

- [x] Agent 建议包含目标、步骤、命令示例、风险、前置条件和回滚建议。
- [x] 面板只允许管理员显式确认预定义动作，记录真实身份、目标、参数、执行状态和结果。
- [x] 动作通过受控接口改变模拟器数据阶段，不执行模型生成的任意命令，也不允许 Shell 绕过。
- [x] 重复确认、超时及结果不确定有明确语义，不盲目重放；动作执行成功不等于恢复验证成功。
- [x] 用模拟器和执行器替身测试确认、拒绝、重复请求及失败；完整模拟修复由用户验收。

## Comments

- 续作检查：已实现结构化建议、预定义Mock恢复入口、持久化人工确认意图和不确定不重放语义，前后端及部署配置见 `docs/simulated-remediation.md`、ADR0018。尚待独立Standards/Spec审查后闭票。
- 交接记录的完整WIP验证：后端 `mvn -f backend/pom.xml -q test` 和 `-DskipTests package`；前端 typecheck、test（27文件/95测试）、build通过。续作 `git diff --check` 通过。测试使用确定性替身与SQL静态检查，未证明真实PostgreSQL并发/迁移，未启动真实服务或执行完整模拟修复。

## Answer

实现 `21b9acd`，修正 `e5bc985`。管理员确认绑定已发布报告与源epoch/revision；固定NORMAL控制、先存意图、源版本唯一约束、不确定不重放以及结构化建议与面板均已交付。独立Standards/Spec复审均PASS，见 `docs/reviews/simulated-remediation.md`。定向空状态回归与diff检查通过；未执行真实PG迁移、完整模拟修复或真实故障验收。
