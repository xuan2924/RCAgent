# Phase 2：遥测数据链质变（读写隔离、写背压、分布式水位、聚合下推与企业联邦 Seam）

> **目标**：把当前存在多处内部自相矛盾和单机天花板的 `OTLP -> Kafka -> ClickHouse` 数据链，打磨成**中大厂后端面试官逐行拷问都站得住脚**的高可靠可观测数据底座；并引入 **Prometheus 真实联邦查询适配器** 与 **第 4 类信号（发布/配置/K8s 变更事件）**，从根上回答“企业已有监控怎么接”与“变更类故障怎么查”。
> **前置条件**：Phase 1 已全绿提交。执行过程严格遵循 [README.md](README.md) 的工程纪律。

---

## 一、必读现有文件

- 读写隔离与存储：`backend/src/main/java/io/rcagent/telemetry/read/ReadBulkheads.java`、`backend/src/main/java/io/rcagent/telemetry/storage/StorageAdmission.java`、`backend/src/main/java/io/rcagent/telemetry/storage/ClickHouseV2.java`、`backend/src/main/java/io/rcagent/telemetry/read/VolatileReadCache.java`
- 入库与背压：`backend/src/main/java/io/rcagent/telemetry/ingest/OtlpConsumer.java`、`backend/src/main/java/io/rcagent/telemetry/ingest/KafkaBatches.java`、`backend/src/main/java/io/rcagent/telemetry/ingest/WriteBackpressure.java`、`backend/src/main/java/io/rcagent/telemetry/ingest/WriteBackpressureConfiguration.java`、`backend/src/main/java/io/rcagent/telemetry/ingest/IngestionWatermark.java`、`backend/src/main/java/io/rcagent/telemetry/ingest/OtlpValues.java`、`backend/src/main/java/io/rcagent/telemetry/ingest/OtlpDecoder.java`、`backend/src/main/java/io/rcagent/telemetry/ingest/OtlpMetrics.java`、`backend/src/main/java/io/rcagent/telemetry/ingest/LogIngestion.java`、`backend/src/main/java/io/rcagent/telemetry/ingest/SpanIngestion.java`
- 查询与信号：`backend/src/main/java/io/rcagent/telemetry/logs/ClickHouseLogs.java`、`backend/src/main/java/io/rcagent/telemetry/logs/LogQuery.java`、`backend/src/main/java/io/rcagent/telemetry/metrics/ClickHouseMetrics.java`、`backend/src/main/java/io/rcagent/telemetry/metrics/MetricStore.java`、`backend/src/main/java/io/rcagent/telemetry/metrics/MetricQueries.java`、`backend/src/main/java/io/rcagent/telemetry/metrics/MetricQuery.java`、`backend/src/main/java/io/rcagent/telemetry/traces/ClickHouseSpans.java`、`backend/src/main/java/io/rcagent/telemetry/traces/TraceSearch.java`、`backend/src/main/java/io/rcagent/telemetry/signals/ObservationDiscovery.java`、`backend/src/main/java/io/rcagent/telemetry/signals/ServiceTopology.java`
- ClickHouse & OTel 配置：`deploy/clickhouse/001_logs.sql`、`deploy/clickhouse/002_metrics.sql`、`deploy/clickhouse/003_spans.sql`、`deploy/clickhouse/004_v1_indexes_and_rollups.sql`、`deploy/otel/collector.yml`、`deploy/otel/tail-sampling.yml`、`deploy/prometheus/prometheus.yml`、`compose.yml`

---

## 二、核心问题与目标设计

