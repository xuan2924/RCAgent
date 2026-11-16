# RCAgent V0

面向日志、指标和调用链的诊断原型：统一接入、告警关联、主 Agent 与预定义子角色、多信号证据报告、隔离材料分析，以及人工确认的模拟修复和独立观测校验。

**实现交付不等于真实环境验收。** 本仓库未宣称真实模型诊断效果、真实数据库并发、Linux容器隔离或持续吞吐已通过验收；不提供真实环境SSH或任意命令执行。完整验证记录见下列文档。

## 入口

- [运行、分组部署、版本预算与凭证轮换](docs/running.md)
- [用户验收清单与故障处理](docs/acceptance.md)
- [实现者验证记录及未验证项](docs/validation-v0.md)
- [V0规格](docs/spec-v0.md) / [交付任务地图](.scratch/v0/map.md)
- [HTTP日志](docs/log-ingestion.md)、[指标](docs/metric-ingestion.md)、[Span](docs/trace-ingestion.md)、[OTel接入](docs/otel-ingestion.md)、[Java Agent示例](examples/java-otel/README.md)
- [模型运行时](docs/agent-runtime.md)、[子角色](docs/role-delegation.md)、[工具审批](docs/tool-approvals.md)、[检查点恢复](docs/safe-checkpoint-recovery.md)
- [隔离工作区](docs/workspace-runtime.md)、[知识管理](docs/knowledge.md)、[可选向量](docs/knowledge-vectors.md)
- [Mock源](docs/mock-source.md)、[模拟动作](docs/simulated-remediation.md)、[观测恢复判定](docs/observation-recovery.md)
- [独立性能脚本与授权门禁](checks/performance/README.md)（仅脚本交付，未实测）

## 启动前

复制 `.env.example` 为忽略提交的 `.env`，用可信本地工具生成管理员BCrypt散列和独立随机凭证；不要把真实密钥放入仓库、URL或命令历史。按[部署说明](docs/running.md)选择核心、观测、Mock或工作区组合。默认仅绑定宿主回环；跨机接入必须配置TLS及访问控制。

模型密钥为空时诊断明确失败，不以Mock结论代替模型；Mock是可选观测源，不是预设诊断报告。工作区默认关闭，联网白名单默认空，每次调用仍须完整参数确认。模拟动作成功与观测恢复成功是两个不同状态。
