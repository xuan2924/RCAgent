# RCAgent 企业级演进与重构执行计划（面向无外部 Skill 的 Coding Agent）

> **定位**：面向中大型企业运维管理（AIOps 故障根因诊断与闭环）的后端与 Agent 工程重构计划。聚焦**高简历含金量主链路**（遥测数据链、分布式任务调度与 SSE、Agent 运行时与中文分块混合 RAG、离线评测飞轮），明确允许破坏性 Schema 变更（无生产存量数据）。

---

## 一、核心架构决策与范围边界（先读再动手）

### 1. 本次要达成什么（Scope In）
1. **水平可扩展的任务调度与高并发 SSE（Phase 1）**：彻底移除全集群并发=2 硬上限与全局锁串行化，做到单机可配低并发、架构支持线性扩容，并在单机用多 Worker Testcontainers 集成测试实证水平扩展能力。
2. **高可靠遥测数据链与企业联邦查询 Seam（Phase 2）**：解决读写舱壁被架空、写背压自激震荡、单机 JVM 水位在多副本/Rebalance 下失效、ClickHouse 小分片与聚合上限等硬伤；引入 **Prometheus PromQL 适配实现**证明企业观测底座可插拔；新增 **第 4 类信号（发布/配置/K8s 变更事件）** 补齐企业 RCA 最大盲区。
3. **告警风暴完整闭环与域元数据收口（Phase 3）**：修复合并告警只写不读、忽略 Prometheus `severity`、Webhook 并发=2 与 N+1 查询瓶颈；将 `domain`/`service_alias` 诚实收口为 CMDB 服务分组元数据。
4. **Agent 诊断内核与企业中文分块混合 RAG（Phase 4）**：堵住未读预取证据绕过防幻觉校验的漏洞并节省 1 轮 LLM 耗时；打通附件发现与多跳跨服务追踪；升级 Token/重要度感知上下文压缩与多模型 Failover；将零分块 RAG 升级为 Markdown 语义分块 + 可配维度 + 蓝绿无中断重建 + 中文混合检索。
5. **修复闭环去 Mock 泄漏 + 离线评测飞轮（Phase 5）**：保持 `mock` 模块作为独立外部数据源与故障注入器，但彻底清除 `backend` 生产代码/Schema 中的 `SIMULATED_RECOVERED`、`mock.*`、`RESTORE_MOCK_OUTPUT`、`MOCK_CONTROL_TOKEN`；补齐离线基准评测脚本与反馈聚合接口，为简历提供真实可复现的量化指标。

### 2. 明确不做什么（Scope Out — 严禁顺手扩 scope）
- **不做企业级 OIDC/SAML SSO、动态用户管理或细粒度多租户 RBAC**：认证与 4 角色静态账号保持“能用即可”；不要把 `domain` 改造成重型多租户鉴权系统。
- **不删除 `mock/` 模块**：`mock/` 是本地可复现故障数据源与混沌注入器；重构目标是**解耦 `backend` 对 `mock` 的硬编码依赖**，而不是删掉数据源。
- **不做前端大规模 UI 翻新**：前端仅在后端 OpenAPI 契约变化（如 `SIMULATED_RECOVERED` → `RECOVERED`、新增变更事件/评测指标/合并告警展示）时做最小必要同步，确保类型检查与构建全绿。

### 3. 破坏性变更策略
- 项目尚无生产存量数据。优先使用**新增 Flyway 迁移脚本**（`V4` 及后续版本）或经明确标记的干净重建 DDL（ClickHouse `deploy/clickhouse/`）演进表结构，保持 `FlywayMigrationIT` 与 `ClickHouseSchemaIT` 始终通过。

---

## 二、Coding Agent 强制执行流程（内置工程纪律）

本计划面向**未安装外部工程 Skill（如 TDD / Codebase Design / Diagnosing Bugs / Code Review）的通用 Coding Agent**。执行每个 Phase 时，必须严格按以下 6 步工作流推进，不得跳步：

### Step 1：只加载当前 Phase 文档 + 阅读目标代码
- 一次只执行 **1 个 Phase**。不要把全部 Phase 文档同时塞进上下文。
- 先按当前 Phase 文档列出的“必读现有文件”通读实现与对应测试，确认现有行为与依赖边界。

### Step 2：设计 Seam（先定窄接口，再写代码）
在动任何架构型改动前，先在脑中或简短笔记中确认 3 个问题：
1. **模块深度（Deep Module）**：尽量把复杂度隐藏在少量方法后，避免暴露一堆薄透传接口。
2. **Seam 位置（接口边界）**：测试与调用方应通过同一外部 Seam 交互。只有存在 ≥ 2 个真实适配器（如 `ClickHouseMetrics` + `PrometheusMetricStore`）或外部进程边界时才引入新接口，禁止为假想需求造抽象。
3. **尊重现有包边界**：所有修改必须满足 `backend/src/test/java/io/rcagent/ArchitectureTest.java` 中的 7 条 ArchUnit 规则（见下文仓库硬红线）。