### 1. [BUG / ARCH] 彻底修复读写隔离架空与写背压自激抖动
- **当前矛盾**：
  1. `ReadBulkheads` 声明 UI(16) 与 Agent(4) 独立隔离，但底层 `ClickHouseV2.query()` 全部撞入 `StorageAdmission` 唯一共享的 `Semaphore(4)`（零等待 `tryAcquire`），导致 4 个 UI 请求 100% 饿死全部 Agent 查询；且 `RecoveryVerifier` 绕过 `ReadBulkheads`。
  2. `OtlpConsumer` 3 组 × 2 线程 = 6 个写线程撞 `StorageAdmission` 的 `Semaphore(2)`，第 3 个线程撞 `TELEMETRY_BUSY` 被 `WriteBackpressure` 当成存储故障，**全局暂停所有 3 个 Kafka Consumer**，2 秒后 `clickhouse::ping` 成功又全量恢复，形成持续震荡。
  3. `OtlpConsumer` 按 `byPartition(records)` 逐分区发 ClickHouse INSERT（1 次 poll 最多拆成 8 次微批写入），既容易触发 ClickHouse `Too many parts`，又导致部分分区已写但整批 offset 未提交的放大重放。
- **目标设计**：
  - **废弃共享零等待读闸门**：移除 `StorageAdmission` 对读路径的全局 `Semaphore(4)` 节流；将读并发隔离完全收敛到 `ReadBulkheads`（3 个独立 Resilience4j Semaphore Bulkhead：`ui` 默认 16、`agent` 默认 8、`recovery` 默认 4，均配短等待 `maxWaitDuration = 200ms`，并支持配置化）；所有 ClickHouse 读入口（含 `RecoveryVerifier`）必须走各自对应的 Bulkhead。
  - **写路径合批 + 真实故障背压**：
    - `OtlpConsumer` 单次 poll 得到的同一信号（logs / metrics / spans）记录合并为 **1 次批量 INSERT** 写入 ClickHouse（大幅降低 ClickHouse parts 合并压力），并确保写并发许可 ≥ 消费者总并发线程数（不再因本地线程争用触发背压）。
    - `WriteBackpressure` **按信号维度独立暂停/恢复**（或仅在 ClickHouse 真实不可用/超时/5xx/OOM 时触发，绝对不把本地信号量竞争视为存储宕机），探活恢复采用指数退避（如 2s → 4s → 8s → 30s 上限），避免故障时高频打探测。
    - `KafkaBatches` 坏数据写入 `.invalid` 死信 Topic 改为**单批异步发送 + 批尾统一 `CompletableFuture.allOf(...).get(5, SECONDS)` 确认**，消除每条坏数据 1 次同步 RTT 阻塞消费者线程的放大问题。

### 2. [BUG / ARCH] 恢复失活的写入校验器（消除 ClickHouse 读毒化 `502 SPAN_DATA_INVALID`）
- **当前缺陷**：
  - `OtlpConsumer` 注入了 `LogIngestion`、`SpanIngestion` 却从未调用，`KafkaBatches.consumeBinary` 传入空校验器 `rows -> {}`；时钟倒流（`end < start`）或超长 `statusMessage` 的 Span 会直接落盘 ClickHouse，随后每次读路径 `ClickHouseSpans.decodeSpans` 触发 `502 SPAN_DATA_INVALID` 永久毒化该时间窗与拓扑查询。
- **目标设计**：
  - 在 `OtlpConsumer.logs()` / `spans()` / `metrics()` 入库前强制执行逐条领域校验（复用 `LogIngestion` / `SpanIngestion` 校验逻辑，不再闲置字段）：合法记录正常批写 ClickHouse，不合法记录（含时钟倒流、超长字段、缺失必填项）隔离进 `.invalid` 死信 Topic。
  - 读路径 `ClickHouseSpans.decodeSpans` 保留防御校验，同时对极端历史脏数据增加可观测告警计数，确保写端拦截后新数据 100% 合规。

### 3. [ARCH] 分布式 Redis `IngestionWatermark` + Kafka Rebalance 感知
- **当前缺陷**：
  - `IngestionWatermark` 仅存于单 JVM 内存 `ConcurrentHashMap`，无 `ConsumerRebalanceListener`：分区 Rebalance 迁出后旧节点水位永久停滞，导致 `NO_ANOMALY_OBSERVED` 和恢复验证永久失败；多实例部署时 Pod A 看不到 Pod B 的分区水位；冷启动或低流量空闲分区也会卡死全局水位。
