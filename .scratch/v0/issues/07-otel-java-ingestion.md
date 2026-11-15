# 07: OTel 标准采集与 Java 接入示例

**What to build:** 应用通过 OTel Collector 接入日志、指标和 Trace，在既有查询界面查看；提供 Java 应用可使用的接入示例。

**Blocked by:** 04 指标接入与查询；05 Trace 接入与调用链瀑布图。

**Status:** ready-for-agent

Execution: resolved

## Comments

- 核对 Collector/Java Agent 官方发布与 Kafka/Prometheus/bearertokenauth 配置。拟固定 Collector contrib 0.165.0、Java Agent 2.33.1；OTLP 采用独立 Kafka Topic 的 `otlp_proto`，不混入规范化 JSON Topic。
- 使用官方 `io.opentelemetry.proto:opentelemetry-proto:1.11.0-alpha`（所需 protobuf-java 4.35.1）解码，避免自研 wire parser 和 OTLP JSON 标识编码例外。复用 KafkaBatches 的确认/隔离/存储顺序，增加二进制 decoder；隔离内容显式 Base64，沿用 telemetry 生产者预算。
- 三种数据映射复用现有入库模型及验证。指标保留 Gauge、累计 Sum，并将累计显式桶 Histogram 投影为 count/sum/bucket 序列；delta、指数直方图等不支持形式须明确拒绝并隔离，不能冒充累计值。Java 示例固定 cumulative + explicit bucket histogram。
- Prometheus 与 Kafka 分流不是原子快照；明确资源身份标签与抓取时间/发生时间差异。Collector、Prometheus 使用 observability profile，核心数据服务仍为明确依赖。
- 本票只执行协议样本、单元、编译和静态配置检查；不启动 Collector、Java 业务服务或真实故障场景。

- [x] 明确 OTLP 编码转换与内部模型映射，三类信号通过 Kafka 进入已有入库路径，不假定 OTLP 与自定义 HTTP 格式可混用。
- [x] 指标同时进入 Prometheus，明确两条路径的标签与时间语义。
- [x] 提供 OTel Java Agent 配置、日志关联和指标接入示例，不要求启动真实故障。
- [x] 扩展 Compose 观测采集分组并明确必要依赖、版本和配置。
- [x] 使用协议样本测试映射及失败路径；集成测试须获授权，记录未验证的真实接入效果。

## Answer

- 实现提交 `c7a0f3f`；协议、资源/失败语义、Java 示例和验证边界见 `docs/otel-ingestion.md`，长期决策见 ADR 0007。
- Standards 发现源单位丢失；Spec 另发现跨消息标签键规范化碰撞。先补失败回归，再增加源单位及原始键集合摘要身份；独立针对性复审通过，详见 `docs/reviews/otel-ingestion.md`。
- 最终后端 85 测试及打包通过；前端 38 测试、类型检查及构建通过；Java 示例打包、Compose 静态检查、官方 Collector validate 通过。未启动真实服务/Java Agent，未执行采集链路、性能或故障验证；不把替身或静态检查当作数据库验证。
- 本票无数据库迁移；原始协议和投影身份修正不自动修复历史数据。清理仅本票临时下载、审查与构建产物，保留缓存和开发数据。
