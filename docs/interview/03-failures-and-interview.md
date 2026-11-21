# 03 · 故障、演进与追问

[手册入口](../interview-qa.md) · [01 系统与四条链路](01-system-and-decisions.md) · [02 边界、数据语义与实测](02-boundaries-and-evidence.md)

> 这一章把“最短的代码”“最容易讲错的边界”和“能被 diff 还原的演进故事”放在一起。
> 实现按基线 `a9ec9f9` 核对。故障桌演是控制流推演；有提交或已执行测试的，单独注明。
>
> 符号同 01：`J/` = `backend/src/main/java/io/rcagent/`，`R/` = `backend/src/main/resources/`，`F/` = `frontend/src/`，`T/` = `backend/src/test/java/io/rcagent/`。
>
> 本章结构：1 盲区扫荡 · 2 故障桌演 · 3 Git STAR · 4 反直觉清单 · 5 白板取舍 · 6 收尾。

## 1. 盲区扫荡：短代码往往是最好的追问入口

### 1.1 请求体边界：凭证、许可、读体

`J/common/BearerBodyBoundary.java:14–39#Budget/doFilterInternal` 的顺序是：

1. 校验凭证；
2. `tryAcquire` 并发许可；
3. 检查 `Content-Length`；
4. 最多读 `limit + 1` 字节，用多出的 1 字节区分“恰好满”和“超限”；
5. 包装缓冲请求，供 Jackson 再读。

`Budget` 排除 `Integer.MAX_VALUE`，防止 `limit + 1` 溢出。许可在整个下游链返回后才释放。

能说清：这是请求体与并发的边界。

不能偷换：请求体额度不是整个进程的内存上限；四个 512 KiB 请求也不包含代理、JSON 对象和生产者缓冲。

### 1.2 凭证交叉检查：不是恒定时间承诺

`J/alert/AlertSecurity.java:20–36` 在启动时交叉检查采集与告警的新旧凭证不重用。`J/common/BearerBodyBoundary.java:27–43#matches` 在请求中用布尔 `|` 同时检查当前值和旧值，而不是“当前值成功就短路”。

能说清：配置了旧凭证时，轮换期间仍可用；两类入口不会共用同一凭证。

不能偷换：这不是“整个 HTTP 认证恒定耗时”的承诺；浏览器仍走另一条认证链。

### 1.3 告警分页：页面装配与快照是两件事

`J/alert/AlertQueries.java:56–65,106–132#list/assemble` 先对本页 `taskId` 去重，再批量查任务状态。`R/mappers/AlertReadMapper.xml:36–51` 是本页与 `taskStates` 的查询。任务缺失时仍返回原告警和 ID，状态为 `null`。`T/alert/AlertQueriesTest.java:55–68` 验证了调用与缺关联语义。

能说清：不会逐行查询任务。

不能偷换：不等于所有页恰好两条 SQL，也不等于结果取自同一数据库快照。

### 1.4 工作区文件：路径检查与使用不能错位

`workspace/files.py:21–95#directory_fd/read_file/write_file` 按目录 FD 逐段打开，使用 `O_NOFOLLOW`；在同一已打开 FD 上 `fstat` 确认普通文件，再截断/读取。

能说清：防的是“检查的是 A，使用的是 B”的路径竞态。

不能偷换：不提供原子替换，也不提供崩溃回滚。

### 1.5 工作区输出：共享预算与解码后再脱敏

`J/workspace/WorkspaceOutput.java:14–39#append/snapshot`：

- stdout/stderr 共享一份字节预算；
- 恰好填满不算截断；
- 按字节帧拼接后再解码；
- 非法/不完整 UTF-8 会被替换，不静默丢弃；
- 截断状态始终显式。

`WorkspaceReadRedaction.java:14–45#sanitize` 对读取文件的 Base64 先解码 UTF-8，再脱敏；已知截断的尾部残片与非法二进制分别处理。

能说清：不是给两个字符串各限长，也不是直接对 Base64 文本做脱敏。

测试：`T/workspace/WorkspaceOutputTest.java:10–52`、`WorkspaceReadRedactionTest.java:13–62`。

### 1.6 工作区就绪：容器 running 不等于材料就绪

`workspace/seed.py:14–47#seed/main` 排他创建材料、核对大小，全部写完才打印 `READY`。`J/workspace/WorkspaceSandbox.java:444–492#ensure` 先 attach 再 start，等 latch 后复核卷，才记 `READY`。

能说清：这是工作区内部协议。

不能偷换：容器 running 不证明材料就绪；这不代表生产 Agent 默认能调用工作区。

### 1.7 会话清理：候选上限与巡检进度