- **目标设计**：
  - 将 `IngestionWatermark` 升级为 **Redis 支持的分布式水位存储**（并提供单机测试用内存实现作为第二适配器）：
    - Redis Key 结构：`rcagent:watermark:{signal}`（Hash，field = `partition`，value = `JSON{maxObservedEpochMs, updatedAtEpochMs, consumerLag}`），TTL 防僵尸分区。
    - 在 `OtlpConsumer` 挂载 `ConsumerRebalanceListener`：分区 `onPartitionsRevoked` 时刷新本地提交并在协调视图标记交接，避免旧 JVM 永久冻结已迁出分区。
    - **空闲分区与历史窗口语义**：区分“Kafka 存在显著未消费 Lag（真正 `INGESTION_LAGGING`）”与“分区无新流量但 Lag = 0（已追平）”；消费者心跳/空 poll 时刷新 `updatedAtEpochMs` 与 lag 视角，使 `covers(signal, windowEnd)` 在冷启动查历史窗口或低流量空闲分区时给出诚实结论，不再误判永久滞后。
  - 用 Testcontainers（Kafka + Redis）集成测试实证：2 个消费者组实例发生分区 Rebalance 后，双方查到的全局水位仍一致且准确。

### 4. [ARCH] 放宽 OTLP 企业兼容性 + 修复 ClickHouse 索引/聚合/Trace 搜索瓶颈
- **OTLP 数据模型企业化（`OtlpValues` / `OtlpDecoder` / `OtlpMetrics`）**：
  - `service.instance.id` 改为可选（缺失时回落 `k8s.pod.name` → `host.name` → `"unknown"`，不再拒收标准 K8s/OTel 数据）。
  - 保留高价值企业 Resource 属性列/Map（`k8s.namespace.name`、`k8s.pod.name`、`k8s.deployment.name`、`service.version`、`deployment.environment`）。
  - `OtlpDecoder.spans` **保留 Span Exception Events**（提取 `exception.type`、`exception.message`、`exception.stacktrace` 截断至合理上限存入 span attributes/events，不再一刀切丢弃）。
  - 将属性与标签上限放宽至企业合理值（如 Metric labels `32`，Span/Log attributes `64`，单批展开上限 `2000`），并支持 `SUMMARY` 或合理记录跳过计数而非整包毒化。
- **ClickHouse DDL 与查询性能升级（允许破坏性重建 `deploy/clickhouse/`）**：
  - **Logs（`001_logs.sql` + `ClickHouseLogs` + `LogQuery`）**：
    - 把正文 `body` 与结构化属性 `attributesJson` 拆列存储（不再把整条日志包成单一 JSON 塞进 `message` 导致搜 `"body"` 命中全表）；改用 `tokenbf_v1` + 小写物化列 `bodyLower` 让关键词检索真正命中跳数索引！
    - `LogQuery` 允许 `service` 可选（当提供 `traceId` 时支持跨服务查整条链路日志，满足真实排障刚需）。
    - `ClickHouseLogs.patterns` 增强正则脱敏聚类：替换 UUID、Hex ID、IPv4、时间戳、长数字与路径参数为占位符，避免高基数 `GROUP BY` 爆 `max_result_bytes`。
  - **Metrics（`004_v1_indexes_and_rollups.sql` + `ClickHouseMetrics` + `MetricQueries`）**：
    - 修正 `metrics_1m` 排序键：将 `minuteMillis` 提前至 `(service, name, kind, minuteMillis, instance, labelsJson)`，使时间窗裁剪在分区内高效生效；并增加 `COUNTER` 分钟级 Rollup 支持。
    - **聚合下推 ClickHouse**：将 `MetricQueries.counterChanges()`（基于 `argMin`/`argMax` 与 reset 检测或按时间桶聚合）、`histogramQuantiles()`、`compareBaseline()` 的核心聚合下推至 ClickHouse SQL，支持多标签过滤（`Map<String, String>`）与跨实例聚合（`sum`/`avg`/`max`），彻底打破原 `RAW <= 2000` 行即报 `422 METRIC_ANALYSIS_TRUNCATED` 的天花板。
    - 增强 `compareBaseline()` 支持可选偏移对比（前一个周期 vs 24h 前同期，避免日周期误报）。
  - **Traces & Discovery（`ClickHouseSpans` + `TraceSearch` + `ObservationDiscovery` + `ServiceTopology`）**：
    - `TraceSearch` 新增 `status`（如 `ERROR`）、`minDurationMs`、`operationName` 过滤条件（在 `ClickHouseSpans.search` 中下推过滤），彻底解决高 QPS 下错误/慢链路被健康流量淹没的问题。
    - `ObservationDiscovery` 缓存 Key 按小时桶对齐（与 `observation_catalog_1h` 一致，大幅提升缓存命中率），并支持前缀搜索/分页（突破硬编码 100 服务/100 指标截断）。
    - `ServiceTopology` 补充识别客户端 Span 中的远端依赖属性（`db.system`、`messaging.system`、`peer.service`、`server.address`），将 DB/Redis/Kafka/外部 API 作为虚拟依赖节点纳入拓扑，而不只是两个已埋点微服务之间的边。

