# Phase 3：告警风暴链路修复与服务别名/域元数据收口

> **目标**：修掉告警链路中“合并告警只写不读、忽略 Prometheus 严重级别、Webhook 并发=2、N+1 别名查询、全局准入锁争用”等直接影响高并发面试拷问的硬伤；并将 `domain`/`service_alias` 诚实收口为轻量 CMDB 资产分组元数据（不做重型多租户 RBAC）。
> **前置条件**：Phase 2 已全绿提交。执行过程严格遵循 [README.md](README.md) 的工程纪律。

---

## 一、必读现有文件

- 告警主链路：`backend/src/main/java/io/rcagent/alert/AlertIngestion.java`、`backend/src/main/java/io/rcagent/alert/AlertPlanner.java`、`backend/src/main/java/io/rcagent/alert/AlertNormalizer.java`、`backend/src/main/java/io/rcagent/alert/AlertSecurity.java`、`backend/src/main/java/io/rcagent/alert/AlertContextQueries.java`、`backend/src/main/java/io/rcagent/alert/AlertQueryController.java`、`backend/src/main/java/io/rcagent/alert/GenericWebhookAdapter.java`、`backend/src/main/java/io/rcagent/alert/MyBatisAlertStore.java`、`backend/src/main/java/io/rcagent/alert/AlertProperties.java`
- SQL 与规则：`backend/src/main/resources/mappers/AlertMapper.xml`、`backend/src/main/resources/mappers/AlertReadMapper.xml`、`deploy/prometheus/alerts.yml`
- 别名与域：`backend/src/main/java/io/rcagent/alias/ServiceAliasService.java`、`backend/src/main/java/io/rcagent/alias/DomainService.java`、`backend/src/main/resources/mappers/AliasMapper.xml`、`backend/src/main/resources/mappers/DomainMapper.xml`、`backend/src/main/java/io/rcagent/telemetry/signals/TopologyController.java`、`backend/src/main/java/io/rcagent/telemetry/signals/CorrelationController.java`
- 现有测试：`backend/src/test/java/io/rcagent/alert/AlertStormMergeIT.java`、`backend/src/test/java/io/rcagent/alert/AlertPlannerTest.java`、`backend/src/test/java/io/rcagent/alias/ServiceAliasConcurrencyIT.java`

---

## 二、问题清单与目标设计

### 1. [BUG] 修复 `task_alert_context`“只写不读”：让风暴合并告警真正进入 Agent 与前端上下文
- **当前缺陷**：
  - `AlertPlanner.link()` 在冷却期内将新到达的风暴告警以 `LINK_EXISTING` 写入 `task_alert_context` 表，刻意不改写 `diagnosis_task.input_snapshot`（以保护初始快照不可变摘要）。
  - 但 `AlertMapper.xml` 的 `taskContext` 查询只读 `diagnosis_task.input_snapshot::jsonb->'events'`，整个代码库没有任何 `SELECT` 读过 `task_alert_context`！导致冷却合并进来的风暴告警在 Agent 和 UI 上完全隐身。
- **目标设计**：
  - 保留 `diagnosis_task.input_snapshot` 的不可变语义（用于审计与幂等摘要）。
  - 扩展 `AlertMapper.xml`（`taskContext` 查询）与 `AlertContextQueries.forTask()`：联合返回 `input_snapshot` 中的触发告警 **以及** `task_alert_context` 中关联的新增风暴事件（按 `event_id` 去重，并标记 `disposition`：`TRIGGER` vs `MERGED_IN_COOLDOWN`）。
  - 在 `AlertStormMergeIT` 中新增端到端断言：冷却期内第 2、3 批风暴告警合并到已存在任务后，调用 `AlertContextQueries.forTask(taskId)` 能读到全部合并事件及其最新摘要。

