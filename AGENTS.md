# RCAgent 开发规则

- 诊断结论必须来自真实查询与证据；缺模型密钥时明确失败，不伪造报告。
- 密钥只经环境变量注入，不写进代码、日志、文档或提交。
- 压测与故障演练只在一次性环境执行；只创建和销毁自己的容器与卷，不碰同机其他项目，不用全局 prune。
- 改动调度、审批或持久化时补并发、租约失效和失败分支测试；不静默吞异常。
- 提交信息使用 `<type>: <中文描述>`（`feat`、`fix`、`docs`、`refactor`、`test`、`chore`）。
- 提交前运行 `scripts/guard.sh`；完整门栏用 `scripts/verify.sh`；用 `git config core.hooksPath .githooks` 启用钩子。
