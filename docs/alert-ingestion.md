# 告警归档与任务关联

## 凭证与接收范围

`POST /api/alerts/webhook` 接收 Alertmanager webhook **v4** JSON。只接受独立 `Authorization: Bearer <token>`，不接受管理员 Cookie 或遥测 Token；无会话、无 CSRF。读取告警仍需管理员会话，Bearer 不能读取归档。使用同源后端入口，对外连接必须配置 TLS。

| 环境变量 | 默认 / 约束 |
| --- | --- |
| `ALERT_WEBHOOK_TOKEN` | 空则关闭接入；32–1000 位允许的 Bearer 字符 |
| `ALERT_WEBHOOK_PREVIOUS_TOKEN` | 可选旧凭证；必须同时有当前凭证 |
| `ALERT_SOURCE_ID` | `primary`；1–64 位字母、数字、`.`、`_`、`:`、`-` |
| `ALERT_COOLDOWN_SECONDS` | 300；0–86400 秒 |
| `ALERT_WINDOW_SECONDS` | 900；60–86400 秒 |

新旧告警凭证均不得与新旧遥测凭证相同；配置启动时检查。运维还应为 Mock 控制使用不同凭证。轮换时先配置新当前值及旧 previous 值，更新发送端，再清空 previous；不在日志、命令参数、URL 或文档中记录真实值。配置来源是一个逻辑 Alertmanager 来源，可包括其 HA 副本；不能把互不信任的来源合用一个身份。改变来源会改变告警身份；改变分组标签会改变冷却范围，不能把配置变更当作无影响的凭证轮换。

接入预算：请求体 **256 KiB**，并发 **2**，每批 **1–50** 条告警；超出不部分接受。先鉴权及并发准入，再有界读取请求体，最后交给 JSON 映射。分组标签与逐条标签各最多32项，注释最多16项；键128字符，标签值512字符、注释值2048字符；分组标签必须与每条告警对应标签一致。标签和注释按字符串规范化，键不可空，拒绝 NUL、非法代理字符及null值（允许空字符串值，缺省集合按空集合处理）；接收方128字符、外部 groupKey4096字符。没有告警的空批次拒绝，不能当作全量恢复信号。

发送端可参考以下 receiver（仅供用户配置，Agent没有自动执行此配置；仓库默认规则/部署见 [规则与数据就绪说明](alert-rules-readiness.md)）：

```yaml
receivers:
  - name: rcagent
    webhook_configs:
      - url: http://backend:8080/api/alerts/webhook
        send_resolved: true
        max_alerts: 50
        timeout: 20s
        http_config:
          authorization:
            type: Bearer
            credentials_file: /run/secrets/alert_webhook_token
```

`max_alerts` 不控制单条注释或总字节，发送方仍须遵守接收上限。被截断的成员不会被猜测为已恢复；接入预算和数据库超时也不是整个 HTTP 请求的硬截止时间。

## 事件语义与时间

- 告警 ID：配置来源 + 按键排序的**完整标签**的 SHA-256。
- 事件 ID：告警身份 + `startsAt` + 逐条 `status` + resolved 的 `endsAt` + 规范化注释。忽略外部 fingerprint 与不断延后的 firing `endsAt`；标签/注释顺序不影响身份。
- 诊断分组：来源 + 分组标签 + 有效服务；外部 `groupKey` 只是元数据，不能取代业务分组。
- 目标服务支持 `service_name`、`service`。存在的服务标签必须有效且彼此一致；无服务、格式无效或矛盾时只归档，不捏造目标。
- `status` 逐条采用 `firing/resolved`，不以顶层组状态代替。firing 的未来过期时间不是恢复证据，内部规范化为 `endsAt=null`；resolved 必须有不早于发生时间的结束时间。
- 来源时间范围为 `[1970-01-01, 2106-01-01)`，支持 ISO-8601 偏移并归一为 UTC。发生/恢复时间在数据库以 **Unix 纳秒 BIGINT** 保存，由专用 MyBatis TypeHandler 映射为 `Instant`，API仍返回ISO字符串；不能经过 PostgreSQL 微秒时间戳舍入而改变发生周期身份。接收/归档/冷却时钟使用数据库 `timestamptz`（微秒精度），与来源时间分开。
- 同一发生时间上 resolved 优先于迟到 firing，恢复时间不能倒退；旧发生周期仅归档，新发生时间才开启新周期。不根据批次缺项、截断、空数据或接收顺序推断服务恢复。

同一批先折叠最终生命周期，再判断建任务；批内已收到对应恢复时，不为其较早 firing 新建调查。

## 幂等、冷却与并发

语义事件重复投递更新计数及最大报告截断数，不因冷却结束再次建任务。当前周期存在新 firing 事件时：

1. 分组指向未终结任务，或同一告警已关联未终结任务：追加 `(task_id,event_id)` 引用；不扩大原任务窗口。
2. 无未终结任务且处于分组冷却：只归档，保留关联记录。
3. 冷却结束：为该业务分组新建一个任务及现有 Outbox 记录。