### 2. [BUG] 修复 Prometheus `labels.severity` 被忽略的问题
- **当前缺陷**：
  - `AlertPlanner.rank()` 仅读取 `annotations.priority`（`P0`/`P1`/`P3`），完全无视 Prometheus 事实标准 `labels.severity`。连仓库自己的 `deploy/prometheus/alerts.yml` 也只写了 `severity: warning/critical`，导致 100% 的 Prometheus 告警全都落到默认 P2（优先级 3）。
- **目标设计**：
  - `AlertPlanner.rank()` 优先级解析顺序调整为：
    1. 显式 `annotations.priority`（`P0`/`P1`/`P2`/`P3`/`P4`）优先；
    2. 回落标准 `labels.severity`（不区分大小写：`critical`/`fatal`/`sev1` → `1`，`error`/`high`/`sev2` → `2`，`warning`/`warn`/`sev3` → `3`，`info`/`low`/`sev4` → `4`）；
    3. 均未命中则默认 `3`。
  - 同时修正 `AlertPlanner` 中对 `/api/alerts/webhook/generic` 硬编码 `"Alertmanager firing:"` 与 `"system:alertmanager:"` 的归因标签，按 `AlertSourceAdapter` 真实来源名（`alertmanager` / `generic`）生成摘要与创建者标识。

### 3. [ARCH] 消除告警风暴吞吐瓶颈（并发上限、N+1 别名查询、全局准入锁）
- **当前缺陷**：
  1. `AlertSecurity` 将 Webhook 并发信号量硬编码为 `2`，第 3 个并发告警推送直接返回 `429 ALERT_BUSY`。
  2. `AlertNormalizer` 在单次 Webhook（最多 50 条告警）的循环里逐条调 `aliases.resolve(name, null)`，发最多 50 次串行 PostgreSQL 查询。
  3. `MyBatisAlertStore` 的 Tx2 获取全集群 `pg_advisory_xact_lock(hashtext('diagnosis_admission'))`，把全公司所有告警建单与手动提交全部串行化。
  4. `GenericWebhookAdapter` 把 `groupLabels` 写死为空 Map 且 `groupKey = "generic"`，导致同服务的完全不相关通用告警（如 `DiskFull` 与 `OOMKill`）被压进同一个 `alert_group` 互相静默 5 分钟。
  5. `AlertNormalizer` 只认 `service_name` 和 `service`，遇到 K8s Prometheus 同时带 `service`（K8s Service）和 `service_name` 且不同，或只有 `app`/`deployment` 标签时，直接返回 `NO_SERVICE` 丢弃建单。
- **目标设计**：
  - **可配置 Webhook 并发**：通过 `AlertProperties` 暴露 `maxConcurrentWebhooks`（默认 `16`，不再写死 `2`）。
  - **Caffeine 缓存 + 批量别名解析**：在 `ServiceAliasService` 内建短 TTL Caffeine 缓存（如 30s，变更/删除时显式驱逐当前节点，支持按需刷新），并新增批量解析方法 `resolveAll(Collection<String>, String sourceSystem)`，将单批 50 条告警的 DB 查询从 50 次降为 0～1 次。
  - **消除全集群准入锁争用**：将 `diagnosis_admission` 全局咨询锁改为**无锁原子计数检查或按 `source_type` 分片锁**（`hashtext('diagnosis_admission:' || sourceType)`），避免告警风暴阻塞人工手动发起紧急排障任务（`MANUAL` 与 `ALERT` 配额本来就是独立的 `manualMaxOpen` / `alertMaxOpen`！）。
  - **通用 Webhook 分组与 K8s 服务标签回退**：
    - `GenericWebhookAdapter` 至少将 `alertname`（及自定义 `groupKey` 若存在）纳入分组键，防止同服务不同故障互相误合并。
    - `AlertNormalizer` 服务名提取按明确优先级：`service_name` → `service` → `app` → `deployment`（当 `service_name` 明确存在时不因 K8s `service` 标签并存而报错丢弃，冲突行为可记录标注而非直接 `NO_SERVICE`）。
  - 补充数据库索引（Flyway 迁移）：为 `alert_record` 增加 `(service, created_at DESC, id DESC)` 索引，并在 `AlertQueryController.list()` 中支持通过 `ServiceAliasService` 解析别名筛选。

