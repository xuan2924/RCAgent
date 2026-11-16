# V0 交付地图

## Notes

- 01–11在本轮交接前已解决；记录以各票和`docs/reviews/`为准。
- 本轮从12继续，用户授权自主决策并要求留档；不授权真实故障演练或性能执行。

## Decisions-so-far

- [12 主Agent报告](issues/12-main-agent-evidence-report.md)：有界自研运行时、LangChain4j协议适配、当前运行证据隔离与条件发布；见ADR0012及双轴审查记录，已解决。

- [23 性能脚本](issues/23-performance-scripts-recording.md)：独立项目、授权门禁、持续有界HTTP负载及结果模板，双轴审查通过；未运行性能负载。

- [13 多信号诊断](issues/13-multisignal-diagnosis.md)：复用既有查询、保留观测身份与不确定性、内部证据导航；ADR0013，双轴审查通过。

- [14 预定义子角色](issues/14-predefined-subagents.md)：自主委派、独立上下文/共享证据、并发/预算/权限/取消边界、独立子记录；ADR0014及双轴审查通过。

- [15 工具审批](issues/15-task-tool-approval.md)：当前租约与完整参数绑定、一次性授权消费、等待状态机及真实管理员审计；ADR0015，脱敏修正后双轴审查通过。

- [18 知识管理与关键词检索](issues/18-knowledge-keyword-search.md)：显式确认、原始报告来源及版本审计、受限历史参考检索；ADR0016，知识/观测边界与确认修正后双轴审查通过。

- [19 可选向量检索](issues/19-optional-vector-search.md)：独立Embedding配置、pgvector余弦检索、版本失效与显式重建；ADR0017，代次竞争与响应契约修正后双轴PASS。

- [20 人工确认模拟修复](issues/20-confirmed-simulated-remediation.md)：结构化建议、固定动作、真实管理员确认与持久化唯一意图、不确定不重放；ADR0018，修正空快照契约后双轴PASS。

- [17 安全检查点恢复](issues/17-safe-checkpoint-recovery.md)：已完成查询证据原子保存、租约恢复后显式采用、保留来源与有界重试；修正证据读取上限并补状态机替身后双轴PASS，ADR0019。

- [21 基于观测的恢复校验](issues/21-observation-based-recovery-check.md)：回执绑定观察窗口、批量入库指标查询、完整源身份与联合阈值判定；修正OTLP投影与版本复用后双轴PASS，未执行完整模拟修复。

- [16 隔离工作区](issues/16-isolated-diagnostic-workspace.md)：材料/产物、主子审批、有界Docker执行与精确目标网络、持久化意图及原子清理；最终修正并行审批与创建清理竞争后双轴完整PASS，见 `docs/reviews/workspace-final.md`。

- [22 部署与验收交接](issues/22-deployment-acceptance-handoff.md)：完整组合/配置/迁移/凭证轮换、验收与排障、验证边界；补齐非root后端Socket组授权，3项部署静态检查通过，最终双轴PASS，见 `docs/reviews/deployment-acceptance-handoff.md`。

## Fog

- 01–23全部Execution: resolved，无未解决实现票；全部实现交付不代表真实环境验收已执行。
- 真实模型效果、数据库并发和完整模拟修复由用户验收。