`R/mappers/WorkspaceSessionMapper.xml:28–39#expired/checked` 最多取 100 个候选，按检查时间轮转，再批查 owner。`J/workspace/WorkspaceStore.java:226–254#expired` 连不需要清理的候选也推进检查时间，防止活跃会话一直挡在孤儿前面。

能说清：`cleanup_attempted_at` 同时承担巡检进度。

不能偷换：它不只是“发生过清理失败”的时间。

### 1.8 迁移版本：编号正确不等于存量库升级正确

`T/common/MigrationVersionTest.java:12–35` 扫描最终 classpath 的迁移资源，用数字版本检重并检查连续。

历史：`git ls-tree -r --name-only 37312e0^` 能看到两份 V19；`37312e0` 把定向动作迁移改为 `R/db/migration/V20__targeted_remediation_actions.sql`。

能说清：类路径里没有重复/跳号。

不能偷换：编号正确不说明带存量数据的库能正确升级。

### 1.9 Bean 注册：测试的是注册，不是启动

`T/auth/SecurityBeanRegistrationTest.java:13–26` 禁止 Bean 定义覆盖，真正运行扫描和配置后处理器，但不启动服务器，防止配置类和过滤链同名。

历史：独立 mock 模块的 `e2751ba` 把 `mockSecurity()` 改名为 `mockSecurityFilterChain()`。

能说清：backend 的注册约束。

不能偷换：这不等于验证了另一个应用已经启动。

### 1.10 性能实验环境：能清自己的，不清理整机

`checks/performance/environment.sh:6–26,30–74`：

- 使用实验专属项目名、端口、env 文件；
- 检查已有资源；
- 用 `noclobber` 写 marker；
- 部分启动失败也保留 marker；
- 清理时复核项目归属。

能说清：脚本能清理自己创建的实验。

不能偷换：不应对整台机器做全局清理。

### 1.11 样式检查：源码扫描不是视觉回归

`frontend/scripts/check-styles.mjs:5–36#walk` 检查 token 重复、未许可的全局选择器、旧 class 与组件样式，失败退出非零。

能说清：这是仓库约定的源码扫描。

不能偷换：不是完整 CSS AST，也不是视觉回归。

### 1.12 注释与 SQL 的分歧：截断值到底保留什么

`R/db/migration/V3__alert_archive.sql:36–38` 的注释称保留最大截断量。但：

- `J/alert/AlertNormalizer.java:87–109` 的事件 key 不包含 `truncatedAlerts`；
- `R/mappers/AlertMapper.xml:73–80#upsertEvents` 冲突时只增加 `deliveries`、推进 `last_received_at`。

所以同一语义事件先报截断 0、后报 5，归档值不会升为 5。

要先定义字段语义：是“首次投递值”还是“最大观测值”？再改字段描述或 SQL。当前表不能当作完整的逐次投递日志。

## 2. 故障桌演：说出竞争点、失败语义、修复代价

### A · 1000 个采集请求打进来，为什么 JSON 尚未解析就可能 429？

`J/telemetry/IngestionSecurity.java:16–27` 给采集链每实例 4 个许可；`J/alert/AlertSecurity.java:45–57` 给告警链 2 个许可。

`BearerBodyBoundary.java:33–39` 在读体前 `tryAcquire`，**整个下游链返回后**才 release。因此 Kafka 等确认、Redis 协调变慢，也会拉长许可持有时间。

不能算出“必定失败 996 个”：结果取决于到达分布、实例数和处理时间。四个 512 KiB 请求体也不包含代理、JSON 对象和生产者缓冲。

修复答法：

- 先分解读体、协调、发布、等确认的耗时；
- 若发布慢，单纯放大许可只是把“拒绝”变成“更长的等待”；
- 拆分读体预算与下游在途预算时，二者的交接也必须有界。

### B · 同一个人连点十次，为什么需要两种唯一性？

`J/remediation/RemediationService.java:136–150#confirm`、`RemediationStore.java:31–38,59–65#prepare/matches`、`R/mappers/RemediationMapper.xml:17–26#insert/finish`：

- 同一个 `requestId` 重放，比对意图；插入成功者才执行。
- 十个**不同** `requestId` 指向同一来源代次时，真正的互斥是 `R/db/migration/V9__simulated_remediation.sql:10–13` 的 `(source_epoch,expected_revision)` 部分唯一索引。

状态语义：

- `EXECUTING`/`APPLIED`/`UNCERTAIN` 占用该来源版本；
- 明确的 `REJECTED` 不占用。

业务键冲突者可能按自己的新 ID 查不到行而返回 conflict，不是十次都返回同一成功回执。