`COMPLETED/FAILED/CANCELLED` 为终态；待审批与需人工处理仍是未终结调查。恢复/旧周期事件可追加到仍未终结的调查，但不触发新任务，也不改变任务状态。上下文保存关联时生命周期处置，不把追加引用冒充因果证据。原告警发生时间保留，自动任务默认查询**受理时间前900秒**；这个窗口不是整个异常历史。仍需重诊时使用手动任务入口，不修改幂等身份来“重放”。

PostgreSQL 独立护栏行串行化告警决策，候选任务按ID顺序 `FOR UPDATE` 后读取执行状态；锁等待2秒，事务10秒。快照查询、任务/Outbox、分组、告警、事件及上下文都使用批量 MyBatis，同一短事务提交，没有事务内远端调用。护栏不序列化日志、指标或 Trace 采集。此设计有意限制 V0 告警控制流吞吐，不宣称无限并发。

## 接收响应与失败

成功提交后返回 **202**：

```json
{
  "confirmation": "POSTGRES_COMMITTED",
  "received": 1,
  "duplicateEvents": 0,
  "createdTasks": 1,
  "items": [{
    "eventId": "<事件ID>", "alertId": "<告警ID>", "groupId": "<业务分组ID>",
    "action": "CREATE", "disposition": "CURRENT", "taskId": "<任务UUID>"
  }]
}
```

以上身份字段为占位符。`items` 对每个批内不同事件返回一项，`taskId` 可为空；动作区分 `CREATE/LINK_EXISTING/COOLDOWN/DUPLICATE/ARCHIVE_ONLY/NO_SERVICE`，处置区分 `CURRENT/OLDER_OCCURRENCE/RESOLVED_DOMINATES/OLDER_RESOLUTION`。`received` 是原批次条数，`duplicateEvents` 包括批内重复和已归档事件。

202 只证明 PostgreSQL 归档及必要任务/Outbox 的提交，不证明 Kafka 已投递、任务已执行、观测已就绪或诊断已完成。任务12模型运行时接通前，执行器仍明确返回 `DIAGNOSTICS_NOT_CONFIGURED`，不生成预设结论。

错误使用 `{code,message}`。凭证失败401；体积超限413；并发预算占满429；不合法协议/字段400（`INVALID_ALERT_WEBHOOK` 或通用 `INVALID_REQUEST`）。数据库故障、锁超时、提交结果不确定返回503 `ALERT_ARCHIVE_UNAVAILABLE`，只记录事件数量及异常类型。调用方可以按同一通知重试；不能凭连接断开或503推断事务一定未提交。

## 管理员查询

- `GET /api/alerts?service=orders&status=FIRING&limit=20&before=<alertId>`：状态为 `FIRING/RESOLVED`，服务可省略；limit默认20、最大100。按首次归档 `(created_at,id)` 倒序，不按最后接收时间重新排序。
- `GET /api/alerts/{id}`：`{alert,labels}`。摘要包括告警状态、服务、来源、发生/恢复/接收时间、可空的 `taskId/taskStatus`；告警状态与任务状态独立。
- `GET /api/alerts/{id}/events?limit=10&before=<eventId>`：limit默认/最大10，按 `(first_received_at,id)` 倒序。返回完整注释、首次分组/接收方、受理时间、投递计数及报告过的最大 `truncatedAlerts`。

分页统一返回 `{items,hasMore,nextCursor}`；没有下一页时游标为null。游标必须是既有64位小写十六进制ID，通知游标还必须属于当前告警。未知告警404；参数错误400。成功空页是没有匹配归档，不等于服务正常；读取错误不能替代为空页。多个查询不承诺同一数据库快照。

事件是语义去重记录，不是原始 HTTP 投递日志：同事件的首次分组/接收方不覆盖，`deliveries` 每次成功归档且包含该事件的请求递增一次，`truncatedAlerts` 取最大报告值。计数不包含拒绝或未到达的请求，0省略也不证明完整覆盖。事件与任务上下文目前不自动清理，容量需监控；后续保留策略必须一起考虑引用完整性，不能直接删表或卷。

前端 `/alerts` 使用现有组件、Token 和 Vue Query，5秒刷新，并列显示通知状态与关联诊断；支持筛选、分页、完整名称/标识展开与通知历史。长文本按纯文本处理，不把注释当HTML。加载、错误、无匹配、缺失服务/任务及截断分别呈现。

## 验证边界与依据

当前检查覆盖归一化、纳秒编解码、生命周期、整批计划、重复/冷却/恢复、独立鉴权、业务串行化替身、MyBatis JDBC绑定/构造映射以及前端状态。没有启动 PostgreSQL、Alertmanager、Kafka 或浏览器服务；没有实际并发事务、迁移执行、网络重试、视觉截图或完整告警诊断闭环验收。替身不证明真实数据库隔离或吞吐。

协议：[webhook v4](https://prometheus.io/docs/alerting/latest/configuration/#webhook_config)、[通知时间字段](https://prometheus.io/docs/alerting/latest/notifications/)。精度：[PostgreSQL17 时间类型](https://www.postgresql.org/docs/17/datatype-datetime.html)、[整数范围](https://www.postgresql.org/docs/17/datatype-numeric.html)。决策见 ADR0010。