### Step 3：Bug 修复遵循「先红灯闭环，再根因修复」
凡是 Phase 中标记为 **[BUG]** 的项，严格按以下顺序执行：
1. **构造紧反馈红灯**：在真实触发该 Bug 的 Seam 上（单测或 Testcontainers 集成测试）写出能稳定复现该缺陷的失败测试；运行测试，**亲眼看到它因目标 Bug 报错（红灯）**。
2. **最小化修复**：只改消除根因所需的代码，不顺手重构无关文件。
3. **验证绿灯**：重跑该测试变绿，再跑同模块全套测试。
4. **清理临时探测**：删除所有调试日志或临时脚手架。

### Step 4：新能力 / 架构升级遵循「垂直切片 TDD」
凡是 Phase 中标记为 **[ARCH]** 或 **[FEAT]** 的项：
- **垂直切片（Vertical Slice）**：严禁一次性把所有测试全写完再写实现（水平切片）。按“1 个行为切片 → 1 个失败测试（红灯） → 刚好通过的最小实现（绿灯） → 下一个切片”循环推进。
- **好测试标准**：
  - 测试公有 Seam 的可观测行为，不 mock 内部私有协作者，不测私有方法。
  - 断言期望值必须来自独立真值（字面量/手工演算例子/契约），禁止复用生产代码逻辑算出期望值（同义反复测试）。
  - 并发与分布式能力（多 Worker 抢占、Redis 水位、Rebalance、租约失效）必须在 **Testcontainers 集成测试（`*IT.java`）** 中实证，不能只靠内存 mock。

### Step 5：双轴自审门禁（提交前必做，两轴分离）
每个 Phase 所有切片完成后，必须按两个**相互独立**的维度逐项审查 `git diff`（不要混在一起）：

- **轴 A：工程规范与代码坏味道审查（Standards）**
  1. 是否触发 `scripts/guard.sh` 任一规则（见下文硬红线）？
  2. 是否违反 `ArchitectureTest` 包依赖方向？
  3. 逐项排查代码坏味道：重复逻辑（Duplicated Code）、长参数团（Data Clumps）、原始类型痴迷（Primitive Obsession）、重复 switch（Repeated Switches）、过度投机抽象（Speculative Generality）、薄中转类（Middle Man）、改一处牵多文件（Shotgun Surgery）。
- **轴 B：规格一致性审查（Spec Fidelity）**
  1. 对照当前 Phase 文档的每一条验收标准（Acceptance Criteria），逐条打勾核验：是否有遗漏、降级或只做了一半？
  2. 是否有计划外私自加的功能（Scope Creep）？
  3. 边界条件（空数据、超时、并发竞争、进程中断、Redis/外部服务不可用）是否按规格降级而非吞异常？

### Step 6：仓库验证门禁与原子提交
完成一个 Phase 后，必须依次运行验证命令并全部通过再提交：
1. 若修改了任意后端 REST 端点/DTO/枚举，**先同步 OpenAPI 契约与前端类型**：
   ```bash
   mvn -B -f backend/pom.xml test -Dtest=OpenApiContractTest -Dopenapi.update=true
   npm --prefix frontend run generate:api-types
   ```
2. 运行静态门禁与单元测试（开发迭代期快速闭环）：
   ```bash
   bash scripts/guard.sh
   python3 checks/deployment/static_test.py
   mvn -B -f backend/pom.xml test
   mvn -B -f mock/pom.xml test
   npm --prefix frontend run test
   npm --prefix frontend run check:api-types
   npm --prefix frontend run build
   ```
3. 运行完整集成测试门禁（每个 Phase 收尾必跑，需本地 Docker 守护进程运行）：
   ```bash
   bash scripts/verify.sh
   ```
4. **提交规范**（`.githooks/commit-msg` 强校验）：
   - 标题必须严格符合 `<type>: <中文描述>`，`type` 仅限 `feat|fix|docs|refactor|test|chore`，且必须包含中文字符。
   - 每个 Phase 拆分为 1～3 个清晰原子提交；严禁使用 `--no-verify` 绕过 hook。

---

## 三、本仓库不可违背的硬红线（踩中必挂 CI）

以下规则由 `scripts/guard.sh`、`backend/src/test/java/io/rcagent/ArchitectureTest.java`、`backend/src/test/java/io/rcagent/remediation/NoMockHardcodingTest.java` 和 `.githooks/` 自动强制执行：