准备后进程退出：30 秒过期的 `EXECUTING` 在读投影中展示为 `UNCERTAIN`（`RemediationMapper.xml:4–7`），**不是**底层行已经改写；保护性唯一约束仍在。

修复答法：区分“重放”“版本冲突”“待核对”，提供核对原动作的路径；不要用删记录来重试。

### C · 单管理员、两个标签页，没有数据库脏写却丢了修改

`J/agent/AgentConfigurationService.java:43–51#update`、`ToolPolicyService.java:33–41#update` 对应 `R/mappers/AgentMapper.xml:66–69` 和 `ApprovalMapper.xml:53–54` 的单例 JSON upsert，没有 `expectedVersion`。

A 改模型，B 在旧表单改别的字段整份保存，后者能覆盖前者。`AgentRuntimeConfiguration.java:34–40` 又分别读取 settings 和 policy：固定了读到的组合，不等于来自同一管理员发布。

修复答法：

- 独立编辑引入 revision/ETag、条件更新和 409 差异提示；
- 若承诺整套策略一起生效，引入不可变 release ID；
- 提高数据库隔离级别不能保护一份留在浏览器几分钟的草稿。

### D · Collector 连着但很慢，配置的 3 秒为何不是端到端上限？

`mock/src/main/java/io/rcagent/mock/OtlpHttpPublisher.java:17–47#publish` 配 2 秒建连、3 秒读取，写请求、取状态、读有界响应；没有一个覆盖“写入 + 完整读体”的总 deadline。

`EmissionLoop.java:24–46#tick` 串行发送各信号；`MockRuntimeConfiguration.java:20–30` 单线程 fixed delay。一个 signal 慢，后续帧会变稀，并不一定立刻报错。

HTTP 200 还要检查 protobuf、各 signal 的 partial success；部分拒绝不能按全批成功处理（`TelemetryPublisher.java:3–8`）。

修复答法：

- 每调用与每帧分别设总时限；
- 记录 `send_duration`、`frame_age` 与部分拒绝；
- 并行化仍须保留同一帧身份和分信号回执。

### E · Docker 调用超时后，谁负责释放仍在途的资源？

`J/workspace/WorkspaceSandbox.java:634–679#WorkspaceDockerCalls.call`：

- 最大两条控制线程；
- 零排队；
- 最多等待“单次 2 秒”与“剩余总时限”中的较小者。

`future.cancel(true)` 只证明停止等待并请求中断，不能证明外部操作已停。`:615–628#closeClient` 也从同一池提交 close；两条底层调用未退出时，清理本身可能被拒绝并记录 pending。

这是风险，不是观测到永久泄漏。

修复答法：

- 协调传输 deadline 与控制 deadline；
- 跟踪“已取消但底层未退出”的调用；
- 给回收留独立受限容量；
- 不要用无界线程池掩盖 daemon 卡顿。

### F · 合法 JSON 也能让证据组件报错，或显示出不存在的正常值

`F/utils/evidence-parser.ts:150–165,223–245#parseEvidenceItem` 的 patterns/quantiles 分支确认是数组，却直接访问成员属性；空成员可导致异常。

缺计数默认 0、缺 severity 默认 INFO，比报错更难发现；消费方在 `F/components/EvidenceInspectorCard.vue:18`。

`F/utils/log-parser.ts:104–122,134–171` 限制解包字符串的深度，不等于所有 flatten/显示递归都限深。

修复答法：

- 按 `source`/`schemaVersion` 在入口解码成 `valid`/`partial`/`unreadable` 三态；
- 未知显示 `UNKNOWN`/`—`；
- 交代丢弃了几个成员；
- 为展示另设节点、深度与字符预算。

目标是不把“字段损坏”画成“0 次错误”。

### G · 文件操作通过了路径校验，仍然可能丢掉旧结果

`workspace/files.py:74–95#write_file` 对同一 FD 做 `fstat` 后 `ftruncate`，再写新内容。磁盘空间不足或进程中断时，旧内容已丢，但新内容可能不完整；`finally` 关句柄不是回滚。

修复答法：

- 若产物契约要求失败保旧：在同一目录独占创建临时文件；
- 完整写入，按持久性要求同步；
- 原子 rename；
- 失败清临时文件。

一次性工作区是否值得用这套协议，由产物是否被后续步骤依赖决定。

## 3. 三段可用 diff 还原的 STAR

### 3.1 容器清理与提交竞争：`3c7ebad → 7d1c935`

**S/T**：只有预留名、没有 containerId 时，可能是根本没发 create，也可能是响应丢了。既要清理前者，又不能忘记后者。

