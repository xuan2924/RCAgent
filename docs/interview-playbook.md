# RCAgent 项目复盘与现场演示手册

## 1. 一分钟定位：不是让 LLM 直接操作生产机

RCAgent 把日志、指标样本与 Span 变成可查询、可引用的诊断材料；PostgreSQL 管任务与审计事实，Kafka 解耦接入与处理，ClickHouse 保存三信号，Redis 承担入口令牌桶和事件唤醒。Vue 工作台展示告警、观测查询、诊断证据与审批状态。

确定性工作流负责接入、调度、租约、预算、审批、报告发布与模拟恢复校验；受控 ReAct Agent 在这些边界内选择查询工具、委派角色、综合证据。LangChain4j 承担模型协议，不拥有任务生命周期。隔离工作区是 `network=none` 的离线沙箱，不是远程运维 Shell。

```text
HTTP / OTel -> Kafka -> 投影与归一化 -> ClickHouse 三信号
                    -> 告警与诊断任务 -> PostgreSQL + Outbox
管理员会话 -> API -> 有界 Agent -> 只读查询 / 审批后的离线操作
                     | 运行证据、报告、事件 -> PostgreSQL
                     + 提交后 taskId 唤醒 -> Redis -> SSE 游标补读
知识确认入库 -> pgvector 已发布向量 + 关键词 -> RRF 检索
```

**简历表述（不要添未经测量的效果数字）：**

- 实现多信号运维诊断工作台，围绕运行归属证据、任务租约 fencing、结构化报告引用与副作用审批限制 Agent 行为。
- 将向量生成收敛为单请求账本，结合版本校验和原子发布处理迟到响应；实现关键词与 pgvector 的 RRF 混合检索及短超时降级。
- 使用 Redis Lua 令牌桶与提交后 Pub/Sub 唤醒、PostgreSQL 游标补读，避免把通知系统误当成事件事实库。
- 完成共用 Docker daemon 下的白名单资源清理与低资源核心部署验证；所有业务迁移 V1–V18 成功，未宣称生产吞吐、真实故障修复或在线推理通过。

## 2. 核心工程深度与取舍

### 2.1 确定性围栏比提示词更重要

**Lease fencing**：任务领取令牌也是诊断运行身份。网络调用在事务外；写入前重新检查任务、租约与状态。旧 worker 即使从慢调用返回，也不能覆盖新运行。报告草稿保存不是任务完成，最终报告必须属于完成运行。保留 Outbox，是因为数据库事务与 Kafka 发布不是一个原子提交。

**证据约束跨服务范围**：`RunEvidence.saved()` 只在证据真正保存后处理调用链/拓扑。无歧义父子 Span 边与已观测拓扑可达关系才能扩大 `investigationServices`；冲突版本、孤立节点、任意模型输出服务名不能授予查询范围。日志/指标跨服务查询仍沿用任务时间窗口。最多纳入 20 个服务是边界，不是全环境发现。

**结构化报告校验**：关键观测必须引用当前运行真实观测查询，不允许仅引用知识或子 Agent 摘要。引用存在并不能自动证明因果成立，置信度与替代解释仍须诚实表达。空数据不是“服务健康”。

**有限只读自愈**：参数错误、部分暂时查询失败可作为脱敏工具错误交回模型，仍消耗预算，不保存为成功证据。租约丢失、中断、越权、审批失败不能被自愈吞掉。这里的核心是 Lease fencing；没有把任务书中的“Rentention”拼写当成另一个已实现的机制。

### 2.2 状态机做减法，而不是删掉正确性边界

- `embedding_request` 是唯一请求/执行账本；部分唯一索引约束一个 `RUNNING`。供应商调用在事务外，发布与终结在同一事务校验请求、知识版本与配置版本。
- 超时不等于外部调用没发生。显式恢复转成 `UNCERTAIN`，迟到结果不可发布；新显式请求可能再次计费，不承诺供应商 exactly-once。
- V18 去除业务物理外键，保留 `spring_session_attributes` 框架外键，并移除 `workspace_network`。这不是“外键不好”的通用结论，而是本项目明确选择应用层一致性与独立生命周期管理。
- Mapper 的去 JOIN 重构采用单表查询与 `IN (...)` 批量装配，避免循环 N+1。收益是归属和版本检查更显式；代价是应用代码与查询批次增加，必须补版本校验、删除路径及事务竞态测试。不要把“去 JOIN”当作未经压测的性能提升。

