# 03: 隔离诊断工作区严格离线收敛与读写审批分级

**What to build:** 隔离诊断工作区作为纯粹、清晰的离线材料与脚本分析沙箱（`network=none`）运行，不再维护动态桥接网络与 Squid 代理容器；内部控制面收敛为职责清晰的核心模块，支持管理员导入材料、查看工作区启用能力状态，并对只读材料查看与高危写入/Shell 执行实施分级审批管理。

**Blocked by:** None (can start immediately).

**Status:** resolved

- [x] 更新 `docs/spec-v0.md` §6.2 决策说明，删除动态网络代理控制面（`DockerWorkspaceNetwork`、`WorkspaceNetworkPolicy`、`WorkspaceNetworkMapper` 及 XML、`workspace/proxy/` 目录、`networkTarget` 参数与相关配置）。
- [x] 移除 `WorkspaceSessionMapper` 中的 SQL `JOIN`，改为单表查询与应用层关联校验；将分散的工作区持久化与容器控制类收敛为 `WorkspaceService`（用例入口）、`WorkspaceStore`（材料/会话/操作持久化事实）、`WorkspaceSandbox`（统一离线容器生命周期与超时边界）、`WorkspaceContainerSpec`（离线安全隔离策略）及输入输出值对象五个清晰模块，展开高尔夫单行压缩代码并清理过期误导注释。
- [x] 工作区状态接口明确返回能力摘要（如 `enabled`、`available`、`disabledReason`、`hasMaterials`、`hasOperations`）；当部署未启用工作区时，Agent 工具集合不向模型暴露必失败的执行入口。
- [x] 区分工作区只读操作（`READ`、`LIST`）与副作用操作（`WRITE`、`SHELL`）的审批边界，避免读取任务自身已导入材料也被强制整轮阻塞审批，同时严禁模型通过参数伪造绕过 `WRITE/SHELL` 审批；保留路径穿越、`O_NOFOLLOW` 符号链接防护、容量限制与精确容器身份回收。
- [x] 测试覆盖离线容器规格校验、去除 `networkTarget` 后的契约校验、只读与副作用操作的审批分级、未启用时的能力状态与工具隐藏、创建超时后的精确身份清理及单表组装逻辑。

## Answer

已完成本票文件边界内实现：

- 删除动态网络代理、网络策略/Mapper/XML、代理镜像目录及 Compose 参数。操作只接受 `kind/path/input/seconds`，包括值为 null 的 `networkTarget` 和伪造 `readOnly/requiresApproval` 字段均在持久化或 Docker 调用前拒绝。
- `WorkspaceService` 为用例入口；`WorkspaceStore` 内聚材料、操作、会话与资源事实；`WorkspaceSandbox` 为唯一 Docker 入口，共用一个有界控制面线程池和客户端关闭方法，客户端工厂/超时实现为内部细节；`WorkspaceContainerSpec` 集中离线容器、卷、身份与资源策略；保留输入输出值对象和原 Python 安全脚本。配置、HTTP Controller、Mapper、定时入口仍作为相应模块的薄适配层，不机械拼成五个大类。
- Session 查询改为最多 100 条单表候选 + 一次任务 `IN` 批量查询，在 Java 中按数据库时间核对租约、任务状态、到期时间及缺失归属；批量轮转已检查候选，避免活动会话或清理失败长期饿死后续资源。
- 保留 `tool(task,run)`、`cleanup(task,run)` 兼容 API；新增 `isEnabled()`、`requiresConfirmation(Kind)`、`parse(String)`，`Kind.requiresApproval()`/操作实例同名方法以真实操作种类派生审批语义。READ/LIST 为 false，WRITE/SHELL 为 true。HTTP 历史操作附带 `requiresApproval`，导入及清理继续显式管理员确认。
- GET 返回 `enabled/available/disabledReason/hasMaterials/hasOperations`，删除 networks/networkTargets。`available` 表示部署策略允许使用，**不是** Docker 健康检查；未启用时仍可查看历史材料/操作。无材料、无操作均独立表示，不等于能力关闭。
- 保留创建前持久化名称、创建开始 CAS、任务/run/operation 标签和精确 ID 核对。新增创建超时后晚到容器的精确绑定回收测试；无法确认的资源继续 pending，不按前缀枚举删除，不把暂时不存在当作创建失败证明。

### 验证

- `mvn -f backend/pom.xml test`：357 tests，0 failures/errors/skipped（首次全量）。
- `mvn -f backend/pom.xml clean test`：359 tests，0 failures/errors/skipped（增加离线策略与创建超时用例、格式化后的最终全量；包含 ApplicationWiringTest）。clean 确认不存在已删除类/XML 残留对测试的影响。
- `python -B -m unittest discover -s workspace -p "test_*.py" -v`：11 tests，7 passed、4 skipped；Windows 不支持 Linux/POSIX dirfd，未把跳过计为验证通过。未改动 Python 安全脚本，Linux 文件系统边界实测仍待适用环境验证。
- 仅使用 mock Docker 的单元测试；未启动服务/容器、未拉取镜像、未执行故障演练，无一次性容器/卷/镜像需要回收。使用本机已有 google-java-format 1.19.2 展开模块压缩排版，未新增项目依赖。

### 跨票接线（已通知 lead）

- Ticket 05 负责将 `isEnabled()` 接入工具隐藏，并将 `parse(arguments).requiresApproval()` 接入审批 gate/工具定义。本票禁止修改 `agent/`，因此当前分支的既有 Agent gate 仍保守地对工作区全量确认；本票提供并验证分级契约，不声称后续接线已经完成。
- `workspace_network` 表由 Ticket 02 的 V18 删除；本票未触碰 migration。
- 超出本票精确边界的 `backend/src/main/resources/application.yml` 仍有旧 `network-targets`/`proxy-image` 键（已无绑定字段或运行分支），请 lead 集成时移除；前端网络字段同步由前端票负责。
