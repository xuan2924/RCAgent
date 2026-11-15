# 订单连接池场景 Mock 源

## 边界

`mock/` 是独立 Java 21 数据源，不是业务服务、诊断器或真实故障注入器。所有请求、持续时间、日志、连接池数值均为**合成观测**；没有执行真实订单、数据库连接操作或修复命令。服务使用 `mock-gateway` / `mock-orders`，日志与 Span 包含 `rcagent.source=mock`，指标含 `source=mock`。这些标记不能被当成真实环境验证证据。

使用官方 protobuf 模型，经认证的 `POST /v1/logs`、`/v1/metrics`、`/v1/traces` 进入 Collector；沿用 [OTLP 投影](otel-ingestion.md)、Kafka 消费、ClickHouse 存储、查询及 Trace 重建。指标另经 Collector → Prometheus，两个存储并非原子同步。没有预置分析答案或直接写数据库。连接获取超时并不预先断言“连接泄漏”。

## 用户启动与停止

以下命令仅供用户操作，本次实现没有执行启动或完整演练：

1. 按 [运行说明](running.md) 配置 `.env`，尤其是后台凭证、`INGESTION_TOKEN` 和独立的 `MOCK_CONTROL_TOKEN`。两种 Token 必须不同、长度 32–1000 且符合 Bearer 字符集；不要使用示例占位值。
2. `docker compose --profile mock up -d --build`。`mock` 自动包含 Collector 和 Prometheus，核心服务默认包含；不必额外开启 `observability`。
3. 控制端口默认仅映射宿主 `127.0.0.1:8091`。核心页面沿用既有端口；Prometheus 默认宿主 `127.0.0.1:9090`。远端访问须自行配置 TLS 与访问控制，不要公开裸 HTTP 凭证接口。
4. 只停止本模拟源：`docker compose --profile mock stop mock-source`。不要以删除开发卷方式清理或恢复阶段。

`depends_on: service_started` 不等于 Collector 已就绪。首次启动或短时采集故障可能出现不确定发送状态。既有 ClickHouse 卷仍需按运行说明应用迁移；此 profile 不自动修补历史表结构。

## 模拟阶段与观测

启动默认 `NORMAL`；`POOL_TIMEOUT` 仅切换后续新生成的数据，不对外部服务施加负载或故障。

| 观测 | NORMAL | POOL_TIMEOUT |
| --- | --- | --- |
| 网关日志/状态 | 合成 HTTP 200、INFO | 合成 HTTP 504、ERROR |
| 订单日志 | 从 mock-main 获取连接 | 连接获取等待 2500ms 后超时 |
| 网关 / 订单 Span 耗时 | 80 / 60ms | 2700 / 2680ms |
| 连接获取内部 Span | 5ms / OK | 2500ms / ERROR |
| 连接池 used / idle / max | 6 / 14 / 20 | 20 / 0 / 20 |
| 等待请求 Gauge | 0 | 12 |

每个新观测帧有一个非零 Trace ID、三个不同 Span ID，父关系为网关 → 订单 → 连接获取。网关日志关联网关 Span，订单日志关联连接获取 Span；内部连接获取不是伪造的数据库服务调用。Span 以生成时间为结束锚点，时间区间与持续时间均为合成值，而非测量真实操作。日志时间落在对应 Span 中，指标时间为生成时间。阶段标记描述生成配置，不声称该历史时间区间实际运行过业务。

指标包括：

- `http.server.request.count`、`log.error.count`：累计 COUNTER，仅统计本生成器合成请求/错误；切换阶段不清零。
- `http.server.request.duration`：累计显式直方图，单位秒，边界 `0.1, 1, 3`，按现有投影生成 count/bucket/sum。
- `db.client.connection.count`：Gauge，`state=used/idle`；`db.client.connection.max`、`db.client.connection.pending_requests`：Gauge，仅订单服务。
- `mock.scenario.revision`：Gauge，标识该帧所用的阶段版本，不是诊断结论。

实例名包含源 epoch；重启产生新指标序列，避免把重置的累计计数拼接到旧序列。Prometheus 名称转换与 ClickHouse 序列身份遵循 OTLP 文档，不要直接假设两个查询语言使用相同名称。恢复阶段的累计错误计数不会立即变成零，应比较后续增量/窗口观测，不能据原值仍大于零断言持续报错。

## 控制 API

所有 `/api/mock/**` 请求均需独立 `Authorization: Bearer <MOCK_CONTROL_TOKEN>`。采集 Token 不具备控制权限。无 Cookie 会话、不支持任意命令、任意目标主机或任意故障脚本。

- `GET /api/mock/state`：`epoch`、`revision`、`phase`、`changedAt`（UTC Instant）。
- `POST /api/mock/phase`：JSON，必须有固定 `Content-Length`，正文不超过 4096 字节。
- `GET /api/mock/delivery`：最近发送状态、`frameId`、生成所用 `sourceState`、`generatedAt`、尝试次数和逐信号结果。初始 `IDLE` 或失败并不代表数据就绪。

