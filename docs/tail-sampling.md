# Trace 尾部采样

标准 OTLP 路径复用 Collector contrib 0.165.0 的 `tail_sampling`，在 `memory_limiter` 后、Kafka exporter 前运行。`deploy/otel/tail-sampling.yml` 作为第二份配置合并到基础 Collector 配置；日志、指标的 pipeline 不受此采样策略过滤。自定义 HTTP Span 入口仍按原协议写入，不在后端再采样一次。

## 策略与参数

默认 `trace-complete`：从首次收到某 Trace 的 Span 起等待，随后对已积累的 Span 判断；这个策略名不表示已知链路完整。ERROR 状态、慢调用与正常概率三个策略为 OR 关系，没有另加 drop 策略或全局速率配额来覆盖错误/慢调用的保留判断。

| 环境变量 | 默认值 | 依据/含义 |
| --- | --- | --- |
| TAIL_DECISION_WAIT | 10s | 开发默认的有界等待；不是观测得出的最优延迟，长事务/迟到数据可超窗 |
| TAIL_SLOW_MS | 1000 | 用于示例的慢调用阈值；按最早开始至最晚结束的跨度，不是 Span 耗时求和 |
| TAIL_NORMAL_PERCENT | 10 | 正常 Trace 的确定性概率策略，固定 salt；配置应取 0–100，不是对有限样本的精确配额 |
| TAIL_NUM_TRACES | 512 | 小环境的待决 Trace 数上限，不宣称满足生产吞吐 |
| TAIL_MAX_TRACE_BYTES | 131072 | 单 Trace 序列化大小预算，超限可在决策前丢弃 |
| TAIL_SAMPLED_CACHE_SIZE | 8192 | 保留决策的 LRU 条目数 |
| TAIL_DROPPED_CACHE_SIZE | 8192 | 丢弃决策的 LRU 条目数 |

512 × 128 KiB 是 64 MiB 的序列化预算量级，不是 Java/Go 堆占用实测或精确上限；还有对象、索引、在途消息和队列开销。仍受基础配置全局 memory_limiter、512 MiB 容器及现有有界队列约束。决策缓存只保存 ID/决定，不保存全部 Span；两者均为有限条目，不是无限期历史。

策略列表可以直接修改挂载的 YAML，例如改变 status/latency/probabilistic 的组合；环境仅暴露常用参数，不另建配置管理 UI。配置改变后由操作者重新创建 Collector，不能声称历史 Trace 使用了当前参数。数值扩大前应评估整体预算，性能验证另行授权。

## 迟到、压力与重启

- 决策后且缓存命中：迟到 Span 继承先前决定；已丢弃 Trace 后到的 ERROR 不能使先前数据重新出现，已保留 Trace 的后续 Span 可以继续导出。
- 决策记录淘汰/重启丢失后：后到的同 Trace ID 可能作为新的部分 Trace 再等待并决策，因而同一 Trace 不同部分可能有不同结果。缓存没有可承诺的时间保留窗。
- `block_on_overflow=false`：容量满可淘汰最旧待决 Trace；`maximum_trace_size_bytes` 可丢弃大 Trace。**错误和慢请求优先不等于必保留**，内存压力、输入拒绝及 exporter 失败同样可造成缺失。
- `drop_pending_traces_on_shutdown=true`：退出时丢弃仍未决的缓存，不把半段数据提前当成完整 Trace 决策。内存缓存不持久化；不承诺重启无损。
- 单个 Trace 必须路由到同一 Collector。本 Compose 只有一个采样实例；未来横向扩展需要按 Trace ID 路由，不可随意 round-robin。当前没有新增负载均衡器。

观察 Collector 内部指标中的 `sampling_trace_dropped_too_early`、`sampling_trace_removal_age`、决策延迟、迟到 Span 和采样决策计数，以及接收/队列/导出失败。指标名称以固定版本暴露为准；不得拿 sampled span 数当请求总量或真实错误率。

## 查询证据边界

Trace 搜索、详情及服务拓扑的响应新增 `traceCoverage`（不改变持久化 Span 格式）：

- `populationCoverage=UNKNOWN`：总体请求覆盖未知。
- `historicalPolicy=UNKNOWN`：没有持久化每条历史 Trace 的真实决策，不能根据当前默认值补写历史采样事实。
- `samplingPossible=true`：可能受尾部或上游采样影响，不表示已经证实每条记录都经过本 Collector。
- `requestTotalsAvailable=false`：观测计数不能换算为请求总量，也不能简单除以默认 10%。
- `notice`：给界面和诊断查询消费者的明确边界说明，包括空结果不证明没有请求。

这与现有 `completeness=UNKNOWN/INCOMPLETE` 的结构缺失判断分离：已发现缺父节点依然 INCOMPLETE；仅因可能采样不捏造一个确定缺失。空搜索、空 Trace 和空拓扑也返回覆盖边界。前端显示后端说明，字段可选仅用于兼容滚动更新期间的旧缓存响应；不会回显 `undefined`。查询失败仍是错误，不包装成空结果或采样结论。

## 固定样本检查

`checks/collector` 直接依赖同版本官方 processor，运行进程内测试；没有监听器、采集服务、网络 exporter 或数据库。Go 只作为第三方组件的测试工具，不新增 Go Worker/后端。依赖锁定于 go.mod/go.sum，不用自写 Java 规则替身证明 Collector 的行为。

```sh
cd checks/collector
go test -count=1 ./...
```

6 个测试覆盖配置合并时保留鉴权/导出器及不改变日志 pipeline、部署参数、正常保留配置、ERROR/慢请求保留与正常丢弃、两种缓存命中的迟到行为、过大错误 Trace 及容量淘汰。生命周期通过官方接口启动内存处理器，测试使用固定 Span 和 1 秒等待；有界等待观察真实处理器输出，随后关闭测试对象。这不是性能负载测试，也不证明完整 Collector 网络链路、运行中重启或多实例路由已验证。

Java 示例的正常 Trace 现在可能被默认策略丢弃；日志和指标可存在但没有可查 Trace。验证完整示例时，操作者可显式将正常比例改为 100，再按实际数据核验，不能用不存在的 Trace 宣称应用没有请求。

## 本次验证边界

后端 86 个测试与打包、前端 40 个测试与类型检查/构建、6 个官方内存处理器/配置检查、Compose observability 静态配置通过。新增的空结果覆盖契约与界面测试先失败后修复。本票没有启动完整 Collector、Java 应用、容器或网络采集；没有性能测量、运行中重启演练、多实例路由或真实数据库验证。查询覆盖信息不作为这些未验证行为的证明。

上游依据：[固定版本 README](https://github.com/open-telemetry/opentelemetry-collector-contrib/blob/v0.165.0/processor/tailsamplingprocessor/README.md)、[配置定义](https://github.com/open-telemetry/opentelemetry-collector-contrib/blob/v0.165.0/processor/tailsamplingprocessor/config.go)。
