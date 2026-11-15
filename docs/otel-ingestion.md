# OTel 标准接入

## 路径与协议

`Java Agent → OTLP HTTP/protobuf 或 gRPC → Collector → 独立 OTLP Kafka Topic → 官方 protobuf 解码 → 既有校验/ClickHouse Store → 现有查询页`。

标准 Trace 在 Kafka 前还经过 [有界尾部采样](tail-sampling.md)；日志和指标不受该策略过滤。

Collector 同时接受标准 OTLP HTTP/JSON，但统一以 `otlp_proto` 写 Kafka。它不是 `/api/ingest/*` 的自定义 JSON 数组；也不能把 protobuf 消息写进 `rcagent.logs/metrics/spans.v1`。新源使用 `rcagent.otlp.logs/metrics/spans.v1`，对应消费组独立。Spring Kafka 的二进制消费者复用原有批次确认、隔离、重试和存储顺序；不绕过 Kafka，不重复建立入库服务。业务持久化仍使用 MyBatis，本票无数据库迁移。

新增后端依赖只有官方 `opentelemetry-proto:1.11.0-alpha`，其 protobuf-java 为 4.35.1；alpha 是该 Java 生成物的发布版本名称，不表示把 OTLP 自定义成私有协议。没有手写 protobuf wire parser，也没有把一般 protobuf JSON 当作 OTLP JSON。

## 映射合同

- 资源必须有唯一字符串 `service.name` / `service.instance.id`，并满足既有服务/实例限制。`service.name` 要在本部署全局唯一；不把 `service.namespace` 自动拼入名字。其他资源属性、resource schema/entity 等不进入当前查询模型；原始 Kafka 数据保留七天，不宣称 ClickHouse 保存了全部 OTLP 元数据。
- 日志：SeverityNumber 1–24 映射六级；0 仅在 SeverityText 为现有标准六级之一时接受，未知等级不默认 INFO。Body、事件名、原始时间、scope、日志属性、flags 和丢弃属性数量放入有界 JSON message；不截断超限日志。事件时间优先，否则使用源提供的 observed time 并标明 `OBSERVED_TIME`；两者缺失时拒绝，不补当前时间。
- 日志/指标时间向下对齐毫秒，内容派生标识仍包含原始纳秒时间；Span 保留纳秒。全部沿用 `[1970-01-01,2106-01-01)` 的时间限制，Span 结束可取独占上界。OTLP 的零时间表示未提供，不能凭空构造 epoch 观测。
- 日志可用字符串属性 `rcagent.event_id` 提供 UUID；否则按映射内容生成确定性 UUID v3。完全相同时间与内容的记录可能合并，不能据此算真实日志总量；需区分同内容重复事件时由源提供 UUID。指标按源时间、类型、标签、单位及数值生成确定性 UUID。Kafka 重读同一消息保留标识；并不声称跨任意重新采集都能准确去重。
- Trace/Span ID 从标准字节转换为小写 hex；日志空/全零标识视为未关联，不制造 ID。Span 必须有有效非零 ID。parent 为空/全零即没有观测父标识。kind=0 按 OTLP 允许的 INTERNAL 默认解释，未知枚举拒绝；status 不从错误文本推测。Span events/links 的内容不投影，但其非零数量及源丢弃计数保留在属性；scope 元数据同样保留。完整性仍由现有重建逻辑决定，不因接入成功变成 COMPLETE。

### 指标

| OTLP | 内部序列 |
| --- | --- |
| Gauge | GAUGE，保留真实零值 |
| 累计、单调 Sum | COUNTER，只支持 RAW/LAST，不生成 rate |
| 累计、非单调 Sum | GAUGE，保留累计值，不误称瞬时增量 |
| 累计显式桶 Histogram | `.count` 为 COUNTER；提供 sum 才有 `.sum` GAUGE；提供桶才有带 `le` 标签的 `.bucket` 累计 COUNTER |