### 2.3 中间件只做各自擅长的事

**HTTP 令牌桶**：`RedisIngestionLimits` 用一个 Hash 保存 tokens/last，Lua 使用 Redis `TIME`，钳制时钟回退，原子补充与扣减并设置 TTL。超限返回 429 和按缺口计算的 `Retry-After`；Redis 不可用返回 503。它只限制 HTTP 三信号接入请求，不代表 OTLP/Kafka 吞吐控制。本次未发采集请求测试限流。

**SSE 推拉结合**：`TaskEventNotifications` 在事务 `AFTER_COMMIT` 后发送 taskId，不发送日志正文、凭证或完整事件。`AgentEventStreams` 从 PostgreSQL 按 cursor 读取；单订阅串行 drain 防止并发唤醒打乱顺序。Pub/Sub 丢消息靠 10 秒后备轮询补读，断开连接不取消任务。限制 16 个连接、60 秒 emitter 生命周期；游标实现重放，不宣称网络 exactly-once。本次缺管理员凭证，未测已认证 SSE。

**Hybrid RAG**：关键词与已就绪向量分别召回，再以 `sum(1/(60+rank))` 融合。RRF 分数不是余弦相似度，也不是诊断置信度。查询向量 2.5 秒短超时，允许明确原因的关键词降级，不再因向量未全部就绪全局返回 409。知识是背景材料，不能替代当前观测。

### 2.4 离线沙箱的审批不能突破隔离

`WorkspaceContainerSpec` / `WorkspaceSandbox` 约束 `network=none`、挂载与运行资源。`READ/LIST` 和 `WRITE/SHELL` 按操作语义区分；写入和执行需要相应审批，审批绑定参数与运行。禁用工作区时从模型工具列表隐藏相关能力，而不是只在执行末尾报错。批准离线 Shell 不会授予宿主机命令、SSH 或外网访问。

### 2.5 尾部采样与观测边界

`deploy/otel/tail-sampling.yml` 优先保留 ERROR、慢调用，再抽样正常请求；有等待时间、Trace 数量、单 Trace 字节与缓存预算。同一 Trace 的 Span 必须进入同一 Collector。尾部采样不能保证完整链路，超预算、迟到、重启会影响可见性。拓扑是已观测父关系聚合，不是全环境清单或总请求量。本次未启动 observability/mock profile，不能把其配置验证说成真实采集通过。

## 3. 15 个核心类走读路线

以下路径相对 `backend/src/main/java/io/rcagent/`，建议按表顺序跳转；类存在不等于本次均执行了运行时测试。

| # | 路径 | 讲解问题 |
|---|---|---|
| 1 | `task/OutboxPublisher.java` | 数据库事实如何可靠驱动异步消息；为什么仍需幂等 |
| 2 | `task/LeaseMaintenance.java` | 续租、过期与清理如何不越过运行归属 |
| 3 | `agent/MyBatisAgentJournal.java` | 证据/事件写入的事务与 fencing |
| 4 | `agent/DiagnosticRuntime.java` | ReAct 循环、预算、工具错误与中断边界 |
| 5 | `agent/RunEvidence.java` | 已保存材料如何授权跨服务调查 |
| 6 | `agent/DiagnosticReport.java` | 引用和结构化报告为什么要服务端校验 |
| 7 | `agent/ApprovalGate.java` | 单次审批与参数绑定 |
| 8 | `knowledge/EmbeddingService.java` | RUNNING/UNCERTAIN 与原子向量发布 |
| 9 | `knowledge/HybridKnowledgeSearch.java` | RRF、版本复核与关键词降级 |
| 10 | `telemetry/RedisIngestionLimits.java` | TIME、单 Hash Lua、Retry-After |
| 11 | `agent/TaskEventNotifications.java` | AFTER_COMMIT 与最佳努力唤醒 |
| 12 | `agent/AgentEventStreams.java` | 游标重放、串行 drain、连接上限 |
| 13 | `telemetry/ServiceTopology.java` | 无歧义父子 Span 边、覆盖限制 |
| 14 | `workspace/WorkspaceContainerSpec.java` | 网络、挂载和资源的硬边界 |
| 15 | `remediation/RecoveryObservation.java` | 执行成功与模拟恢复观测确认的区别 |

