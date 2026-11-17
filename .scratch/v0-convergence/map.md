# V0 收官与去冗减负任务地图

## Notes

- 用户已确认 8 张垂直切片任务的粒度、依赖阻塞边、发布位置（`.scratch/v0-convergence/`）及智能体分工（后端/验证交由 `pi`，前端页面交由 `agy` Gemini 4 Hydrogen）。
- 范围与共同边界见 [功能规格](spec.md)。
- 认领任务前先将 `Status:` 改为 `claimed`；解决后追加 `## Answer`（含离线/在线验证证据），设为 `resolved` 并更新本图。
- 并行执行的任务若共享构建目录或可能产生编译干扰，使用独立 `git worktree` 实施，验证通过后合回主分支并清理临时 worktree。

## Tickets

| 编号 | 任务 | 状态 | 执行者 | 模块范围 | Blocked by |
| --- | --- | --- | --- | --- | --- |
| 01 | [HTTP 采集令牌桶限流与观测目录发现](issues/01-telemetry-token-bucket-and-discovery.md) | `resolved` | `pi` | `telemetry/` | 无 |
| 02 | [业务表去外键、单请求表向量协调与混合检索降级](issues/02-knowledge-single-ledger-and-hybrid-search.md) | `resolved` | `pi` | `knowledge/` + `V18` | 无 |
| 03 | [隔离诊断工作区严格离线收敛与读写审批分级](issues/03-workspace-offline-sandbox-convergence.md) | `resolved` | `pi` | `workspace/` + `spec-v0.md` | 无 |
| 04 | [告警/任务/修复应用层关联组装与可解释模拟恢复校验](issues/04-application-joins-and-explainable-recovery.md) | `resolved` | `pi` | `alert/` + `task/` + `remediation/` | 无 |
| 05 | [Agent 跨服务证据扩域、只读工具自愈与 SSE 混合推拉事件流](issues/05-agent-cross-service-and-sse-push.md) | `resolved` | `pi` | `agent/` | 01、03（已合入） |
| 06 | [前端观测查询与告警工作台接入真实信号发现](issues/06-frontend-observation-and-alert-discovery.md) | `resolved` | `agy` (Gemini 4 Hydrogen) | `frontend` 观测与告警/任务列表页 | 01（已合入） |
| 07 | [诊断详情页状态驱动改版、可点击证据芯片与修复校验时间线](issues/07-frontend-task-detail-and-recovery-timeline.md) | `in_progress` | `agy` (Gemini 4 Hydrogen) | `frontend` 任务详情与业务面板 | 02、03、04、05（均已合入） |
| 08 | [Docker 过时资源清理、低资源闭环验证与面试复盘手册](issues/08-docker-cleanup-low-resource-and-playbook.md) | `pending` | `pi` | `deploy/` + `compose.low-resource.yml` + `docs/` | 05、06（已合入）、07（进行中） |

## Frontier

- 已合入 `master`：`01`（`telemetry/`）、`02`（`knowledge/` + `V18`）、`03`（`workspace/` + `spec-v0.md`）、`04`（`alert/` + `task/` + `remediation/`）、`05`（`agent/`）、`06`（`frontend` 观测查询与告警/任务列表页），全量 `mvn clean test`（385 tests）已通过。
- 当前推进中：`07`（`frontend` 任务详情与业务面板，`agy` Gemini 4 Hydrogen High）。

## Decisions-so-far

- 业务表全面禁止数据库物理外键（通过 `V18` 清理既有业务外键），全仓库 11 处 Mapper `JOIN` 改为单表查询 + 应用层批量组装。
- 隔离工作区显式收缩为严格离线沙箱（`network=none`），移除动态桥接网络与 Squid 代理控制面。
- 向量生成移除 `RedisEmbeddingCoordination` 与 `knowledge_vector` 第二套租约，保留 `embedding_request` 为唯一请求真相表；知识检索取消未就绪 409 全局阻断，支持短超时关键词降级与内存 RRF 融合。
- 本机 Docker 严格保护 `codecraft-*` 容器/卷/镜像，允许清理过时的 `rcagent` 资源、`todo-db` 与孤儿匿名卷；结合 6.77 GiB VM 配额采用低资源编排验证，不硬拉超限服务。

## Fog

- 低资源编排下 ClickHouse 1 GiB 实验档与 2 GiB 稳妥档的实际常驻内存表现待 `08` 实测记录。
