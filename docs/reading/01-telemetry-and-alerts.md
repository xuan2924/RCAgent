# 源码走读 01：观测数据面与告警接入

> 阅读目标：搞懂日志、指标、Span 如何从 HTTP / OTel 进入 Kafka 与 ClickHouse，Prometheus 告警如何关联或合并到诊断任务。

## 1. 数据流全貌

```text
HTTP JSON (Log/Metric/SpanIngestController)
  ──▶ RedisIngestionLimits (Lua 令牌桶) ──▶ Kafka (rcagent.*.v1) ──▶ Consumer ──▶ ClickHouse HTTP

应用 / mock-source
  ──(OTLP)──▶ OTel Collector (尾部采样) ─┬─▶ Kafka (rcagent.otlp.*.v1) ──▶ OtlpConsumer/Decoder ──▶ ClickHouse
                                         └─▶ Prometheus ──▶ Alertmanager ──▶ AlertWebhookController ──▶ PostgreSQL
```

## 2. 关键类按阅读顺序

| 顺序 | 路径 (`backend/src/main/java/io/rcagent/`) | 职责与核心看点 |
|---|---|---|
| 1 | `telemetry/RedisIngestionLimits.java` | HTTP 三信号入口限流：单 Hash + 单段 Lua（用 Redis `TIME` 防时钟回拨），超限算缺额 `Retry-After` 返回 429，Redis 不可用返回 503。只管 HTTP 入口预算，不影响 OTLP/Kafka。 |
| 2 | `telemetry/LogIngestion.java` / `MetricIngestion.java` / `SpanIngestion.java` | HTTP 协议校验、脱敏与发送 Kafka；`202` 表示已入 Kafka，幂等重试靠不可变事件身份。 |
| 3 | `telemetry/OtlpDecoder.java` / `OtlpConsumer.java` | 把 Collector 发来的 protobuf Topic 解码并投影成统一内部模型，与 HTTP JSON 隔离。 |
| 4 | `telemetry/KafkaBatches.java` / `ClickHouseLogs.java` / `ClickHouseMetrics.java` / `ClickHouseSpans.java` | 批量写入 ClickHouse（原生 HTTP `JSONEachRow`），全批入库成功才提交 Kafka offset。 |
| 5 | `telemetry/MetricIdentity.java` / `TraceAssembly.java` / `ServiceTopology.java` | 指标序列完整身份（不混单位/标签）；`TraceAssembly` 按父子 Span 重建瀑布图并显式标记冲突/缺父节点；`ServiceTopology` 仅聚合无歧义跨服务边。 |
| 6 | `telemetry/ObservationDiscovery.java` | 在最长 24h 窗口内查三表合并去重服务名与指标目录（上限 100 条、标签键最多 32 个），让前端/Agent 先发现再查询。 |
| 7 | `telemetry/DataReadiness.java` | 有界就绪检查（默认最多 3 次、总预算 30s），区分“还没查到样本”与“服务健康”。 |
| 8 | `alert/AlertWebhookController.java` / `AlertIngestion.java` / `AlertPlanner.java` | 接收 Alertmanager v4 Webhook，按完整标签身份归档；通过冷却窗口（默认 300s）与 `AlertMapper` 行锁合并运行中任务，避免告警风暴刷爆诊断队列。 |

## 3. 配套配置文件

- Collector 与尾部采样：[deploy/otel/collector.yml](../../deploy/otel/collector.yml)、[deploy/otel/tail-sampling.yml](../../deploy/otel/tail-sampling.yml)（优先保留 ERROR 与慢调用，正常链路按比例采样）。
- Prometheus 规则与 Alertmanager：[deploy/prometheus/alerts.yml](../../deploy/prometheus/alerts.yml)、[deploy/alertmanager/alertmanager.yml](../../deploy/alertmanager/alertmanager.yml)。
- Mock 数据生成器：[mock/src/main/java/io/rcagent/mock/ScenarioGenerator.java](../../mock/src/main/java/io/rcagent/mock/ScenarioGenerator.java)（模拟 `mock-orders` 与 `mock-gateway` 的 `NORMAL` 与 `POOL_TIMEOUT` 两阶段流量）。