直方图原始互斥桶转换为前缀累计桶；数量一致性、有限递增边界和 count 总和都验证。count/bucket 单位为 `1`，sum 保留原单位；所有指标的 `otel_source_unit` 标签保留原始单位（含空字符串），防止不同单位的直方图派生序列合并，也区分空单位与显式 `unspecified`。sum 可能下降，因此不宣称单调。缺失 sum/buckets/min/max/exemplars 不补造，min/max/exemplars 和累计 start time 不进入当前模型，不从这些投影反推精确分位数或重置后的速率。

Delta、未知 temporality、指数直方图、Summary 和缺失数值拒绝并隔离；`NO_RECORDED_VALUE` 点直接省略，空请求没有观测，不变成零。整数绝对值及直方图计数超过 2^53 时拒绝，避免静默舍入。空 unit 使用明确的 `unspecified`，不假设物理单位。

数据点标签标量转文本；数组/对象为 JSON，bytes 为 `base64:` 文本。标签只表达字符串身份，不保留原始标量类型区别。非字母数字下划线键转换为 `_`，数字开头补 `_`；单点内转换碰撞拒绝而不覆盖；非空属性集另加 `otel_attribute_keys`，保存排序后原始键列表的 SHA-256 摘要，使跨点/跨消息的 `http.status` 与 `http_status` 不会合并。scope 属性同样保留键摘要；用户不能覆盖摘要标签。增加 `otel_metric_type`（gauge/sum/histogram）区分原生序列与直方图派生序列；增加非空 `otel_scope_name/version/schema_url` 及 scope 属性。保留标签冲突、展开后超过 16 标签或值长限制均拒绝，不能截断后合并身份。Span 的对应 scope 键使用 `otel.scope.*`。

身份修正仅影响后续解码，不能自动恢复旧投影已经丢失的单位/键信息，也不自动重写历史观测。

单条 Kafka 消息最多 512 KiB、protobuf 嵌套深度 32、投影最多 500 项。最终仍调用各信号已有校验，包括日志 UTF-8 16 KiB、Span 24 小时与属性预算。单消息原子映射：一个不支持的点可导致整条消息隔离，不承诺部分接收。Collector 示例每批最多 16 个原始点；自定义大直方图仍可能超过投影预算，应减小批次/桶数。

## Prometheus 双路径

Collector 的 metrics pipeline 同时导出 Kafka 与 Prometheus；这不是跨系统事务或同一快照：任一路成功不证明另一路成功、消费完毕或查询可见。

- Prometheus 每 15 秒抓取 Collector `8889/metrics`；`send_timestamps=false`，样本时间是抓取时间。ClickHouse 保留源发生时间（毫秒）。不能拿两个相同时间戳当作同一次观测。
- Prometheus 名称下划线转义且禁用单位/类型自动后缀；例如 `demo.request.duration` 的 histogram count 是 `demo_request_duration_count`，内部为 `demo.request.duration.count`。直方图 `le` 边界数值相同，但数值文本格式可能不同。
- 资源名/实例显式暴露为 `service_name` / `service_instance_id`，对应内部 service/instance 字段；Prometheus 自带 job/instance 标签不代替这两个字段。scope 标签由 exporter 生成；内部额外的 `otel_metric_type`、`otel_source_unit` 和原始键摘要是投影身份，不假定两边标签逐字一致。
- 未更新的 exporter 指标 2 分钟过期；随后由 Prometheus 正常抓取/staleness 语义处理。这与 ClickHouse 的不可变历史样本、30 天 TTL 不同。Prometheus 能接收某种类型，不表示当前 ClickHouse 投影支持它。
- 抓取配置有样本和标签上限，超限不是零。Collector 内部指标也被抓取，查看接收拒绝、enqueue failed、export failed/queue 等指标；没有预设“链路健康”结论。

## 部署与确认边界

Collector contrib 0.165.0、Prometheus 3.16.0 通过 `observability` profile 启用。默认核心服务保持不变；Collector 依赖 Kafka healthy 与 backend started（后者不等于 KafkaAdmin 建 Topic 已完成）。禁止自动建 OTLP Topic，启动期等待显式建表/Topic，不靠不受控默认 Topic 配置。

