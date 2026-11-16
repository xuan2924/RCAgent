# HTTP 日志接入与查询

## 启动与凭证

在 `.env` 配置 `INGESTION_TOKEN`（32–1000 字符随机秘密）及独立 `CLICKHOUSE_PASSWORD`，然后由用户执行 `docker compose up -d --build`。ClickHouse 不暴露宿主机端口；初次启动运行 `deploy/clickhouse/001_logs.sql`，命名卷保存数据。既有卷升级时需由操作者应用新增 SQL；该脚本幂等建表，不会删除数据。不要通过删除卷重置迁移。

接入只接受 `Authorization: Bearer <INGESTION_TOKEN>`，管理员 Cookie 不可替代它，该 Token 也不能读取管理员页面/API。不使用 URL 传凭证。轮换时将旧 Token 放入 `INGESTION_PREVIOUS_TOKEN`，配置新 Token 并重建 backend；采集器切换完毕后移除旧值并再次重建。密钥不回显，不打印配置和请求头。对外接入必须使用 HTTPS。

## POST /api/ingest/logs

请求体是 JSON 数组；最多 500 条且总请求体不超过 **512 KiB**，应用最多同时处理 4 个接入请求，其余返回 429。消息 UTF-8 最多 16 KiB。示例仅为协议说明，不提供预设诊断结论：

```json
[{
  "eventId": "4af85741-a167-441a-b19a-0f2192978510",
  "timestamp": "2026-01-01T00:00:00.123Z",
  "service": "order-service",
  "instance": "order-1",
  "severity": "ERROR",
  "message": "connection acquisition timeout",
  "traceId": "0123456789abcdef0123456789abcdef",
  "spanId": "0123456789abcdef"
}]
```

示例中的 timestamp 应替换为实际采集时间；30 天以前的数据会受 TTL 清理。字段：eventId 为 UUID；timestamp 为 UTC ISO-8601，存储按毫秒截断，仅接受 1970–2105 年，为 DateTime TTL 额外保留 30 天表示范围（04 审查后的修订，见 ADR 0004）；service 为 1–128 位字母/数字/点/下划线/冒号/连字符；instance 必填最多 128 字符；severity 为 TRACE/DEBUG/INFO/WARN/ERROR/FATAL；traceId/spanId 为小写 32/16 位十六进制，可为 null。缺失关联标识不补造。

成功：202 `{ "accepted": 1, "state": "KAFKA_ACCEPTED" }`。整个 HTTP 批次编码为一个 Kafka 消息并等待确认，202 不表示已经入 ClickHouse。客户端超时或 503 可能已经写入 Kafka，重试必须复用同一 eventId、服务、时间及消息；详见 ADR 0003。不支持修改已接收事件。

错误：401 凭证无效，400 字段或批次无效，413 超出字节上限，429 并发已满，503 发布未确认。对 429/503 使用退避重试，不无限并行发送。

## Kafka 与批量消费者

- 日志 Topic `rcagent.logs.v1` 两分区，组 `rcagent-logs-v1` 两条专用消费线程；与诊断组、Topic、消费工厂分离。生产者也独立：日志使用 32 MiB buffer，诊断通知使用 4 MiB buffer，均使用明确限定的 KafkaTemplate/ProducerFactory。
- 每 poll 最多 5 个 HTTP 批次（最多 2500 条）；poll timeout 500ms，立即批量写入，不为了填满批次无限等待。
- ClickHouse 写失败每 3 秒重试，不确认 offset；至少一次写入，查询使用 FINAL 对不可变身份去重。
- JSON/协议错误先写入 `rcagent.logs.v1.invalid`，Kafka 确认隔离成功后才继续；隔离消息键包含源 Topic/分区/offset。隔离失败仍不确认原批次。不将原始日志写入应用日志。
- 日志/隔离 Topic 保留 7 天；ClickHouse TTL 30 天（过期数据异步合并删除）。eventId 不是单独的全局唯一键，同一 ID 改变服务/发生时间属于不同存储身份。
- ClickHouse 原生 HTTP：2 秒连接、8 秒读取超时，查询最多执行 5 秒，最大结果 4 MiB，客户端读取硬上限 8 MiB；读/写分别使用独立的 4/2 并发预算，查询饱和不占用消费者写入预算。SQL 与 JSONEachRow 发送显式 UTF-8 字节，保留中文与 emoji。错误正文不是成功插入，解析失败不是空查询。

## GET /api/logs

需要管理员会话，不接受接入 Token。参数：service、start、end 必填；instance、keyword、traceId 可选；limit 默认 100、范围 1–200，offset 默认 0、最多 10000。时间使用毫秒精度 UTC ISO-8601，左闭右开、最长 24 小时；关键字做不区分大小写的包含匹配，非 SQL/正则。

响应 `{rows,hasMore,nextOffset,state}`；state 为 READY 或 NO_DATA。rows 为空是已执行查询但未找到数据，不是“故障恢复”；数据可能还在 Kafka。就绪等待策略由 11 补充。达到 offset 上限仍有更多数据时 hasMore=true、nextOffset=null，需缩小窗口。分页不是数据库快照，异步迟到数据可能改变页边界。

前端“日志查询”支持服务、实例、时间与关键字筛选、分页及失败重试；无 Trace ID 明确标记未关联。查询使用受控 SQL 与 ClickHouse 原生类型化参数，不拼接用户 SQL。

## 验证边界与资源

单元测试验证凭证隔离、请求大小、日志校验、消息确认/隔离失败、存储错误传播、参数绑定及界面正常/空/失败分支。真实 ClickHouse JSONEachRow、FINAL/TTL、Kafka 重平衡和部署启动尚未执行，不以替身测试代替。未开展负载或故障演练；只清理本次 target/dist/临时审查文件，不动开发数据卷。

## Redis HTTP入口预算（三信号共用规则）

日志、指标、Span各有一个固定Key，身份为已认证的部署级采集凭证（当前/previous共享），
不使用请求提供的service/IP/Token创建Key。每个信号从第一条请求开始计时，默认60秒120请求，
单位是HTTP批次而非事件数；非法JSON及后续Kafka失败也消耗已领取预算，不退款。
固定窗口边界最多允许相邻两窗突发，仍受既有512KiB、4并发及Kafka容量保护。
Redis Lua一次执行GET/比较/INCR/首次PEXPIRE，达到预算不继续增值；三个Key各自TTL等于窗口。
`INGESTION_LIMIT_WINDOW_SECONDS` 1–3600，`INGESTION_LIMIT_REQUESTS` 1–100000。

超限返回429 `INGESTION_RATE_LIMITED`，Retry-After为完整窗口秒数（保守退避）；
Redis超时/不可用/异常结果返回503 `INGESTION_COORDINATION_UNAVAILABLE`，不写Kafka。
未认证返回401且不访问Redis；本地忙碌仍为429 `INGESTION_BUSY`。
Redis恢复或Key到期后重新接纳。Redis重启清空短期预算，不能充当持久化事实源。
此门禁仅HTTP，既有Kafka和OTLP消费确认/重试规则不变，202仍仅表示Kafka确认。

客户端使用Spring Data Redis/Lettuce（Boot依赖管理），连接/命令各1秒超时。
真实Lua并发与TTL验证由第16票在独立授权环境完成；离线替身只证明适配器调用协议及HTTP语义。