切换请求示例（标识与版本必须取自当前状态，动作 ID 使用新的 UUID）：

```json
{
  "requestId": "<new UUID>",
  "expectedEpoch": "<epoch from GET state>",
  "expectedRevision": 0,
  "phase": "POOL_TIMEOUT"
}
```

回到正常输出时使用 `phase: "NORMAL"`，仍须读取当前实例/版本并使用新动作 ID。回执含 `requestId`、`appliedState`、`currentState`、`changed`、`replayed`：原动作是否改变阶段与当前阶段明确分开。重复相同动作返回原回执，不覆盖较新的阶段；重用动作 ID 却改变参数、实例过期或版本不匹配返回 409。非法或缺失参数为 400，认证失败为 401，未知正文长度为 411，超限为 413。

回执缓存最多 128 个动作；已改变阶段的旧动作在缓存淘汰后仍受版本护栏保护。无变化的同阶段命令不递增版本。源状态不持久化；重启或轮换控制 Token 后须重新读取 epoch，旧操作不得当成可安全自动重放。控制 Token 通过环境注入，轮换需由用户更新环境并重建该源；不支持双控制 Token 过渡。

读取状态的 Bash 示例通过 curl 配置标准输入传递凭证，避免 Token 出现在进程参数中；不要启用 shell 跟踪或 curl verbose：

```bash
# MOCK_CONTROL_TOKEN 应由外部秘密环境提供；这里不打印或记录它。
printf 'header = "Authorization: Bearer %s"\n' "$MOCK_CONTROL_TOKEN" |
  curl --config - --fail-with-body http://127.0.0.1:8091/api/mock/state
```

该接口是用户持有源凭证后的受控配置入口，不替代诊断任务的管理员审批、审计与模拟恢复校验。后续预定义模拟动作必须在后端审批后调用它；仅收到阶段回执不能填写“模拟恢复成功”。

## 发送与资源语义

- 默认固定延迟 1000ms（范围 1000–60000），每轮三个信号串行发送；这是最小间隔，不承诺每秒固定吞吐，慢采集端会降低生成频率。
- 只有一个不可变待发帧，没有无界积压。仅不确定的信号重试，已接受或明确拒绝/部分拒绝的信号不重试；重试保留相同标识、时间和累计值。
- 默认每帧最多 3 轮（范围 1–5）。耗尽后状态为 `EXHAUSTED` / `NOT_FULLY_CONFIRMED`，**不代表确定丢失，也不代表已存储**；随后允许生成下一帧。对含警告但拒绝数为零的响应保留 `ACCEPTED_WITH_WARNING`。
- 阶段切换不取消正在发送的旧帧，已有队列也可能继续到达旧阶段数据；查询恢复需注意 epoch、版本、生成时间与后续观察窗口。
- HTTP 连接超时 2s、读取空闲超时 3s，禁止重定向，单请求最多 500000 字节、读取响应最多 65536 字节。这里不是整次传输的硬截止时限。
- `COLLECTOR_ACCEPTED` 只表示各信号收到有效 OTLP 接受响应，不表示 Kafka 确认、ClickHouse 可查询、Prometheus 已抓取或恢复验证成功。响应协议异常、超时、部分拒绝和未知内部发送错误都有显式结果；生成失败为 `GENERATION_FAILED`。
- 容器 384MiB / 0.5 CPU，单调度线程；控制 HTTP 最大 8 工作线程、16 连接、8 等待连接。停止进程不持久化待发帧或历史回执。
- Trace 继续受到 [尾部采样](tail-sampling.md) 的等待、丢弃、容量和正常保留比例影响；正常 Trace 可能没有留下，不能用采样后计数推断请求总量。

可配置环境项：`MOCK_COLLECTOR_URL`（独立启动默认 `http://localhost:4318/`，Compose 固定容器内 Collector）、`INGESTION_TOKEN`、`MOCK_CONTROL_TOKEN`、`MOCK_INTERVAL_MILLIS`、`MOCK_MAX_ATTEMPTS`、`MOCK_CONTROL_PORT`（宿主映射）。独立运行另支持 `MOCK_ENABLED=false` 禁止自动发送；控制读取仍可用，此时可能一直 `IDLE`。配置与错误不回显凭证。

## 检查与未验证项

`mvn -f mock/pom.xml test` 使用固定时钟、可控标识、发送替身、假的 HTTP 连接与 MockMvc；MockMvc 没有监听端口，发送循环被替换且自动发送关闭。`mvn -f mock/pom.xml -DskipTests package` 仅打包；Compose `config --quiet` 仅静态解析。

这些检查不证明真实 Collector/Kafka/ClickHouse/Prometheus 已接收数据，不证明真实连接池故障、告警、分析、完整模拟修复或浏览器展示效果。上述接入及闭环均由用户另行验收。
