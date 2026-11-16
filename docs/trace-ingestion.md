# Span 接入与调用链查询

## POST /api/ingest/spans

使用独立 Bearer 接入凭证，不接受管理员会话替代。复用公共 HTTP 512 KiB / 500 条限制、采集并发 4、telemetry Kafka buffer 与存储读写隔离。202 `KAFKA_ACCEPTED` 仅表示 Kafka 确认，不表示已落库；不确定失败时保留原标识和原内容重试。

```json
[{
  "traceId": "00000000000000000000000000000001",
  "spanId": "0000000000000001",
  "parentSpanId": null,
  "service": "order-service",
  "instance": "order-1",
  "name": "checkout",
  "kind": "SERVER",
  "start": "2026-01-01T00:00:00.123456789Z",
  "end": "2026-01-01T00:00:01.123456789Z",
  "status": "ERROR",
  "statusMessage": "connection acquisition timeout",
  "attributes": {"pool.name": "orders"}
}]
```

示例时间应替换为实际观测时间；超过保留期限的数据会被 TTL 清理。

- traceId 为非零 32 位小写十六进制，spanId 为非零 16 位小写十六进制。parentSpanId 为同样的 16 位标识或 null；空字符串/全零不是根节点表示法。OTLP 通道须显式转换其空父标识，不能混用编码。
- service 为已有服务标识规则，instance 必填且最多 128 字符，name 必填且最多 256 字符。
- kind 为 INTERNAL/SERVER/CLIENT/PRODUCER/CONSUMER；status 为 UNSET/OK/ERROR，不能把 UNSET 当成服务健康。
- start/end 为 ISO-8601，规范化为 UTC 并保留纳秒；只接收已结束 Span，允许零耗时，最长 24 小时。start 位于 `[1970-01-01,2106-01-01)`，end 可等于上界且不能早于 start。
- statusMessage 必须提供（可为空），最多 4096 字符；attributes 必须提供（可为 `{}`），最多 32 对，非空 key 最多 128 字符，非 null value 最多 512 字符。自由文本可能敏感，发送方应先脱敏。
- 重试保留 traceId/spanId 和所有内容；不同内容不会静默覆盖，查询中作为冲突版本显示。SHA-256 基于当前固定持久化字段和排序后的属性 JSON，摘要编码变更须迁移设计。

Topic `rcagent.spans.v1`、消费组 `rcagent-spans-v1`；两条消费者线程、每 poll 最多 5 个批次、500ms poll timeout。复用 KafkaBatches：隔离消息确认后才继续，存储失败不提交 offset，3 秒间隔重试。原始与 `.invalid` Topic 保留 7 天。日志/指标/Span 共用观测资源上限，不侵占诊断通知预算；不是每种信号各获一份无限存储并发。

## 存储升级

新增 `deploy/clickhouse/003_spans.sql`。新环境 Compose 自动初始化；已有卷由操作者用受信任管理客户端应用此幂等脚本，不删卷、不重写日志或指标。业务持久化仍为 MyBatis/PostgreSQL。

ClickHouse 使用 ReplacingMergeTree + FINAL，键为 `(traceId,spanId,contentHash)`；完全重复去重，冲突内容保留。start/end 以 Int64 纳秒保存，TTL 以秒级到期时间在后台合并中异步清理，保留策略为 30 天。公共输入边界预留 DateTime TTL 余量，见 ADR 0004。

## 查询 API

均需管理员会话，使用公共 `TraceQueries`，后续 Agent 直接复用。窗口最长 24 小时，按 **Span 开始时间** 左闭右开过滤，支持纳秒边界。结果受 ClickHouse 4 MiB 结果预算和 HTTP 读取 8 MiB 上限约束；超限为明确错误，可缩小查询窗口，不降级为无数据。

- `GET /api/traces?service=...&instance=...&start=...&end=...&keyword=...&limit=50`：service 必填，instance 可选精确匹配，keyword 可选对操作名称作不区分大小写的子串匹配。limit 1–100，默认 50。响应 traces、truncated、state、start/end、source；每个命中含 firstSeen/lastSeen、matchedSpanCount 和 matchedErrorCount。计数只针对筛选命中的唯一 Span ID；冲突版本中有 ERROR 的 ID 纳入错误计数，不宣称是整条 Trace 的总量。
- `GET /api/traces/{traceId}?start=...&end=...`：读取该窗口内所有服务的同一 Trace，最多 1000 个观测版本，多取一条判断截断。故意不继续施加服务筛选，避免抹去跨服务父节点。

详情返回 nodes、missingParentIds、warnings、truncated、state、completeness、窗口与来源。每个节点提供原始 span、conflictingVariants、depth、offsetMillis、durationMillis 与局部 warnings。

重建按实际父 ID 进行，容忍乱序及完全重复；迭代遍历避免深链递归溢出。缺失父标识只说明当前结果未包含该父节点，可能由窗口、截断、采样或延迟造成。环内边和身份歧义边不连接，其他可信边保留；多个根显式提示。时序越界作为可能的异步/时钟偏差提示，不用它凭空改写父关系。

- `NO_DATA`：目前未获取到观测，不能认定无异常或不存在调用。
- `READY + UNKNOWN`：已获取结果，但完整性未知；即便所有父标识可连接，也无法发现未收到的叶 Span。
- `READY + INCOMPLETE`：已发现缺失、冲突、环、多根或截断，不能完整重建。
- 查询失败通过明确错误返回，与上述状态分离。

界面支持筛选或直接 Trace ID 查询；瀑布图基于偏移与真实耗时，层级显示来自确定的父关系。前 20 行可通过图表缩放条切换，所有返回节点均有可访问明细表。零耗时在表中正常显示 0，不画假时长；错误同时通过文字和颜色表示。冲突节点展示一个真实版本并提供其他版本，且不把它用作确定父节点。

## 选型与验证边界

复用 ECharts 6.1.0/vue-echarts 8.3.2，无新增图表依赖。标准堆叠条形图表达起点偏移和耗时，共用图表样式令牌；图表路由懒加载，本轮构建的共享引擎 chunk 约 533 KiB（gzip 183 KiB），保留构建大小提示，未声称实测性能。

确定性测试覆盖纳秒映射、稳定内容身份、乱序/完整结构、缺失父、环、冲突、深链/截断、错误 Span、空数据和存储失败。图表测试只检查传给成熟 renderer 的配置；不伪造 Canvas/浏览器成功。没有启动 Kafka/ClickHouse、真实服务或故障演练，真实 FINAL/TTL、浏览器图形及端到端接入效果仍待授权或用户验收。

HTTP入口同时受[Redis三信号预算](log-ingestion.md#redis-http入口预算三信号共用规则)保护：429 INGESTION_RATE_LIMITED与503 INGESTION_COORDINATION_UNAVAILABLE分别表示超限与协调不可用，均未接受新批次。
