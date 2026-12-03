# 本地运行、配置与自测清单

## 1. 环境准备（`.env`）

复制 `.env.example` 为 `.env`（已被 `.gitignore` 忽略），填入独立随机凭证：
- **必需**：`DATABASE_PASSWORD`、`CLICKHOUSE_PASSWORD`、`REDIS_PASSWORD`、`VIEWER_PASSWORD_HASH`、`OPERATOR_PASSWORD_HASH`、`APPROVER_PASSWORD_HASH`、`ADMIN_PASSWORD_HASH`（四级角色账号各自的 BCrypt 散列，用单引号包围保留 `$`；`AUTH_PROVIDER=local` 为已实现，`oidc` 仅为配置占位，启用会在启动时明确失败）、`INGESTION_TOKEN`（32+ 字符）、`ALERT_WEBHOOK_TOKEN`。
- **在线 AI 诊断**：`RCAGENT_MODEL_API_KEY`（DeepSeek 或兼容端点 Key；留空时系统明确报错 `DIAGNOSTICS_NOT_CONFIGURED`，不伪造结论）。可选用 `RCAGENT_MODEL_BACKUP_BASE_URL` / `RCAGENT_MODEL_BACKUP_API_KEY` / `RCAGENT_MODEL_BACKUP_MODEL` 配置主模型不可用时的备用端点（私网 `http://` 可用，密钥留空即禁用回退）；`RCAGENT_MODEL_RETRY_*`、`RCAGENT_MODEL_CIRCUIT_*` 调整重试与熔断，`RCAGENT_MODEL_MAX_*` 与 `RCAGENT_MODEL_*_COST_USD_PER_MILLION` 调整每次运行的 Token/费用硬上限。
- **Mock 模拟闭环**：`MOCK_CONTROL_TOKEN`（mock-source 控制凭证）。启用 mock profile 时设 `RCAGENT_ACTION_DISPATCH_URL=http://mock-source:8091/api/mock/actions`；`ACTION_DISPATCH_TOKEN` 留空时回退使用 `MOCK_CONTROL_TOKEN`，生产应改为独立凭证。
- **处突审批期限**：`REMEDIATION_APPROVAL_TTL_SECONDS`（默认 900 秒）；审批过期后不能下发。
- **恢复校验**：`RCAGENT_RECOVERY_ENABLED`（默认 `true`）、`RCAGENT_RECOVERY_OBSERVATION_SECONDS`（默认 60）、`RCAGENT_RECOVERY_INTERVAL_SECONDS`（默认 30）、`RCAGENT_RECOVERY_MAX_CHECKS`（默认 5）；声明式规则位于 `backend/src/main/resources/application.yml` 的 `rcagent.recovery.rules`，新增场景只增加规则。默认规则对应 mock 场景指标，接入真实服务时按同一 schema 替换。
- **出站回调**：`RCAGENT_OUTBOUND_WEBHOOK_URL`（本地 mock profile 指向 `http://mock-source:8091/api/mock/events`，生产指向 ITSM 或大屏）、`OUTBOUND_DELIVERY_TOKEN`（留空时回退 `MOCK_CONTROL_TOKEN`）；`RCAGENT_OUTBOUND_MAX_ATTEMPTS`、`RCAGENT_OUTBOUND_INITIAL_BACKOFF_MS`、`RCAGENT_OUTBOUND_BACKOFF_MULTIPLIER`、`RCAGENT_OUTBOUND_MAX_BACKOFF_MS` 调整重试。未配置 URL 时事件保持 `PENDING`，业务完成不受影响。
- **可选向量检索**：`RCAGENT_EMBEDDING_BASE_URL`、`RCAGENT_EMBEDDING_API_KEY`（留空则纯关键词检索仍正常可用）。保存或更新的知识由后台 worker 每批最多 64 条自动向量化，无需手动触发；`RCAGENT_KNOWLEDGE_INDEX_POLL_MILLIS`（默认 5000）调整轮询间隔。
- **本机 HTTP 访问**：设 `COOKIE_SECURE=false`；生产反代 TLS 场景设 `COOKIE_SECURE=true`。

