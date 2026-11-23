# 后端存储验收：重放、扫描量、批查与限流

**验收结论**：分钟聚合只走重放安全的路径；九路合并减少往返而不减少扫描量；日志索引在当前默认 `FINAL` 查询中没有减读；Redis 不可用时，采集入口拒绝请求，易失缓存回源继续服务。均由生产代码访问一次性容器，未连接业务环境、未调用模型、未修改产品配置或逻辑。

环境：ClickHouse `25.3.3.42`（2 CPU / 3 GiB，`max_threads=auto(2)`）、Redis `7.4.2-alpine`、JDK 21。使用生产 DDL `001_logs.sql`、`002_metrics.sql`、`004_v1_indexes_and_rollups.sql`。每种查询对照预热 2 轮、交替先后顺序实测 20 轮。用每轮独立 `log_comment` 联结客户端计时与 `SYSTEM FLUSH LOGS` 后的真实 `system.query_log`，核对 240 个观测点与 400 个 HTTP 查询。分位数按 nearest rank 分别计算，客户端含 Java 解码，服务端取 `QueryFinish`；`read_rows/read_bytes` 是 ClickHouse 计数，不等于输入行数或物理磁盘字节。

## 一、分钟视图及重放正确性

60 分钟，84,000 个独立指标事件 + 36,000 行高值重放，共 **120,000 行**。回放使用单独的 INSERT（同一批内重复可能被写入优化提前折叠）；模拟 Kafka 提交后重复投递，不测 Kafka 网络。数据窗口始于两日前 UTC 正午，落在单一分区。`metrics_1m_epoch` 中最小时间设在窗口之前，生产按整分钟读聚合状态；对照把起点内移 1 ms 触发生产 raw `FINAL` 分支，第一条样本在 +20 ms，两组实际输入相同。为不让后台合并消除待测重放，专用原表在测试期间停止后台 merges；未对开发库或宿主服务做此操作。

|聚合 / 路径|read_rows P50/P95|read_bytes P50/P95|服务端 ms P50/P95|客户端 ms P50/P95|
|---|---:|---:|---:|---:|
|MIN 原表|207,000 / 207,000|16,795,956 / 16,795,956|44 / 52|51.21 / 58.60|
|MIN 分钟视图|84,302 / 84,302|6,937,462 / 6,937,462|28 / 32|33.46 / 39.01|
|MAX 原表|207,000 / 207,000|16,795,956 / 16,795,956|44 / 85|49.91 / 92.95|
|MAX 分钟视图|84,302 / 84,302|6,937,462 / 6,937,462|28 / 29|33.04 / 35.19|
|LAST 原表|207,000 / 207,000|16,795,956 / 16,795,956|46 / 48|51.79 / 54.30|
|LAST 分钟视图|84,302 / 84,302|6,971,062 / 6,971,062|28 / 29|33.36 / 35.09|

每次核对 60 个窗口的身份、时间、值及每桶 1,000 个独立样本计数。MIN/MAX/LAST 均减读 **59.27%**；不把生产“分钟表 + 历史回退”SQL 描述成只扫描 60 行。

**为什么 AVG 不做相同优化？** 每分钟目标序列有 300 个值为 100 的样本和 700 个值为 10 的样本，均值为 37；将每个高值重复两次，36,000 个重复行恰占总写入行数的 30%。未经去重的 `avgMerge(average)` 每分钟均为 **60.625，偏高 63.851%**；生产 `AVG → metrics FINAL` 还原 **37.000，60/60 个桶误差为零**。`avg-replay.json` 保存两条路径各 60 个实际值。

## 二、恢复验证九路查询

按 `RecoveryObservation` 的两服务 × 三指标 + 三个连接池指标构造 9 个 RAW 选择，同一 60 秒窗口、相同实例和生产查询限额。20 轮均核对 9 个有序结果集共 1,400 行的全部字段。测量 `ClickHouseMetrics.query/queryBatch` 至返回结果，不包含上层修复或人工审批。

|每轮|HTTP 往返|扫描行 / 字节|累计服务端耗时 P50/P95|客户端总耗时 P50/P95|
|---|---:|---:|---:|---:|
|串行 query ×9|9|759,000 / 61,594,812|158 / 163 ms|199.73 / 209.92 ms|
|一次 queryBatch|1|759,000 / 61,594,812|114 / 123 ms|126.90 / 136.13 ms|

**客户端 P50 降 36.5%，P95 降 35.2%**。收益是少往返和合并执行；不是少读了 8/9 数据。独立完整预跑 `pilot/` 的 P95 为 210.59 → 135.75 ms。

## 三、日志批写、去重与索引

