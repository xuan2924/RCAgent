# 07: OTel 标准采集与 Java 接入示例

**What to build:** 应用通过 OTel Collector 接入日志、指标和 Trace，在既有查询界面查看；提供 Java 应用可使用的接入示例。

**Blocked by:** 04 指标接入与查询；05 Trace 接入与调用链瀑布图。

**Status:** ready-for-agent

- [ ] 明确 OTLP 编码转换与内部模型映射，三类信号通过 Kafka 进入已有入库路径，不假定 OTLP 与自定义 HTTP 格式可混用。
- [ ] 指标同时进入 Prometheus，明确两条路径的标签与时间语义。
- [ ] 提供 OTel Java Agent 配置、日志关联和指标接入示例，不要求启动真实故障。
- [ ] 扩展 Compose 观测采集分组并明确必要依赖、版本和配置。
- [ ] 使用协议样本测试映射及失败路径；集成测试须获授权，记录未验证的真实接入效果。