补充导航：`telemetry/ObservationDiscovery.java`（真实服务/指标目录）；`agent/ToolDefinitions.java`（工具可见性）；`knowledge/QueryEmbeddingHttp.java`（短超时）；`backend/src/main/resources/db/migration/`（增量迁移）。设计依据见 `docs/adr/0012-run-owned-evidence-and-report-publication.md` 与 `docs/adr/0020-explicit-embedding-request-coordination.md`。

## 4. 本次低资源部署实测（2026-11-17，本机 Docker 时间）

### 环境与配置

- Docker VM：7,268,368,384 bytes，约 6.77 GiB；预检 MemAvailable 3,169,008 KiB，宿主可用 2,390,600 KiB。未开启故障演练、Mock、LLM 或性能压测。
- 旧五个 RCAgent 容器定向停删；保留三个 `rcagent_*` 命名数据卷，验证的是**旧库增量迁移**，不是全新空卷初始化。
- `compose.low-resource.yml`：核心常驻服务限额总计 3520 MiB（3.4375 GiB），加一次性 init 为 3584 MiB；可选 Collector 加 384 MiB。限额求和不是实际 RSS，也不是峰值保证。
- 当前采用 ClickHouse 1536 MiB。若用 2048 MiB，核心常驻限额 4032 MiB，加 Collector 为 4416 MiB（约 4.31 GiB，通常称约 4.5 GiB 档）。1024 MiB ClickHouse 只是未验证实验设想：旧空闲已接近 1 GiB，不作为默认建议。
- Kafka broker 堆 192–320 MiB，健康检查独立 CLI JVM 16–64 MiB；backend 显式 `-Xmx384m` 优先于镜像里的 MaxRAMPercentage。
- ClickHouse 调低缓存、后台调度池与并发查询数，只读挂到 `config.d`，`users.d` 未改动。全局查询线程软预算为 2，**不是单查询 max_threads 硬上限**；后者属于用户 profile，按本次不改 users.d 的边界暂未配置。
- Collector 的 Go 软限额 230 MiB、既有 memory_limiter 硬阈值 256 MiB/软阈值 192 MiB、cgroup 384 MiB；仅核对配置，未启动该 profile。
- 官方版本参数参照 [ClickHouse 25.3.3.42 config.xml](https://github.com/ClickHouse/ClickHouse/blob/v25.3.3.42-lts/programs/server/config.xml)。服务内存跟踪不覆盖所有 RSS，不能拿调小内存阈值代替运行验证。
- `redis:7.4.2-alpine` 已成功拉取，未静默换成宿主已有的 `7.4-alpine`。

### 内存快照（docker stats --no-stream，MiB）

| 服务 | 旧栈 | 新栈约 3 分钟 | 新栈约 6 分钟 | 新限额 |
|---|---:|---:|---:|---:|
| frontend | 12.50 | 13.58 | 13.58 | 96 |
| backend | 446.20 | 385.00 | 391.50 | 640 |
| postgres | 51.18 | 60.13 | 61.34 | 512 |
| kafka | 593.40 | 409.90 | 501.50 | 640 |
| clickhouse | 984.30 | 448.10 | 657.30 | 1536 |
| redis | 未部署 | 9.19 | 9.23 | 96 |
| 核心合计 | 2087.58 | 1325.90 | 1634.45 | 3520 |

ClickHouse 启动后多次快照在 448.1–657.3 MiB；后台活动仍使内存波动，这些是短时空闲稳态观察，不是长期平台值或持续负载峰值测量。CodeCraft 两个运行容器约 6 分钟采样合计 504.03 MiB。Docker MemAvailable 中间采样为 3,978,904 KiB；宿主最后采样可用 1,139,524 KiB，不再增加负载。

### 磁盘与资源清理

| docker system df | 清理前 | 最后核对 |
|---|---|---|
| Images | 22 / 5.430 GB | 20 / 5.391 GB |
| Containers | 8 / 1.626 GB | 9 / 24.62 MB |
| Local Volumes | 48 / 3.954 GB | 9 / 2.241 GB |
| Build Cache | 1388 / 16.88 GB | 71 / 2.434 GB，reclaimable 0 B |

只删除无引用的 `todo-db`、42 个旧 64 位十六进制匿名卷及本次 init 遗留的 3 个同类匿名卷；最后 dangling 卷数 0。构建缓存先清理超过 24 小时的未用项（命令报告 12.94 GB），构建后再清理未用缓存（2.134 GB）。共享层计数不能简单加成宿主 VHD 缩小量。Docker 数据盘最终读数约 1006.9 GiB 总量、12.1 GiB 已用、943.5 GiB 可用；未做 VHD 压缩，磁盘前后比较以 `system df` 为准。

CodeCraft 的 3 个容器 ID/镜像/挂载/起止时间、2 个卷元数据及 14 个镜像标签/ID 前后完全一致；Java/Postgres 持续运行，sandbox 保持原先退出状态。没有对任何 CodeCraft 对象执行 stop/rm/rebuild；未使用 system prune、volume prune 或 image prune -a。

### 验证结果与诚实边界

- 后端 Docker 构建成功（Maven package，**跳过单元测试**）；前端 style contract、vue-tsc 与 Vite 构建成功。npm 提示 4 项 moderate 漏洞，未越界改依赖。
- PostgreSQL `flyway_schema_history`：1–18 全部 success=true；业务物理外键 0，唯一外键为 `spring_session_attributes_session_primary_id_fkey`；`workspace_network` 不存在，`spring_session_attributes` 存在。
- ClickHouse `SHOW TABLES FROM rcagent` 返回 logs、metrics、spans；Redis 返回 PONG。
- Redis/Postgres/Kafka/ClickHouse 均 healthy；backend/frontend 没有 Docker healthcheck，状态是 running，而非虚构 healthy。六个容器 OOMKilled=false、RestartCount=0。
- 经前端 `http://127.0.0.1:8080/`：HTML 200，入口 JS/CSS 均 200，分别具有正确内容类型。
- `/api/session`、带合法时间参数的 `/api/telemetry/services`、`/api/tasks`、`/api/configuration/agent` 均返回 JSON 401：只证明未认证 fail-closed，不证明已认证查询成功。
- **缺少管理员明文：未执行已认证 API/Discovery/SSE 探活**；没有猜口令、伪造 Cookie 或覆盖 ADMIN_PASSWORD_HASH。真实身份接口是 `/api/session`，不是任务书原写的 `/api/auth/me`。
- `/actuator/health` 经前端会命中 SPA fallback 返回 HTML 200，不能当作健康成功；从内部直连 backend 得到 401，同样未认证。
- **`.env` 的 RCAGENT_MODEL_API_KEY 为空：未跑在线推理**，也未用模拟模型替代。完整模拟修复与真实故障效果仍由用户验收。
- 旧 `.env` 缺少 REDIS_PASSWORD，本次仅在启动 Compose 的进程环境注入随机密码，未输出或修改 `.env`。**用户后续需在私密 `.env` 补齐 REDIS_PASSWORD，并同步重建 redis/backend 使两端一致**；不要仅改单端，也不要打印 `compose config` 展开的秘密。
- 当前保留六个低资源核心容器；一次性 kafka-volume-init 已删除，无悬空卷。工作树被删除前须迁移 bind mount 到主仓，否则运行容器仍依赖该 worktree 的 deploy 文件。

## 5. 现场 Demo 清单（默认只读，不是故障演练授权）

1. 展示架构与本次验证边界；先说清“诊断任务状态不等于业务健康”。
2. 本机检查：`docker system df`、`docker ps -a`、`docker stats --no-stream`。不要停止共用 daemon 上的其他项目；没有余量就不启动可选 profile。
3. 若需重建，先由用户补齐私密环境变量，然后从仓库根使用：

   ```sh
   docker compose --project-name rcagent --env-file D:/hot/prototype/RCAgent/.env \
     -f compose.yml -f compose.low-resource.yml config --quiet
   docker compose --project-name rcagent --env-file D:/hot/prototype/RCAgent/.env \
     -f compose.yml -f compose.low-resource.yml up -d --build
   ```

   不打印配置展开结果，不在命令行写实际密码，不通过临时管理员覆盖绕过凭证。
4. 静态探活：`curl -I http://127.0.0.1:8080/`；浏览器 Network 核对真实 JS/CSS 内容类型。不要拿 SPA 的任意路径 200 证明 API 存在。
5. 未登录执行 `curl -i http://127.0.0.1:8080/api/session`，确认 401。
6. 用户在浏览器输入已知管理员凭证，按 CSRF 会话流程登录；不截图 Cookie/CSRF/凭证。再检查 `/api/session` 与任务、告警、知识、Agent 配置。
7. 观测目录必须携带 `start/end`（ISO-8601），指标目录还需 `service`。空目录诚实展示为空；不编造服务、指标或证据。
8. 若已有任务，由用户打开详情，展示引用证据、调查范围和 `/api/tasks/{id}/stream`；断线后用 `Last-Event-ID` 补读。无既有任务就讲代码，不自行制造诊断或故障。
9. 有真实模型 Key、明确授权及可用观测时，再由用户验收在线调查；模拟修复需要另外明确授权和审批，不把动作成功当作恢复成功。
10. 结束只清本次确认无引用的测试资源；不使用全局 prune 猜测归属。保留开发数据，记录容器当前状态。

## 6. 高频深挖 Q&A

**为什么不用全自动 Agent？** 模型适合选择调查路径，不适合拥有持久化事实与权限。租约、预算、审批、证据与发布由服务端确定性执行，模型不能“说自己有权限”。

**Outbox 是否 exactly-once？** 不是。事务保证任务事实与待发消息一同提交，发布重试仍可能重复，消费和运行领取必须幂等/fenced。

**租约超时后为何不能直接重放所有工具？** 只读查询可重新获取证据；外部副作用结果未知，需要显式恢复或审批。网络超时不证明操作未发生。

**跨服务扩域会不会让模型查遍全网？** 只有本运行已保存且无歧义的父子 Span/拓扑可达关系授予服务范围，时间窗口不扩大，还有服务数与工具预算上限。

**有引用就没有幻觉了吗？** 不是。引用校验仅能阻止引用不存在、错运行或非观测材料；因果推断仍有不确定性。应显示替代解释和缺失数据。

**为什么去业务外键和 JOIN？** 是本项目的生命周期/边界取舍，不是数据库普适优化。代价转移到应用事务、批量装配与版本校验；框架会话外键仍保留。

**为什么向量生成不再靠 Redis 锁？** Redis 协调不拥有知识版本与发布事实，双账本容易分叉。单请求账本把请求终态与向量发布放进一个事务；外部供应商仍可能重复收费。

**为什么用 RRF 而不直接相加分数？** 关键词相关性与余弦分数尺度不同；按排名融合避免直接混尺度。k=60 是实现参数，不是经本次调优得出的最优值。

**为什么 Redis Pub/Sub 不丢事件？** Pub/Sub 本身会丢通知；事件在 PostgreSQL，游标与后备轮询补读才是可靠性来源，不能说 Pub/Sub 可靠投递。

**为什么限流用 Redis TIME？** 多进程时钟不一致会扭曲补充令牌；脚本原子读写且钳制倒退。它仍不是业务处理速率的万能保证。

**为什么不把 ClickHouse 限到 1 GiB？** 旧空闲已接近 1 GiB，缓存、合并与分配器有波动。本次 1.5 GiB 下短时空闲明显下降，但没有持续吞吐/峰值证据，不能过度承诺。

**怎样证明低资源方案有效？** 展示原始限额、前后 stats、迁移与 401/静态探活，以及 CodeCraft 资源指纹不变；同时明确没有测管理员查询、SSE、在线模型和故障修复。可审计边界比编造完整闭环更重要。
