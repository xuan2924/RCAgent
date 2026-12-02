# 告警归档与诊断关联使用独立业务身份和短事务

Alertmanager 的分组/去重不替代 RCAgent 的业务幂等。告警身份取配置来源与排序后的完整标签；事件身份进一步包含发生时间、逐条 firing/resolved 状态、恢复时间及规范化注释，不依赖外部 fingerprint、groupKey 或不断延后的 firing endsAt。相同语义事件的重复通知不再次建任务，即使冷却已过；新的语义事件才参与冷却判定，主动重诊另用手动入口。代价是相同内容的周期重发与网络重试不会被猜测成不同业务事件。

同一发生周期内 resolved 优先于迟到 firing，较旧周期只归档；无法可靠证明同一发生时间上的重新发作，不据接收顺序擅自重开。发生时间更新才能明确开启新周期。归档不根据批次缺失项推断恢复，通知截断数需保留。来源、分组标签与有效目标服务共同限定合并范围；没有有效服务或服务标签矛盾时仍归档，但不伪造目标服务。

发生/恢复时间以 Unix 纳秒 BIGINT 保存，通过仅在告警 XML 中显式使用的 MyBatis TypeHandler 映射 `Instant`；不覆盖任务的时间戳映射。PostgreSQL `timestamptz` 只有微秒精度，直接舍入会使同一周期被误判为较旧/较新，破坏恢复优先规则。受理、归档和冷却时钟继续使用微秒 `timestamptz`，与来源时间分开；支持范围内的纳秒值不超过有符号64位整数。

事务方案采用 PostgreSQL 事务级 advisory lock 与按主键升序的行锁串行化告警关联决策，并锁定候选诊断任务，再批量写入告警、事件引用、任务和现有 Outbox；复用 MyBatis，不在事务中调用远端系统。V0 告警控制流以有限吞吐换取可审计的幂等和并发语义，不串行化遥测采集。未终结调查（含待审批/人工处理）追加引用，恢复通知不修改诊断任务状态。自动诊断采用配置的近期查询窗口，原告警发生时间另存于上下文，不能把窗口范围冒充整个异常历史。

加锁顺序：事务 1（仅归档）先以 `ON CONFLICT DO NOTHING` 按主键升序预留本批缺失的 `alert_group` 行（不带任务），再按主键升序 `FOR UPDATE` 锁定 `alert_group`、`alert_record`，使同组并发批次基于同一已提交状态规划；随后按主键升序 upsert `alert_group`、`alert_record`、`alert_event`，任务字段以 `COALESCE` 保留既有关联。事务 2（建任务）先取 `diagnosis_admission` 事务级 advisory lock，再按主键升序 `FOR UPDATE` 锁定本批 `alert_group` 及其指向的诊断任务（按任务 `id` 升序），据此重判冷却：分组任务仍可接收告警上下文且创建时间距受理不足冷却时长的候选不新建任务，只把事件引用追加到该任务（`LINK_EXISTING`），不改其输入快照与优先级，也不延后 `last_task_created_at`，因此告警风暴不会自我延长冷却窗；冷却为 0 时不合并。其余候选按任务 `id` 升序插入新任务，随后按主键升序 upsert `alert_group`、`alert_record`，最后按 `(task_id, event_id)` 升序追加 `task_alert_context`。两个事务对 group、alert 行都使用同一升序，并发批次以同一全局顺序取行锁，不会交叉等待；扫描、过期与领取等其他路径锁定任务行时同样按 `id` 升序。

I5 到达方式无关性：同一组投递以重复、乱序、拆批、合批四种方式到达时，告警与事件的 `status`、发生/恢复时间、`created_at`、`last_received_at` 必须一致。`deliveries` 是实际收到的投递次数：同一组投递换序、拆批或合批后保持一致，重复投递会累加，不要求重投后不变。任务关联（`task_id`）只在重复与乱序两种情况下比较，且乱序只比较相互独立的 firing。合批与拆批的任务关联不同是本决策的直接结果：同一批里同时收到 firing 与 resolved 时只归档不建任务；拆批时先到的 firing 单独成批，会建任务，之后的恢复通知不修改该任务。同一告警的 firing 与 resolved 对调到达顺序时同理，只比较归档状态。

协议依据：[Alertmanager webhook v4](https://prometheus.io/docs/alerting/latest/configuration/#webhook_config) 与 [通知字段说明](https://prometheus.io/docs/alerting/latest/notifications/)。精度依据：[PostgreSQL17 时间类型](https://www.postgresql.org/docs/17/datatype-datetime.html) 与 [整数类型](https://www.postgresql.org/docs/17/datatype-numeric.html)。实际 PostgreSQL 并发、Alertmanager 发送和端到端运行仍需独立验收；替身与 SQL 契约检查不提供此类证明。