100,000 个唯一事件：99,000 条 INFO、1,000 条 ERROR（集中于窗口局部、包含指定异常短语），交错插入 20,000 条完全相同的重放。两表均以 10 个 10,000 行原始批 + 10 个 2,000 行重放批交替写入；无索引对照复制同一 DDL，仅移除两项跳数索引。两表均为 20 parts，EXPLAIN 各有 20 个有效 granule。生产 `ClickHouseLogs.append` 含索引表累计 0.931 s，**128,926 物理行/s**（单机批写，不含造数、Kafka 或 HTTP 接入层）；无索引对照为 147,251 行/s。两表均验证物理 120,000 行，`FINAL` 后 100,000 行、100,000 个唯一 ID，保留全部 1,000 条 ERROR。

全窗口查询 `ERROR + reservation deadline`，每轮用生产 SQL 逐条对比实际返回的前 201 条记录（分页含一个探测项）。

|设置与路径|SelectedMarks|read_rows|read_bytes|服务端 ms P50/P95|
|---|---:|---:|---:|---:|
|默认 FINAL，无索引|20|132,000|17,949,418|21 / 23|
|默认 FINAL，生产双索引|20|132,000|17,949,418|21 / 22|
|查询级允许 FINAL 用索引，无索引|20|132,000|17,949,418|20 / 23|
|查询级允许 FINAL 用索引，生产双索引|2|12,000|1,641,730|8 / 9|

**工程结论**：25.3 的 `use_skip_indexes_if_final=0`，默认路径不能宣称索引带来减读。在两表都仅针对单条查询允许 FINAL 使用跳数索引的对照中，`severity_idx` 实际裁掉 18/20 个 granule，扫描行数降 **90.9%**；本条件下 `message_idx` 未出现在裁剪计划中。没有更改服务默认设置；涉及同 ID 不同值的更新语义时应单独验证，不能直接照搬实验开关。完整计划与实际行数见 `log-layout.json`。

## 四、Redis 原子限流与故障语义

16 个客户端线程调用实际 `RedisIngestionLimits` Servlet 过滤器（本地请求/响应壳），由 Lettuce 向真实 Redis 执行生产 `ADMIT` Lua。容量 100，补充 1 token/36 秒；每次请求前后使用 Redis TIME 包围，用桶终态的余额/时间反推下一个 token 补满时刻，逐条校验 Retry-After 的秒级向上取整范围。`redis-burst.json` 保留 500 个时间区间、返回码、Retry-After 和 Redis SLOWLOG 的 500 个 EVALSHA 耗时。

- **179 ms** 内 500 次请求，100 次受理、400 次 429、0 超发；400 个 `Retry-After` 均为 36 秒。Lua 服务端 P50/P95 **26/65 μs**，本地过滤器含客户端往返为 **1.848/3.752 ms**，不把两者混为一谈。
- 停止并移除本测试持有的 Redis 容器后，对采集再发 16 个并发请求，**16/16 返回 503**，不把协调故障伪装成 429。对同一存储查询发起 16 路重叠只读请求，**16/16 返回实际 ClickHouse 的去重计数 100,000，回源 16 → 1 次**。测试在其中 15 个等待者进入同机合并点后放行源读取；直查对照按真实存储适配器的 4 个读许可限流。本项验证重叠请求合并和结果，不测自然命中率或故障期间延迟。

## 复算、复跑及清理

```sh
node checks/performance/storage-summary.mjs docs/evidence/backend-storage-benchmark > /tmp/storage-summary.json
cmp /tmp/storage-summary.json docs/evidence/backend-storage-benchmark/summary.json
(cd docs/evidence/backend-storage-benchmark && sha256sum -c SHA256SUMS)
```

```powershell
# 从项目根目录运行；使用新的绝对路径。未设置 opt-in 时不运行容器基准。
$env:RCA_STORAGE_BENCH='yes'
$env:RCA_STORAGE_DIR=Join-Path (Get-Location) "backend/target/storage-bench/$([guid]::NewGuid())"
mvn -o -q -f backend/pom.xml '-Dtest=BackendStorageBenchmarkIT' test
node checks/performance/storage-summary.mjs $env:RCA_STORAGE_DIR
```

代码入口：[存储基准](../../../backend/src/test/java/io/rcagent/telemetry/BackendStorageBenchmarkIT.java)、[Redis 探针](../../../backend/src/test/java/io/rcagent/telemetry/RedisStorageProbe.java)、[离线汇总](../../../checks/performance/storage-summary.mjs)。主归档为含认证 Redis 与 query_log 涉表字段的最终完整运行；`pilot/` 是前一次完整测量，单独保存、不合并分位数。早期调试输出未作成绩。后端单测 436/436 通过。按本实验启动日志精确核对 ClickHouse、Redis、Ryuk 容器 ID；无残留，不执行全局清理、未向其他项目容器发送命令。核查记录见 `cleanup.json`。