> 切勿把真实密钥写进仓库、文档或命令行参数；校验配置使用 `docker compose ... config --quiet`。

PostgreSQL 迁移要求 RCAgent 独占目标 schema。请为原型分配独立数据库，不要指向生产共享库；迁移不会检查目标 schema 是否属于其他应用。集成测试也应从一次性空库开始，不复用开发库。

## 2. 常用启动组合（仓库根目录执行）

| 模式 | 包含服务 | 命令 |
|---|---|---|
| **低资源核心（推荐日常读码）** | PG、Redis、Kafka、ClickHouse、Backend、Frontend | `docker compose --project-name rcagent --env-file .env -f compose.yml -f compose.low-resource.yml up -d --build` |
| **低资源核心 + Mock 观测（推荐看效果）** | 以上 + OTel Collector、Prometheus、Alertmanager、Mock | `docker compose --project-name rcagent --env-file .env -f compose.yml -f compose.low-resource.yml --profile mock up -d --build` |
| **标准资源核心** | 同核心组合（默认高配限额） | `docker compose --project-name rcagent --env-file .env up -d --build` |

默认端口：`http://127.0.0.1:8080`（前端与同源 API）、`4317/4318`（OTLP）、`9090`（Prometheus）、`8091`（Mock 控制）。

## 3. 你需要亲自尝试跑通的功能清单

1. **登录与界面巡检**：
   - 打开 `http://127.0.0.1:8080`，使用本地管理员账号密码登录（若此前脚本自动生成过，见 `.scratch/local/login.txt`）。
   - 查看 `/logs`、`/metrics`、`/traces`、`/evidence`，确认 `mock-orders` / `mock-gateway` 正常流量已进入 ClickHouse，服务与指标目录能正常发现、瀑布图与拓扑可点击展开。
2. **手动发起真实 DeepSeek AI 诊断**：
   - 在 `/tasks` 选择 `mock-orders` 与最近一段 UTC 时间窗口发起任务，进入详情页观察 SSE 实时推送的工具调用、证据芯片点击定位及结构化报告。
   - 可前往 `/configuration` 把某工具策略设为 `DENY`，再发起任务验证 Agent 收到拒绝后改写查询。工具策略只有“自动允许/拒绝”，没有运行中人工审批。超过一小时的时间窗、`offset > 1000` 的日志分页以及未按 `WARN`/`ERROR`/`FATAL` 聚合的日志模式会由只读护栏直接返回 `executed:false`，不执行也不写库。
3. **Mock 故障注入 → 告警关联 → 双人审批动作下发闭环**：
   - 先查当前 Mock 状态（携带 `MOCK_CONTROL_TOKEN` 访问 `http://127.0.0.1:8091`），再下发 `POOL_TIMEOUT` 阶段切换指令。
   - 等待 Prometheus 规则触发、Alertmanager 推入 `/alerts`，观察系统自动归档告警并创建/合并诊断任务。
   - 任务 `COMPLETED` 后，用 `OPERATOR` 账号在详情页“处突审批”选择预定义动作并确认发起申请；再用另一位 `APPROVER` 账号核对 SHA-256 指纹后审批。审批通过会由 `ActionDispatcher` 调用配置的 mock-source action webhook。
   - 在页面查看 `DISPATCHED` / `FAILED` / `UNCERTAIN` 与外部回执。回执只表示动作被接收，不代表故障已恢复；`UNCERTAIN` 不会被自动重放。未配置下发端点时页面会明确提示且不能发起申请。
   - `DISPATCHED` 后在“恢复校验时间线”观察追加版本：校验器在独立观察窗口按 `rcagent.recovery.rules` 的声明式聚合阈值规则重查真实指标，结论为 `SIMULATED_RECOVERED` / `NOT_RECOVERED` / `INSUFFICIENT_DATA`。入库水位落后、缺样本或 `COUNTER` 重置都不会判为恢复；每次重查新增版本，旧版本仍可查看。可故意下发与真实场景不匹配的动作（例如慢下游场景选择 `EXPAND_DB_POOL`），确认回执为 `APPLIED` 但校验结论为 `NOT_RECOVERED`。
   - 在“出站投递”页查看 `DEAD` 事件：诊断发布、审批状态变化与恢复校验结论各产生一条出站事件，事件在业务事务内写入、在事务外投递。可停掉 mock-source 观察指数退避与 `DEAD`，恢复后手动重投；接收方按 `event_id` 去重，重复投递不会产生第二条业务事实。