用户按需执行（代理未执行）：

```sh
docker compose --profile observability up -d --build
```

OTLP 4317/4318、Prometheus 9090 只绑定宿主回环；可用 `OTLP_GRPC_PORT`、`OTLP_HTTP_PORT`、`PROMETHEUS_PORT` 改宿主端口。Collector 接口使用当前 `INGESTION_TOKEN` 的 Bearer 鉴权。默认不读 HTTP 通道的 `INGESTION_PREVIOUS_TOKEN`；需双 Token 轮换窗口时使用官方 bearertokenauth `tokens` 或外部 `filename` 配置，并协调客户端，不声称默认轮换无中断。Token 不写入示例、日志或命令行参数。

跨机器接入必须为 Collector/前置代理配置 TLS，不能只改回环绑定来暴露明文凭证。Prometheus 无登录页鉴权，外部访问也须置于受保护代理后。Kafka/ClickHouse 仍仅限受信任 Compose 网络；该网络不是多租户安全边界。

Collector 每信号队列按序列化字节限制为 8 MiB、2 个队列消费者，重试最多 300 秒；采用队列自身批处理，不叠加 batch processor。队列不是磁盘持久化，进程退出、队列满、永久错误或重试耗尽可能丢数据。OTLP 成功响应只表示 Collector 当时接受请求，不是自定义 HTTP 的 `KAFKA_ACCEPTED`，更不证明数据库落盘。

Kafka exporter 单消息上限 500000 字节，为 Topic 512 KiB 留出协议开销；过大单点不保证可拆分，失败需检查 Collector 指标/日志。后端每信号新增 1 个 OTLP 消费者，每次最多 5 条；仍共用既有 telemetry 32 MiB 生产缓冲及 ClickHouse READ4/WRITE2 预算，没有按信号额外复制存储资源池。

后端解码/模型错误写入源 Topic 的 `.invalid`，key 为 `topic:partition:offset`；JSON 信封含 `encoding=otlp_proto_base64`、reason、Base64 payload、原始 byteLength、tombstone/truncated。异常超限记录仅保留 512 KiB 前缀并明确标记，不能把前缀当完整 protobuf 重放；原始数据应在源 Topic 七天保留期内按位置取回。隔离确认失败或存储失败均向外抛出，禁止提前确认消费。

新 Prometheus 卷是持久数据；不要用 `down -v` 当清理命令。本票没有启动或创建任何容器/卷。

## Java 与验证

见 [Java 示例](../examples/java-otel/README.md)。只构建不会启动应用或采集器。

本次检查：85 个后端测试、后端打包；38 个前端测试、类型检查及构建；Java 示例打包；Compose observability 静态检查；官方 Collector 0.165.0 Windows 二进制 SHA-256 校验后执行 `validate` 成功（临时文件交付时清理）。协议测试使用官方 protobuf builder 生成输入，覆盖三信号、真实零值/缺失、精度/标签/桶异常及隔离/存储失败路径。

**未验证**真实 Agent 附加、MDC 注入、Collector 网络鉴权、Kafka 消费、ClickHouse 入库、Prometheus 抓取、浏览器展示或性能；静态校验和替身测试不证明这些行为。没有执行故障注入或停止业务进程。

## 上游依据

- [Kafka exporter 0.165.0](https://github.com/open-telemetry/opentelemetry-collector-contrib/blob/v0.165.0/exporter/kafkaexporter/README.md)
- [Exporter 队列与批处理 0.165.0](https://github.com/open-telemetry/opentelemetry-collector/blob/v0.165.0/exporter/exporterhelper/README.md)
- [Prometheus exporter 0.165.0](https://github.com/open-telemetry/opentelemetry-collector-contrib/blob/v0.165.0/exporter/prometheusexporter/README.md)
- [Bearer Token 扩展 0.165.0](https://github.com/open-telemetry/opentelemetry-collector-contrib/blob/v0.165.0/extension/bearertokenauthextension/README.md)
- [Java SDK 配置](https://opentelemetry.io/docs/languages/java/configuration/)
