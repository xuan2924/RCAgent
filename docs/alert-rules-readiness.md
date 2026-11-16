# 默认告警规则与数据就绪

## 指标评估与交付路径

`observability` / `mock` 分组包含 Collector、Prometheus 和 Alertmanager。Prometheus3.16.0读取 `deploy/prometheus/alerts.yml`，Alertmanager0.35.0读取 `deploy/alertmanager/alertmanager.yml`；规则只修改配置文件，不提供规则编辑平台。

默认针对 `otel-applications` 抓取任务中具有非空 `service_name` 的 `log_error_count`：先对每条累计序列求2分钟 `rate`，再按服务求和。持续1分钟超过0.1次/秒为warning、超过0.5次/秒为critical；每15秒评估。两级规则同名 `ErrorLogRateHigh`，以severity区分。阈值是V0起点，不是所有业务的通用健康标准。

Collector采用 `UnderscoreEscapingWithoutSuffixes`，OTLP `log.error.count` 映射为 `log_error_count`，不添加 `_total`。Mock源已有配套累计ERROR日志计数；真实应用应在实际ERROR日志产生时同步记录该计数，不能拿累计值本身当作瞬时错误速率。Java Agent采集日志不自动提供这个自定义错误计数，示例程序只执行正常操作，也不保证触发告警。自定义HTTP日志/指标只进入Kafka/ClickHouse，不自动成为Prometheus样本。

没有样本、被清除的陈旧序列、静默或未满足持续时间均可能导致没有通知；无告警、Prometheus resolved、计数不再增长均不能单独证明服务已验证恢复。规则注释只描述计数阈值，不预设连接池或其他根因。

## Alertmanager管理与安全

- 按 `service_name/alertname` 分组；等待15秒聚合，分组间隔1分钟，重复通知间隔15分钟；发送resolved。
- 同服务、同告警名的critical抑制warning；要求服务与告警名均非空，避免“都缺失即相等”造成跨服务抑制。
- Webhook单批最多50条、超时20秒、禁止重定向；消息总字节仍受后端256KiB约束，不能仅靠max_alerts保证不超限。
- `ALERT_WEBHOOK_TOKEN` 由外部环境/`.env`配置，同时提供给backend接收端及Compose环境秘密 `alert_webhook_token`。Alertmanager只读取 `/run/secrets/alert_webhook_token`，YAML不写凭证。使用支持environment secrets的Docker Compose，不是`docker stack deploy`。
- Alertmanager不映射宿主端口；只连接internal告警网络，成员为backend、Prometheus和Alertmanager。运维通过Docker权限进入该容器管理，不另开无认证公网管理端口。核心业务网络与告警网络分开；此配置尚未做真实网络隔离验收。
- `alertmanager-data`卷保存静默和通知去重信息，通知数据保留120小时；单实例禁用集群监听，256MiB/0.25CPU，Go软内存预算180MiB。持久卷不是无限容量承诺，需监控空间。

用户需要维护静默时，可使用容器内官方工具（以下操作不由Agent自动执行）：

```sh
docker compose --profile observability exec alertmanager amtool --alertmanager.url=http://localhost:9093 silence query
# 按实际维护对象设置时长、作者、说明；以工具帮助及当前标签为准。
docker compose --profile observability exec alertmanager amtool silence add --help
docker compose --profile observability exec alertmanager amtool silence expire --help
```

静默只控制通知，不能取消诊断或改变已归档告警状态；被抑制/静默的恢复通知也可能无法进入归档。调整路由/规则/凭证后由用户在维护窗口重建对应服务；不删除已有卷。Alertmanager原生通知去重与RCAgent语义事件幂等、300秒诊断冷却是不同层次。修改ALERT_SOURCE_ID或分组标签会影响身份/合并范围。

## 数据就绪接口与复用

告警通道和入库通道独立，不能以收到告警作为ClickHouse已经可读的保证。`ReadinessChecks.await` 可供诊断工具复用：调用方提供目标服务、明确时间窗口、信号集合，以及指标名/类型（请求METRICS时必须有）。复用现有LogQueries/MetricQueries/TraceQueries，每种信号只请求最多1个结果，现有Store保留超时、返回体积和读取并发限制；不会执行任意SQL。