**A**：

- `V16__workspace_job_creation_intent.sql:1–4` 先给历史行 `true`，新行默认 `false`，不伪造旧作业“未提交”。
- 第一版先 `SELECT creation_started` 再写 `CLEANED`，中间创建者仍能提交。
- `7d1c935` 改成 `cleanUnstarted` 与 `beginCreate` 两个竞争同一行的条件 UPDATE，见 `R/mappers/WorkspaceMapper.xml:14–20`。

**R**：`J/workspace/WorkspaceSandbox.java:271–319#cleanupRegistered`：已提交但无 ID、此刻 inspect 不到，也不能判清理完成。`T/workspace/WorkspaceJournalTest.java:120–153` 覆盖两种顺序，本轮通过；它是 mapper 替身转换测试，不是真实 daemon 并发试验。

### 3.2 SQL 能执行，record 却读错列：`5db388a → ceb4b51`

**S/T**：恢复验证用了 `SELECT *` / `RETURNING *`；V9/V11 表中还有 DTO 没有的 `deadline_at`、`claim_token` 等物理中间列。任务是保持稳定投影、重查不显示旧判定。

**A**：

- `5db388a` 改为显式列清单；
- 重查时清旧 `verdict/reason/observations/checked_at`；
- 见 `R/mappers/VerificationMapper.xml:4–7,15–22,28–44`、`J/remediation/VerificationMapper.java#Row`。

**R**：`ceb4b51` 在 `T/remediation/VerificationPersistenceTest.java:22–68` 跑真实 mapper，用 JDBC 替身模拟物理布局，断言回执/完成时间/判据等实际字段，而不是只断言 SQL 非空。本轮通过；不替代 PG 驱动集成。

### 3.3 事件没丢，工具时间线却串线：`e07e074 → e5695e9`

**S/T**：角色并发时 start/outcome 交错，模型生成的 `call_0` 可复用。宁可不匹配，也不能把别人的结果标给本次调用。

**A**：`F/utils/timeline.ts:104–151#correlation/aggregateTimelineSteps`：

- 先统计一对一再匹配；
- 之后优先使用 `(runId,invocationId)`；
- 结构化键与 legacy 文本键分域；
- 无身份旧记录仅相邻回退。

**R**：`F/utils/timeline.test.ts:30–54` 覆盖交错与跨角色复用，本轮通过。向后寻找 outcome 最坏仍是 O(n²)，可预建唯一下标保留顺序与歧义判断。

### 3.4 另外三次真实评测修复

**上下文撑爆（`dcb7460`）**：`aggregate_log_patterns` 最初返回约 1.89 万字符，随后几轮查 Trace/指标直接超过 60k 字符限额，报 `AGENT_CONTEXT_LIMIT`。修复是按最旧顺序把已落库的工具正文折叠为只含 `evidenceId` 的占位索引，保留 `read_evidence` 按需翻原文。

**OTLP 信封拆组 + 批预算误杀（`aa1d2af`）**：SQL 原先对完整 OTLP JSON 信封做正则聚簇，同一条报错因时间戳不同被拆成 20 组；改为提取 `body` 正文后，25 条错误收敛为 1 组。另一个独立问题是模型剩 1–3 次工具额度时一次发多个工具，会被 `AGENT_TOOL_BUDGET` 直接杀单；改为整批拒绝并切换空工具列表的 `REPORT_ONLY` 轮次收尾。

**报告围栏与单次失误（`148be76`）**：为报告解析加入单个 Markdown 围栏剥离，以及预算内至多 1 次 `REPORT_REPAIR_REQUESTED` 纠错；不放宽任何证据引用校验。在真实评测的 `POOL_TIMEOUT` 用例上现场验证过一次自愈成功。

SQL 物理列序问题见 3.2；这四次修复分别属于上下文、摄取/预算、持久化、报告解析四个层面，测试层级不同，不能用一个单元测试替代全部。

复习时用：

```sh
git show 7d1c935 -- '*WorkspaceMapper.xml'
git show 5db388a -- '*VerificationMapper.xml'
git show e5695e9 -- frontend/src/utils/timeline.ts
```

历史提交证明项目演进，不自动证明某人亲自排过线上事故。

## 4. 防翻车清单：指标或状态与它的名字不是一回事

**① “图上 P95 是请求延迟 P95”**

`F/components/metric-points.ts:92–124#computeMetricKpis` 算的是可见变换后点集的经验分位数，`F/views/MetricsView.vue:350–352` 展示它。桶均值、计数速率的 P95 不能还原请求延迟分布。

**② “keyset 任何过滤都快，翻页是快照”**