### 4. [ARCH] `domain` 与 `service_alias` 轻量化收口（去掉伪隔离，补齐一致性）
- **定位对齐**（按用户策略：不做重型多租户 RBAC，能用且不留漏洞即可）：
  - 明确将 `domain` 与 `service_alias` 定位为 **CMDB 业务域分组与多源服务名归一化目录**，而非安全多租户隔离墙。
  - **修复现有明显缺陷**：
    1. 数据库迁移将 `service_alias` 主键由全局单一 `alias` 调整为复合键 `(source_system, domain_id, alias)`（或 `(source_system, alias)` 视业务域全局唯一与否；推荐 `(source_system, domain_id, alias)` 并在未指定 `domain` 时按 `source_system` 唯一匹配、多域冲突时显式提示 `AMBIGUOUS_ALIAS`），解决不同业务域不能共存 `gateway`/`api` 别名的问题；同时在解析时真正使用 `source_system`。
    2. 补齐 `TopologyController`、`CorrelationController` 与 `AlertQueryController` 的 `ServiceAliasService.resolve()` 调用，消除全站各接口别名解析不一致的毛病。
    3. `DomainService` / `ServiceAliasService` 的并发写入改为依赖数据库唯一约束/外键约束捕获 `DataIntegrityViolationException` 映射为清晰的 `409`/`400` 业务错误，消灭 check-then-insert TOCTOU 竞态与未捕获 500；列表查询增加合理分页上限。

---

## 三、推荐垂直切片顺序（逐片红→绿）

1. **Slice 1（合并告警可见性 Bug）**：在 `AlertStormMergeIT` 中先写红灯断言验证 `AlertContextQueries.forTask()` 漏掉冷却期合并告警 → 改造 `AlertMapper.xml` 联合读取 `task_alert_context` → 变绿。
2. **Slice 2（Severity 优先级 + 通用 Webhook 分组与来源修正）**：先写红灯单测覆盖 Prometheus `severity: critical/warning`、通用 Webhook 不同 `alertname` 不误合并、K8s `service_name + service` 共存不丢单 → 修复 `AlertPlanner` / `GenericWebhookAdapter` / `AlertNormalizer`。
3. **Slice 3（风暴吞吐优化）**：`AlertProperties` 放开并发上限、`ServiceAliasService` 加 Caffeine 缓存、拆开 `MANUAL` 与 `ALERT` 准入锁（验证告警洪峰时不阻塞手动建单）、新增 `alert_record` 索引。
4. **Slice 4（别名与域收口）**：调整 `service_alias` 复合键迁移、统一 `TopologyController`/`CorrelationController`/`AlertQueryController` 别名解析、修复 `DomainService` 竞态异常处理；同步 OpenAPI 契约与前端类型。

---

## 四、验收标准（Completion Criteria — 全部勾选方可进入 Phase 4）

- [x] `AlertStormMergeIT` 验证风暴冷却期内合并的告警能通过 `AlertContextQueries.forTask()` 被 Agent 与前端读取，同时 `diagnosis_task.input_snapshot` 保持不可变。
- [x] Prometheus `labels.severity=critical/warning/info` 正确映射任务优先级，且 `annotations.priority` 可覆盖之；通用 Webhook 不同 `alertname` 不再错误归入同一 `alert_group`。
- [x] `AlertSecurity` Webhook 并发可通过配置调整（默认 ≥ 16）；单批 50 条告警不再产生 50 次串行别名 DB 查询；`ALERT` 准入洪峰不阻塞 `MANUAL` 任务提交。
- [x] `TopologyController`、`CorrelationController`、`AlertQueryController` 均已统一接入别名解析；不同 `domain`/`source_system` 允许存在同名 `alias`；并发创建/删除域不再漏出 500。
- [x] `OpenApiContractTest`、`ArchitectureTest`、`scripts/guard.sh` 及完整 `scripts/verify.sh` 全绿；完成双轴自审并按中文格式提交。