4. **报告准度反馈**：
   - 在已完结任务报告页提交准度反馈：是否准确、实际根因与备注。接口为 `GET/POST /api/tasks/{task}/report/feedback`，仅已发布报告可写；同一账号对同一运行的重复提交覆盖原反馈，报告正文不变。
5. **知识库与向量检索（可选）**：
   - 在已完结报告中把结论导入 `/knowledge`，测试关键词检索；配置 Embedding 端点后保存或更新条目，等待后台 worker 自动批量向量化（配置页显示总数/就绪/待索引与最近批次），再验证 RRF 混合检索；停用 Embedding 可验证关键词降级提示。Agent 的 `search_knowledge` 结果只是历史参考，不能单独支撑 `CANDIDATES` 或 `NO_ANOMALY_OBSERVED`。

## 4. 数据、凭证与排障提示

- **保留数据停止**：使用 `docker compose --project-name rcagent down`（**切勿用 `down -v` 或 `docker system prune`**，以免误删开发卷或同机其他项目资源）。
- **无服务单测命令**：
  - 后端：`mvn -f backend/pom.xml test`
  - Mock：`mvn -f mock/pom.xml test`
  - 前端（`frontend/` 下）：`npm run typecheck && npm run check:styles && npm test && npm run check:api-types && npm run build`
- **常见排查**：
  - 登录后 401/403：核对本机 HTTP 时 `COOKIE_SECURE=false` 且浏览器通过 `127.0.0.1:8080` 同源访问。
  - 诊断提示 `DIAGNOSTICS_NOT_CONFIGURED`：确认启动环境中已注入 `RCAGENT_MODEL_API_KEY`。
  - 诊断提示 `AGENT_TOKEN_BUDGET` / `AGENT_COST_BUDGET`：本次运行达到 Token 或费用硬上限，查看运行指标中的 `budgetStop` 与 `estimatedCostUsd`，必要时调整 `RCAGENT_MODEL_MAX_*` 上限或排查异常轮次。
  - 处突申请提示 `ACTION_DISPATCH_NOT_CONFIGURED`：设置 `RCAGENT_ACTION_DISPATCH_URL` 与 `ACTION_DISPATCH_TOKEN`（本地 mock profile 指向 `http://mock-source:8091/api/mock/actions`）。
  - 审批提示 `FOUR_EYES_VIOLATION`：审批人不能是申请人，请换另一个 `APPROVER` 账号。
  - 出站事件一直停留在 `PENDING`：确认 `RCAGENT_OUTBOUND_WEBHOOK_URL` 与令牌已注入；未配置端点时系统明确不发起投递。达到上限的 `DEAD` 事件可在“出站投递”页手动重投。
  - ClickHouse Init SQL（`deploy/clickhouse/`）只在空卷首次运行，不提供增量升级脚本；表结构变化后按下文“本地清卷重建”处理。

## 5. 本地清卷重建（库表基线切换后必做一次）