`R/mappers/AlertReadMapper.xml:36–43` 可按 service/status 过滤，但 `R/db/migration/V3__alert_archive.sql:34` 的主分页索引是 `(created_at DESC,id DESC)`。游标解决定位与 tie-break，不是全过滤覆盖索引，也不是跨页快照。

**③ “超时展示态就是库中终态”**

`R/mappers/RemediationMapper.xml:4–7,24–26` 的 CASE 投影不改行；晚到确认仍可能更新物理 `EXECUTING`。

**④ “recoveries 是恢复审计事件数”**

`J/agent/RecoveryController.java:35–54#view` 算的是 `max(0,attempts-1)`；重新排队但尚未再领时不会加一。

**⑤ “Redis ACL 已做最小授权”**

`deploy/redis/start-redis.sh:3–8` 用 secret 哈希与私密文件权限，但 ACL 是 `~* &* +@all`。凭证安全交付不等于命令级最小权限。

**⑥ “全站错误均有同一契约”**

`J/common/ApiErrors.java:10–21` 只处理业务与列出的绑定/校验异常；`F/api/client.ts:10–19` 对非预期响应另有兜底。

**⑦ “最多返回 100 个文件就最多扫描 100 个”**

`workspace/files.py:98–136#list_files` 对返回条数（100）、检查条数（1000）、深度（8）和 JSON 编码大小（约 7000 字节）分别设限；每次追加还会重新序列化 rows 算大小。

扩量应做增量字节计数与可续读游标。

## 5. 三组 Why × 3：在白板上给出取舍

### 5.1 决策一：业务版本为什么要条件唯一索引？

**怎么做？**

`R/db/migration/V9__simulated_remediation.sql:10–13`：主键区分请求；部分唯一键保护来源版本。不同 UUID 的两个请求也可能争同一旧状态。

**为什么不是先查再插，或普通 UNIQUE？**

前读不能授予并发执行资格；普通唯一会把明确 `REJECTED` 的动作也永久占位。`R/mappers/RemediationMapper.xml:17–22#insert` 的代价是冲突原因需回查。

**100 倍规模先改什么？**

若从同一 mock target 扩到多资源，先确定版本域是 `tenant/resource/epoch/revision` 的哪些部分，再测热点冲突与不确定记录年龄。不是去掉约束换吞吐。

### 5.2 决策二：为什么是主表分页后批量装配，而不是 JOIN？

**怎么做？**

`J/alert/AlertQueries.java:56–72,106–132` 主表多取一行判断 `hasMore`，再去重 ID 批查。带 `before` 会先 `get` 校验游标，`get` 自身也可能装配，所以不是固定两条 SQL。

**为什么不是 LEFT JOIN？**

当前模式分页边界清楚，缺任务仍保留告警；但两次读多一次往返，且没有共同快照。多对一在这里并非一 JOIN 就导致行数爆炸；需要单语句一致投影时，应比较带分页子查询的 LEFT JOIN。

**100 倍规模先改什么？**

到 `R/mappers/AlertReadMapper.xml:38–43` 看真实过滤选择性、扫描行数；先轻量化游标存在性校验，再决定是否添组合索引。若变成审计导出，另设计固定高水位或快照。

### 5.3 决策三：为什么 Docker 控制池零排队？

**怎么做？**

`J/workspace/WorkspaceSandbox.java:634–679`：两条线程、`SynchronousQueue`、无空闲接手且不能新建就拒绝，用单调时钟计算剩余时间。

**为什么不用无界线程或虚拟线程？**

限制的不只是线程，还包括 daemon、连接和可能已提交的外部副作用。虚拟线程不能回答“超时的 create 到底执行了吗”，这是持久化协议的责任。

**100 倍规模先坏在哪？**

普通操作和关闭 client 竞争同池，巡检也有批量上限，最危险的是失去回收能力。区分在途、拒绝、取消未退出、最老 pending 年龄、无 ID 意图数；先隔离清理能力，再按资源归属分派，最后才调线程数。

## 6. 最后：把项目讲成三句话

1. **不变量**：模型不持有生命周期和权限；过期运行不能发布；候选原因必须引用本次运行的非空观测；审批绑定参数指纹且只能消费一次。
2. **机制**：PG 有界队列 + 租约 fencing；有界 ReAct + 证据范围；条件发布报告；动作回执与独立观测验证解耦。
3. **边界**：历史实测不是当前提交；演示跑通不是冻结评测；证据存在不是因果成立；`APPLIED` 不是恢复。

先讲不变量，再讲机制，最后主动交代边界。这样即使面试官继续追问，也不会把“能演示”说成“已证明”。