1. **禁止 `Executors.new*ThreadPool(`**：`backend/src/main` 与 `mock/src/main` 严禁调用任何 `Executors.newFixedThreadPool` / `newCachedThreadPool` / `newSingleThreadExecutor` 等；并发池使用 `Executors.newVirtualThreadPerTaskExecutor()`（配合 `Semaphore` 控并发）或显式参数化的 `new ThreadPoolExecutor(...)`。
2. **禁止在 Service 中使用 `@Value(`**：任何 `*Service.java` 或带 `@Service` 注解的类严禁使用 `@Value`，统一用 `@ConfigurationProperties` 注入。
3. **禁止 Mock 服务名进入核心代码**：`NoMockHardcodingTest` 禁止 `mock-orders`、`mock-gateway`、`mock-inventory` 出现在 `backend/src/main`、`frontend/src`、`compose.yml`、`.env.example`、`frontend/openapi/rcagent-api.json` 中（Phase 5 将进一步收紧，禁止 `mock.*` 指标与 `RESTORE_MOCK_OUTPUT` 进入默认生产配置）。
4. **严格遵守 ArchUnit 7 条包依赖边界**（`backend/src/test/java/io/rcagent/ArchitectureTest.java`）：
   - `common` 不依赖任何业务包；
   - `telemetry.{logs,metrics,traces}` 不依赖 `telemetry.{ingest,signals}`；
   - `telemetry.{storage,read}` 不依赖任何信号/入库包；
   - `telemetry.ingest` 不依赖 `telemetry.signals`；
   - `knowledge` 不依赖 `agent`；
   - `task` 与 `alert` 不依赖 `agent` / `knowledge` / `remediation`；
   - `remediation` 不依赖 `agent` / `knowledge` / `alert`。
   - *(注意：新增 `telemetry.changes` 包时同步补入 ArchUnit 规则，确保与 `logs/metrics/traces` 同级独立。)*
5. **Markdown 文档门禁**：若更新 `.md` 文档，链接中禁止带行号锚点，反引号内以顶层源码目录开头的路径必须真实存在，反引号内的 Flyway 迁移文件名必须真实存在，严禁出现未带“禁止/严禁”的 docker prune 命令及类密钥字面量。
6. **容器部署契约**：修改 `compose.yml` 或 `compose.low-resource.yml` 后，必须保证 `checks/deployment/static_test.py` 全绿（含非 root 用户、禁止挂载 Docker Socket、Redis 私有认证、Kafka 卷初始化顺序、健康检查与日志滚动）。

---

## 四、Phase 路线图与上下文路由（按序执行，按需加载）

```mermaid
flowchart LR
    P1["Phase 1\n调度水平扩展与 SSE"] --> P2["Phase 2\n遥测数据链与变更信号"]
    P2 --> P3["Phase 3\n告警风暴与域元收口"]
    P2 --> P4["Phase 4\nAgent 内核与中文分块 RAG"]
    P3 --> P4
    P4 --> P5["Phase 5\n修复去 Mock 与评测飞轮"]
    P5 --> P6["Reference\n简历表达与面试拷问手册"]
```

| 阶段 | 文档指针 | 触发条件（何时加载） | 核心产出 |
| :--- | :--- | :--- | :--- |
| **Phase 1** | [01-task-scheduling-and-sse.md](01-task-scheduling-and-sse.md) | 首个执行阶段；改造任务调度、租约与 SSE 并发模型时加载 | 无锁 `SKIP LOCKED` 水平扩容、租约单源真相、心跳索引、`LISTEN` 解耦、SSE 单任务扇出、多 Worker IT |
| **Phase 2** | [02-telemetry-data-plane.md](02-telemetry-data-plane.md) | Phase 1 全绿后加载；改造 OTLP/Kafka/ClickHouse/Prometheus 与变更事件链时加载 | 读写隔离修复、写背压防抖与跨分区合批、Redis 分布式水位、ClickHouse 聚合下推、`PrometheusMetricStore` 适配器、`change_event` 第 4 信号 |
| **Phase 3** | [03-alert-pipeline-and-domain.md](03-alert-pipeline-and-domain.md) | Phase 2 全绿后加载；修复告警风暴与别名/域模型时加载 | 合并告警上下文可读、Prometheus `severity` 优先级映射、Webhook 并发与别名缓存、去全局锁、`service_alias` 复合键收口 |
| **Phase 4** | [04-agent-runtime-and-rag.md](04-agent-runtime-and-rag.md) | Phase 2 & 3 全绿后加载；升级 Agent 运行时与 RAG 检索时加载 | Prefetch 摘要防绕过+省 1 轮、附件发现、变更工具、多跳追踪、重要度上下文压缩、Failover 修复、中文语义分块+蓝绿向量索引 |
| **Phase 5** | [05-remediation-de-mock-and-eval.md](05-remediation-de-mock-and-eval.md) | Phase 4 全绿后加载；清理修复闭环 Mock 泄漏并搭建离线评测基准时加载 | `RECOVERED` 替代 `SIMULATED_RECOVERED`、按服务匹配恢复规则、去 `MOCK_CONTROL_TOKEN`/硬编码动作、审批补偿、离线 RCA 评测与反馈聚合 |
| **简历与面试** | [06-resume-and-interview-defense.md](06-resume-and-interview-defense.md) | 面向人类求职者准备简历与面试时阅读（Coding Agent 无需执行） | 后端/Agent 双版本 STAR 简历模板 + 12 道中大厂高压拷问逐题反杀手册 |
