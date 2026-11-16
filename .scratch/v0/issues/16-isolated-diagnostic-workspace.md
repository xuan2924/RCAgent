# 16: 隔离诊断工作区

**What to build:** Agent 可在任务专用隔离容器内读取导入材料、编写和运行分析脚本、生成产物；管理员查看受限输出与审计记录。

**Blocked by:** 15 任务内工具策略审批。

**Status:** ready-for-agent

Execution: resolved

- [x] 仅挂载本任务材料和产物目录，文件读写防止路径穿越、符号链接逃逸和跨任务访问。
- [x] 禁止宿主机任意目录、Docker Socket、SSH 密钥及真实环境任意命令访问；命令黑名单不作为安全边界。
- [x] 落实超时、CPU、内存、进程数和输出大小限制，默认禁用外网，网络目标按需显式授权。
- [x] 记录命令、工作目录、授权结果、退出码及受限输出；委派不能扩权，生成修复脚本不代表获准执行。
- [x] 记录镜像、挂载、生命周期及清理策略；预留真实环境执行器接口但不实现 SSH。
- [x] 测试路径、权限、限额和策略契约；容器集成验证须获授权并清理本次专用资源，不触碰开发数据。

## Answer

完成隔离工作区全链路、主/子完整参数审批、材料冻结与产物快照、限额执行、按目标联网、持久化创建意图和条件清理。最终7d1c935，双轴完整审查PASS见 `docs/reviews/workspace-final.md`；后端326项通过，前端102项/typecheck/build通过，Python7通过4跳过。真实Linux隔离及PG并发/迁移仍由用户验收；未运行任何真实容器或业务故障演练。配置及边界见 `docs/workspace-runtime.md`。

## Comments

- 15已解决。已核对docker-java官方传输支持、Maven Central的3.7.1版本、Docker资源/none网络/tmpfs卷及代理ACL资料，草案见`docs/workspace-design.md`；已增加Docker SDK依赖及基础契约，**尚未接入生产工作区，也未启动容器**。工作区数据面与可信编排控制面必须分离，不能把Docker Socket暴露给Agent容器；网络授权不能借审批突破已实现隔离边界。资源候选值和待落地安全问题均在草案中标明。
- 当前完成`WorkspacePath`、`WorkspaceOperation`、`WorkspaceContainerSpec`，固定文件helper和镜像定义。后端全量测试和打包通过（含Java契约5项）；Python路径/拒绝契约5项通过，Linux文件/符号链接/特殊文件3项在Windows明确跳过。生产执行器、审批接线、资源/操作持久化、材料与产物流程、联网授权、UI和清理仍待实现；详见`workspace/README.md`，本票不能关闭。
- `e509d98...f011520`基础切片双轴审查PASS，见`docs/reviews/workspace-foundation.md`。随后加入stdout/stderr共享字节预算收集器及5项回归（连同基础5项通过）；尚未接入容器终止/脱敏发布，也不在本轮审查范围内。
- 续作增加Docker执行适配器、持久化操作/资源身份护栏（V12）、固定目标网络策略契约；定向SDK/存储/网络替身8项通过，未调用Docker daemon。卷/anchor、材料/产物、生产授权接线、联网资源实际创建和UI仍待完成，本票保持claimed。详见 `docs/workspace-design.md` 续作段落，不能将该切片作为整票交付。
- 离线接线续作：已添加持久化材料/session、固定seed/限时mount-holder、精确身份清理与重试、最低人工确认的主/子Agent工具接线、材料/操作/文本产物快照UI和显式Compose控制面启用文件。运行说明见 `docs/workspace-runtime.md`。后端全量test/package、前端typecheck/test（30文件101测试）/build通过；Python11项中7通过4跳过。联网实际资源创建仍未完成，离线接线尚待独立审查，不关闭本票。
- 离线接线双轴复审已PASS（`docs/reviews/workspace-offline-runtime.md`），修正副作用终态、nocopy所有权、UTF-8尾部、清理轮转与迟到资源删除前绑定ID。随后补入网络生产接线：完整参数审批+部署精确host:443白名单、控制面验证固定公网IPv4、数据面禁外部DNS、单操作internal/isolated桥+限权Squid、V15创建意图/身份/清理状态及UI。每类资源轮转且全部清理后才卸载会话卷。全量后端318项/package、前端30文件102项/typecheck/build通过；Python7通过4跳过。仅SDK/DNS/存储替身，无真实Docker/DB/模型调用。整票待独立完整审查，仍claimed。
