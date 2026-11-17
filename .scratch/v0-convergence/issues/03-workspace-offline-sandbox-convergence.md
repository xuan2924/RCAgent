# 03: 隔离诊断工作区严格离线收敛与读写审批分级

**What to build:** 隔离诊断工作区作为纯粹、清晰的离线材料与脚本分析沙箱（`network=none`）运行，不再维护动态桥接网络与 Squid 代理容器；内部控制面收敛为职责清晰的核心模块，支持管理员导入材料、查看工作区启用能力状态，并对只读材料查看与高危写入/Shell 执行实施分级审批管理。

**Blocked by:** None (can start immediately).

**Status:** ready-for-agent

- [ ] 更新 `docs/spec-v0.md` §6.2 决策说明，删除动态网络代理控制面（`DockerWorkspaceNetwork`、`WorkspaceNetworkPolicy`、`WorkspaceNetworkMapper` 及 XML、`workspace/proxy/` 目录、`networkTarget` 参数与相关配置）。
- [ ] 移除 `WorkspaceSessionMapper` 中的 SQL `JOIN`，改为单表查询与应用层关联校验；将分散的工作区持久化与容器控制类收敛为 `WorkspaceService`（用例入口）、`WorkspaceStore`（材料/会话/操作持久化事实）、`WorkspaceSandbox`（统一离线容器生命周期与超时边界）、`WorkspaceContainerSpec`（离线安全隔离策略）及输入输出值对象五个清晰模块，展开高尔夫单行压缩代码并清理过期误导注释。
- [ ] 工作区状态接口明确返回能力摘要（如 `enabled`、`available`、`disabledReason`、`hasMaterials`、`hasOperations`）；当部署未启用工作区时，Agent 工具集合不向模型暴露必失败的执行入口。
- [ ] 区分工作区只读操作（`READ`、`LIST`）与副作用操作（`WRITE`、`SHELL`）的审批边界，避免读取任务自身已导入材料也被强制整轮阻塞审批，同时严禁模型通过参数伪造绕过 `WRITE/SHELL` 审批；保留路径穿越、`O_NOFOLLOW` 符号链接防护、容量限制与精确容器身份回收。
- [ ] 测试覆盖离线容器规格校验、去除 `networkTarget` 后的契约校验、只读与副作用操作的审批分级、未启用时的能力状态与工具隐藏、创建超时后的精确身份清理及单表组装逻辑。