每轮独立检查，不把不同轮的部分结果拼成某一时刻已齐全。指标零值算已观测，不按数值是否为真判断存在性。结果包含实际窗口、信号状态、尝试轮数、策略用时、来源CLICKHOUSE及 `coverage=UNKNOWN`：

| 状态 | 含义 |
| --- | --- |
| `WAITING` | 尚未满足目标，可在剩余预算内继续；每种信号仍有独立结果 |
| `OBSERVATIONS_AVAILABLE` | 本轮各目标均读到至少一个观测，不证明全量完整或目标故障记录已经到齐 |
| `INSUFFICIENT_DATA` | 轮次/重试预算耗尽，仍未满足目标；不表示无异常 |
| `QUERY_FAILED` | 最后一轮包含存储不可用/繁忙，不伪装成无数据 |

信号状态为 `OBSERVED/NOT_OBSERVED/QUERY_FAILED/NOT_CHECKED`；NOT_CHECKED表示预算内未派发，不能解释成查不到。只重试既有存储繁忙/不可用错误；参数等错误直接失败。控制回调在每个查询前后及轮间执行，等待可被中断；诊断调用方必须传递真实取消/租约校验，并对持久化进度实施租约条件更新，不得用空回调执行有租约约束的工具。

默认最多3轮、轮间1000ms、重试预算30000ms；变量分别为 `READINESS_MAXIMUM_ATTEMPTS`（1–5）、`READINESS_INTERVAL_MILLIS`（100–5000）、`READINESS_RETRY_BUDGET_MILLIS`（1000–60000）。使用单调时钟；预算到期不再派发查询/重试，正在进行的有界存储读取可能继续，不是整个HTTP传输的硬截止时限。并发检查固定2个，超出429 `READINESS_BUSY`，不建立无界队列或新调度器，也不在事务内等待。

这是可见性探测，不是完整入库水位：旧的、不相关的样本可能满足指定窗口条件。分析仍须检索对应错误/Trace/指标序列，不能以本检查成功消除缺失；Trace采样尤其不能用空结果判断无请求。后续主Agent由任务12接通，本功能不改变当前执行器的 `DIAGNOSTICS_NOT_CONFIGURED`。

## 管理员界面与HTTP

任务详情提供“观测可见性”区块；默认查询LOGS与 `log.error.count/COUNTER`，其他实际指标可由用户选择，Trace可选。

`POST /api/tasks/{uuid}/readiness` 需要管理员会话和CSRF，正文：

```json
{"signals":["LOGS","METRICS"],"metric":{"name":"log.error.count","kind":"COUNTER"}}
```

非指标检查可将metric设为null。HTTP入口仅探测该任务窗口末尾最多60秒，按毫秒向外取整，并返回实际窗口；不修改任务、领取租约或生成报告。最终可见/不足返回200；读取失败返回503 `READINESS_QUERY_FAILED`，中断503 `READINESS_INTERRUPTED`，参数400，任务不存在404。这次管理员检查的结果是临时查询状态，不是持久诊断检查点。

前端等待中不宣称服务正常；失败可手动发起新一轮有界检查，返回结果单列各信号与实际窗口。离开页面只取消浏览器请求，不能承诺后端即时停止；后端继续受自己的轮次/预算及存储限制约束。

## 检查与未验证项

官方规则/配置检查见 `checks/prometheus/README.md`。确定性查询替身覆盖迟到数据、耗尽、存储错误、预算、租约取消、分轮语义和有效零值；MockMvc验证管理员/CSRF、窗口与错误响应，组件测试覆盖等待、可见、不足、失败重试和卸载。

没有启动真实服务/容器，没有运行实际告警投递、ClickHouse迟到数据、网络隔离、浏览器视觉、性能或故障闭环验收。官方规则样本不是实际抓取数据，替身不是数据库隔离证明。

依据：[Prometheus规则单测](https://prometheus.io/docs/prometheus/latest/configuration/unit_testing_rules/)、[Alertmanager配置](https://prometheus.io/docs/alerting/latest/configuration/)、[Compose secrets](https://docs.docker.com/reference/compose-file/secrets/)。边界决策见ADR0011。
