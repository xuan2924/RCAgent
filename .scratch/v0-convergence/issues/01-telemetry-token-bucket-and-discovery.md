# 01: HTTP 采集令牌桶限流与观测目录发现

**What to build:** 外部采集器通过 HTTP 接入日志、指标样本与 Span 时，受基于 Redis 服务器时间的原子令牌桶（HTTP Request Budget）保护，兼顾稳态补充速率与合理突发容量；同时运维人员与诊断任务可在受限时间窗口内直接查询已入库的服务列表与指标序列目录（含名称、类型、单位及有界标签键摘要），无需盲猜服务名或指标名。

**Blocked by:** None (can start immediately).

**Status:** resolved

- [x] 将 HTTP 三信号采集入口限流替换为单 Hash Key + 单段 Lua 脚本的令牌桶算法，使用 Redis `TIME` 计算时间差并抵御小幅时钟回拨（`last` 不倒退），动态设置至少覆盖空桶补满时间的 TTL，超限时按缺额计算并返回 `Retry-After` 秒数；Redis 不可用仍返回 503。
- [x] 配置项清晰表达突发容量与每秒补充速率，代码排版舒展清晰，并在注释与文档中明确其职责为 HTTP 接入层请求预算（不冒充 OTLP/Kafka 全链路吞吐上限）。
- [x] 提供受限时间窗口（最长 24 小时）内的已观测服务发现与指标序列目录查询接口，返回有界数量的服务名、指标名称、类型（GAUGE/COUNTER）、单位、关键标签键集合与截断标记，不执行无界全表或高基数标签值扫描。
- [x] 单元测试与组件测试覆盖令牌桶突发耗尽、按速率补充、时钟回拨、TTL 过期不异常复活、缺额 `Retry-After`、Redis 故障 503，以及服务/指标序列目录查询的正常、空结果、截断与非法时间窗口分支。

## Answer

- HTTP 接入使用单 Hash `rcagent:ingestion:tb:{signal}` 与单段 Redis Lua；Redis TIME 转毫秒，`last` 不倒退。返回 0 代表放行，正数代表缺额计算的 Retry-After 秒数；协调异常或非法响应 fail-closed 503。
- 兼容既有配置与环境变量：`capacity() = requestsPerWindow`，`refillPerSecond() = requestsPerWindow / windowSeconds`（浮点除法）。默认容量 120、补充 2 请求/秒；TTL 为补满时间向上取整加 10 秒。仅是 HTTP 请求预算，不限制 OTLP/Kafka 总吞吐。
- 新增可注入 `ObservationDiscovery` 与 REST `/api/telemetry/services`、`/api/telemetry/metrics`。方法分别为 `services(Instant start, Instant end)`、`metrics(String service, Instant start, Instant end)`；结果包含 `services` 或 `metrics`、`truncated`、`start`、`end`。嵌套 `MetricDescriptor(name,kind,unit,labelKeys,labelsTruncated)` 供 Ticket 05/06 复用。
- 查询要求 ISO Instant、毫秒精度、左闭右开且最长 24h；服务从三个真实表合并去重，Span 使用 startNanos 与毫秒参数转换。目录最多 100 条；按名称/类型/单位汇总标签键，最多展示 32 个，额外 1 项检测截断。摘要不是完整序列身份，也不是环境服务清单。
- 所有查询通过既有 `ClickHouseTransport` / `ClickHouseHttp` 参数与查询预算；`groupUniqArrayArray(33)(JSONExtractKeys(labelsJson))` 有界聚合键名，不按标签值聚合或返回值。空数据返回空列表；数据库错误继续传播，不伪装成空数据。
- 验证：`mvn -f backend/pom.xml test`：**373 tests，0 failures / 0 errors / 0 skipped**；其中 `ApplicationWiringTest` 3 项通过。
- 真实组件验证：`python backend/src/test/java/io/rcagent/telemetry/discovery_components.py`：**2 tests passed**。Redis 7.4 验证实际生产 Lua 的突发、补充、回拨、缺额、动态 TTL 与自然过期；ClickHouse 25.3.3.42 验证实际生产 SQL 的三表目录、边界时间、空标签与 33 键有界聚合。Java 测试另外覆盖 HTTP 429/503、目录截断、空结果、非法窗口及 REST 契约。
- 组件测试使用独立名称、无宿主端口、受内存约束的临时容器；均已清理，不触及开发资源。未执行端到端故障演练。未修改共享配置、规格或 map.md（遵守本任务文件边界）。