### 5. [ARCH] 企业观测联邦 Seam：新增真实 `PrometheusMetricStore` 适配器
- **简历含金量关键升级**：当前 `deploy/otel/collector.yml` 已经把指标同时推给 Prometheus（`deploy/prometheus/prometheus.yml` 抓取 `:8889`），但后端从不查 Prometheus。
- **目标设计**：
  - 梳理 `MetricStore` 接口为干净的指标查询 Seam（支持时序查询、聚合查询、目录发现）。
  - 保留 `ClickHouseMetrics` 作为默认内置热存适配器（`rcagent.telemetry.metrics-backend=clickhouse`）。
  - 新增真实 **`PrometheusMetricStore` 适配器**（`rcagent.telemetry.metrics-backend=prometheus` 或 `federated`）：通过 Prometheus HTTP API (`/api/v1/query_range`, `/api/v1/series`, `/api/v1/label/...`) 执行安全参数化 PromQL（含严格标签转义、防 PromQL 注入、`rate()`/`histogram_quantile()` 服务端下推、复用长连接 `HttpClient` + `ReadBulkheads`）。
  - **价值**：满足 “Two adapters = a real seam”，用可运行的集成测试证明 RCAgent 既可内置 ClickHouse 统一热存，也能零改造旁路接入企业已有 Prometheus/VictoriaMetrics/Thanos！

### 6. [FEAT] 引入第 4 类企业核心信号：变更与基础设施事件（`change_event`）
- **为什么必做**：中大型企业生产故障 70%+ 由发布、配置变更、DDL 或 K8s Pod OOMKill/驱逐引发；缺少变更信号会让 AIOps 面试官直接质疑业务真实性。
- **目标设计**：
  - 新建与 `logs`/`metrics`/`traces` 同级的独立包 `telemetry.changes`（并纳入 `ArchitectureTest` 包边界约束）。
  - 在 PostgreSQL 新增 `change_event` 表（Flyway 迁移：`id`, `service`, `environment`, `change_type` [`DEPLOY`|`CONFIG`|`K8S_EVENT`|`DB_SCHEMA`|`SCALE`], `title`, `summary`, `version_before`, `version_after`, `actor`, `source`, `occurred_at`, `metadata jsonb`，索引 `(service, occurred_at DESC)`）。
  - 提供受 Bearer Token 保护的入库 Webhook `POST /api/changes/webhook`（复用 `BearerBodyBoundary`）及查询接口 `GET /api/telemetry/changes`（支持按服务/时间窗/类型查询，解析 `ServiceAliasService`）。
  - 在 `mock/` 的 `ERROR_SPIKE_BAD_DEPLOY` 与 `CPU_THROTTLE_PRESSURE` 故障场景切换时，通过 `mock` 向该 Webhook 发送真实结构的发布/K8s 限流变更事件，供 Phase 4 Agent 关联诊断与 Phase 5 评测基准使用。

