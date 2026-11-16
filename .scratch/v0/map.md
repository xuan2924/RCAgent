# V0 交付地图

## Notes

- 01–11在本轮交接前已解决；记录以各票和`docs/reviews/`为准。
- 本轮从12继续，用户授权自主决策并要求留档；不授权真实故障演练或性能执行。

## Decisions-so-far

- [12 主Agent报告](issues/12-main-agent-evidence-report.md)：有界自研运行时、LangChain4j协议适配、当前运行证据隔离与条件发布；见ADR0012及双轴审查记录，已解决。

- [23 性能脚本](issues/23-performance-scripts-recording.md)：独立项目、授权门禁、持续有界HTTP负载及结果模板，双轴审查通过；未运行性能负载。

- [13 多信号诊断](issues/13-multisignal-diagnosis.md)：复用既有查询、保留观测身份与不确定性、内部证据导航；ADR0013，双轴审查通过。

## Fog

- 14–22尚未解决，不得据已完成票宣称全部V0完成。
- 真实模型效果、数据库并发和完整模拟修复由用户验收。