PostgreSQL 迁移由合并后的基线 `V1__core_schema.sql` 与后续增量 `V2__model_invocation_model.sql`、`V3__recovery_verification_schedule.sql` 组成，ClickHouse DDL 也已重写（按天分区、`metrics` 原生 `Map` 标签、`spans` Projection、小时观测目录）。票 32 修改了 V1 基线（删除死表、`WAITING_APPROVAL` 状态与调用角色列），任何按旧 V1 初始化过的卷都会因 Flyway checksum 不匹配而启动失败；旧卷上的 Flyway 历史（V1–V24）与旧表结构同样**不能**直接沿用。需要一次性清空本项目的 PG 与 ClickHouse 卷后重建：

1. 停止本项目容器（保留卷，不加 `-v`）：
   `docker compose --project-name rcagent --env-file .env down`
2. 先确认要删除的卷确实属于本项目：
   `docker volume ls --filter name=rcagent_`
3. **只按名称**删除本项目的两个数据卷：
   `docker volume rm rcagent_postgres-data rcagent_clickhouse-data`
4. 按第 2 节的任一组合重新启动，Flyway 在空库上按 `V1 → V2 → V3` 顺序执行迁移，ClickHouse 在空卷上执行 Init SQL。

注意：
- 只删除上面两个卷；`kafka-data`、`prometheus-data`、`alertmanager-data` 无需删除。
- **严禁**使用 `docker compose down -v`、`docker volume prune`、`docker system prune` 等全局或批量清理命令，以免误删同机其他项目的卷与容器。
- 清卷会丢失本地已有的任务、报告、知识条目与观测数据；如需保留请先自行导出。
- 集成测试（`*IT`）使用 Testcontainers 自建一次性容器，不依赖也不触碰上述开发卷。

## 6. 门栏与合票（开发与合并）

仓库把"提交前必须成立的事实"固化在 `scripts/` 下，全部本地执行，不推送、不修改远程分支。

| 脚本 | 职责 |
|---|---|
| `scripts/guard.sh` | 只读规则检查。默认检查当前分支相对集成分支 `merge-base` 新增的行（含未提交的已跟踪改动）；`--staged` 只查暂存区；`--rev <ref>` 只读 git 对象；`--all` 全量审计所有已跟踪文本文件，应保持 0 命中。 |
| `scripts/verify.sh` | 完整本地门栏：guard、后端单测、后端集成测试（真实容器）、前端类型/样式/测试/API 类型/构建。任一步失败即停止；只记录 Docker 容器与卷的前后差异，从不删除资源。 |
| `scripts/merge-ticket.sh <票分支>` | 票分支合入集成分支的唯一入口。要求当前检出集成分支（`implement/rcagent-core-rebuild`）且工作区干净；票分支必须已包含集成分支最新提交（否则先在票分支上 `git merge implement/rcagent-core-rebuild`）。脚本对票分支的同一提交重跑 guard 与 verify，通过后只做 `--ff-only`。`--skip-verify` 仅用于该提交已完整跑过 verify 的情况。 |

- **直接提交到集成分支**（文档、清理类改动）不受 `merge-ticket.sh` 保护：提交前必须运行 `bash scripts/verify.sh`，并如实写明实际跑了哪些检查。
- **钩子**：执行一次 `git config core.hooksPath .githooks` 启用——`pre-commit` 跑 `guard.sh --staged`，`commit-msg` 校验 `<type>: <中文描述>` 标题格式。钩子是本地约定，不随克隆自动生效。
- **依赖**：bash（Git Bash 或 Linux）、GNU awk（gawk，脚本启动时检查）、Docker（集成测试）、JDK 21、Maven、Node。`guard.sh` 的 secret 规则对"名字=值"启发式要求值同时含字母与数字；私钥头、AKIA、`sk-` 等凭据形状扫描全部文件。ArchitectureTest 的两条 Controller 边界规则直接强制，无冻结基线；新增违反必须修复，不得重新引入冻结。
- **CI**：`.github/workflows/gate.yml` 在 push/PR 时对含门栏脚本的分支运行 `guard.sh --all` 与 `verify.sh`；集成分支推送后才会真正生效。