---

## 三、推荐垂直切片顺序（逐片红→绿）

1. **Slice 1（读隔离与写背压 Bug 修复）**：先写红灯测试复现“UI 占满 4 个读请求饿死 Agent”和“3 个并发写线程触发全局 Consumer 暂停震荡” → 拆掉 `StorageAdmission` 读闸门、收敛到 `ReadBulkheads`、实现跨分区合批写入与按真实存储异常触发的独立背压 + 批尾并发确认 `.invalid`。
2. **Slice 2（写入校验恢复）**：先写红灯测试向 Kafka 发一条 `end < start` 的坏 Span 复现 `502 SPAN_DATA_INVALID` → 接入 `LogIngestion`/`SpanIngestion` 校验并路由坏记录至 `.invalid`。
3. **Slice 3（Redis 分布式水位）**：先写 Testcontainers（Kafka+Redis）多消费者 Rebalance 水位红灯测试 → 实现 Redis `IngestionWatermark` + `ConsumerRebalanceListener` + 空闲分区/Lag 语义。
4. **Slice 4（OTLP 兼容性 + ClickHouse DDL 与查询升级）**：更新 `deploy/clickhouse/` 干净建表 DDL，落地 logs 拆列+索引、跨服务 `traceId` 查日志、日志脱敏聚类、metrics 排序键与聚合下推、trace `ERROR`/慢耗时过滤、discovery 缓存对齐与分页、topology 外部依赖节点。
5. **Slice 5（Prometheus 联邦查询适配器）**：实现 `PrometheusMetricStore`（含 PromQL 安全构造、rate/quantile 查询与错误处理），写 HTTP Stub + 真实 Prometheus 查询解析测试，支持配置切换 `clickhouse` / `prometheus`。
6. **Slice 6（`change_event` 第 4 信号）**：新增迁移表、入库 Webhook、查询 API、ArchUnit 规则更新、`mock` 场景联动推送，同步 OpenAPI 契约与前端类型。

---

## 四、验收标准（Completion Criteria — 全部勾选方可进入 Phase 3）

- [ ] `ReadBulkheadsClickHouseIT` 证明 UI 满载并发时 Agent 与 Recovery 仍可独立获取读许可，不再被共享 `Semaphore(4)` 饿死。
- [ ] `WriteBackpressureKafkaIT` 证明正常多分区高并发写入不触发假性背压抖动，且 ClickHouse 真实不可用时按信号暂停并指数退避恢复；坏 Span/Log 进入 `.invalid` 而不毒化读路径。
- [ ] Redis `IngestionWatermark` 在多消费者 Rebalance 集成测试中不冻结旧分区水位，空闲分区不导致永久 `INGESTION_LAGGING`。
- [ ] OTLP 缺失 `service.instance.id` 仍可正常入库；Span Exception Stacktrace 与 `k8s.*`/`service.version` 属性完整保留；`MetricQueries` 突破 2000 原始行限制并支持多标签与跨实例聚合；`TraceSearch` 支持按 `ERROR` 与 `minDurationMs` 过滤；`LogQuery` 支持仅凭 `traceId` 跨服务查询。
- [ ] `PrometheusMetricStore` 可通过配置启用并通过 PromQL 契约测试，证明可观测读层真正具备双适配器联邦 Seam。
- [ ] `change_event` 入库 Webhook、查询 API、ArchUnit 约束及 `mock` 故障变更事件联动均已打通并通过测试。
- [ ] `OpenApiContractTest`、`ArchitectureTest`、`scripts/guard.sh` 及完整 `scripts/verify.sh` 全绿；完成双轴自审并按中文格式提交。
