# 指标接入与查询

## 接入

POST `/api/ingest/metrics` 接收指标数组，使用与日志相同的独立 Bearer 接入凭证。管理员会话不能替代凭证。请求最多 512 KiB / 500 个样本；4 个 HTTP 采集并发、32 MiB telemetry Kafka buffer、独立存储写预算与日志共同使用，不占诊断通知 buffer 或查询配额。

```json
[{
  "eventId": "4af85741-a167-441a-b19a-0f2192978510",
  "timestamp": "2026-01-01T00:00:00.123Z",
  "service": "order-service",
  "instance": "order-1",
  "name": "pool_active_connections",
  "kind": "GAUGE",
  "unit": "1",
  "labels": {"pool": "orders"},
  "value": 0
}]
```

示例时间须替换为实际采集时间，30 天前的数据受 TTL 清理。

- eventId 为不可变 UUID；重试保留服务、实例、名称、类型、单位、标签、发生时间和 ID，不修改已有事件。
- timestamp 为 UTC ISO-8601，存储截断为毫秒；支持 1970–2105 年，为 DateTime TTL 的 30 天到期时间保留表示范围。
- service 与日志相同；instance 必填，最多 128 字符。name 由字母/下划线/冒号开头，后续可含数字和点，最多 128 字符。
- kind=GAUGE 为瞬时值；kind=COUNTER 为非负累计计数，可因实例重置而下降。不接收 delta counter 或直方图作为这两类值。
- unit 必填，1–64 字符，支持常见单位和注记，例如 `1`、`ms`、`s`、`By`、`{request}`、`By/s`；允许字母数字及 `% / * . _ { } [ ] ( ) -`，不自动换算。
- labels 必须提供（可为 `{}`），最多 16 对；key 为字母/下划线开头的 ASCII 标识符，最多 64 字符；value 非 null、最多 256 字符。服务端按 key 排序序列化，标签传入顺序不影响身份。
- value 必填、有限 Float64；0 有效，GAUGE 可为负数，COUNTER 不可为负。null、NaN、Infinity 均拒绝。超过双精度精确整数范围的计数不保证精度。

成功为 202 `{accepted,state:"KAFKA_ACCEPTED"}`，不表示已落 ClickHouse。错误码/退避/凭证轮换继承 [日志接入说明](log-ingestion.md)。公共 KafkaBatches 统一确认、隔离和批量存储顺序，不为指标再造一套可靠性机制。

指标 Topic `rcagent.metrics.v1`、消费组 `rcagent-metrics-v1`，独立于日志与诊断消费组；每次最多 5 个批次、两条消费线程、500ms poll timeout。非法批次先可靠写入 `.invalid`，存储失败不提交 offset、每 3 秒重试。原始/隔离 Topic 保留 7 天，ClickHouse 保留 30 天。

## 数据库升级

新环境由 Compose 执行 `deploy/clickhouse/002_metrics.sql`。已有 ClickHouse 卷必须由操作者用受信任管理客户端应用此幂等 SQL（使用已配置的凭证），不能删卷重建。此文件只新增指标表，不修改日志和开发数据。业务状态仍为 PostgreSQL/MyBatis；观测数据复用 ClickHouse 原生 HTTP。

## GET /api/metrics

需要管理员会话。参数：

| 参数 | 语义 |
|---|---|
| service、name | 必填服务和指标名 |
| kind | GAUGE（默认）或 COUNTER |
| instance | 可选，精确匹配 |
| start、end | 毫秒精度 UTC ISO-8601，左闭右开，最长 24 小时；end 可等于排他上界 2106-01-01 |
| aggregation | RAW（默认）、AVG、MIN、MAX、LAST |
| bucketSeconds | 1–3600，默认 60；RAW 不使用桶 |
| limit | 1–2000，默认 500；作用于全查询点数，不是每个序列 |

COUNTER 只支持 RAW/LAST，其他聚合返回 400。聚合先筛选窗口内样本，之后以 UTC Unix 时间对齐桶；窗口边缘桶的点时间可能早于 start，但不会纳入窗口之外的样本。AVG 为已收到样本的算术均值，不是时间加权平均；MIN/MAX 为窗口桶内极值；LAST 为最后发生时间，同时间戳按 eventId 确定性选取。没有样本的桶不生成点。

响应包含 `series`（identity + points）、`truncated`、`state`、start/end、aggregation、bucketSeconds。点包含 timestamp、value、sampleCount、partial。partial 仅表示查询窗口截断了桶，false 不保证采集完整。空查询返回 NO_DATA 和空序列，不表示正常；数据仍可能未就绪。超出点数限制时 truncated=true，需缩小窗口/增加桶宽；不是补造数据缺口。

前端“指标查询”支持服务、实例、时间与指标筛选。一次只展示一个类型/单位/标签一致的序列，保留可访问的样本表；有效 0 正常显示，缺失样本不显示为 0。ECharts 只连接真实点，聚合缺失桶以 null 断线，RAW 连线不代表中间时段有观测。该查询服务供 Agent 和恢复校验直接复用。

## 可视化与验证边界

统一新增 ECharts 6.1.0 + vue-echarts 8.3.2，SVG renderer，按模块注册；指标页按路由懒加载。后续瀑布图/拓扑复用同一图表库，不再引入第二套。04 初次交付时，指标图表懒加载 chunk 约 565 KiB（gzip 195 KiB），构建有 >500 KiB 提示；如实记录，不通过提高阈值掩盖。未实测加载或渲染性能。

单元测试覆盖零值/非法值、单位和标签隔离、边缘桶、空数据、参数绑定、缺失聚合值拒绝、消费者失败及图表点转换。SQL 聚合使用 ClickHouse 原生函数；替身测试只验证协议/选择/映射，不证明真实 ClickHouse 聚合、FINAL、TTL 或 Kafka 重平衡。组件测试替换图表 renderer，浏览器图形和真实服务集成尚未验证。没有启动容器、故障演练或性能负载。

HTTP入口同时受[Redis三信号预算](log-ingestion.md#redis-http入口预算三信号共用规则)保护：429 INGESTION_RATE_LIMITED与503 INGESTION_COORDINATION_UNAVAILABLE分别表示超限与协调不可用，均未接受新批次。
