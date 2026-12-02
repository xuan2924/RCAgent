# 仓库门栏与架构规则基线

开发入口需要一套不依赖远程 CI 的本地事实检查：`scripts/guard.sh` 只读检查规则，`scripts/verify.sh` 跑完整验证，`scripts/merge-ticket.sh` 是所有票分支进入集成分支的唯一入口。门栏不推送、不清理任何资源；集成测试使用一次性容器，脚本只记录容器与卷的前后差异，由执行者清理。

guard 的增量模式检查相对集成分支 merge-base 新增的行（含未提交的已跟踪改动），`--staged` 检查暂存区，`--rev` 从 git 对象读取，`--all` 审计所有已跟踪文本文件。`--all` 是审计而不是合票门栏，应保持 0 命中；合票依赖 `--rev` 与完整 verify。

secret 规则分两层。凭据形状（私钥头、`AKIA`/`ASIA`、`sk-`、`gh_`、`xox`、`AIza`）扫描所有文件；"名字=值"启发式只用于代码、配置与脚本，要求值同时含字母和数字，并跳过 `docs/evidence/**` 的冻结运行记录——证据文件里的随机租约令牌不是凭据，而真实密钥形状仍会被拦下。代价是纯字母的弱口令赋值不会被启发式捕获，这一取舍由本 ADR 固定。

架构规则由 `backend/src/test/java/io/rcagent/ArchitectureTest.java` 与 `archunit_store/` 冻结：Controller 不得依赖基础设施适配器，不得返回或接收 Mapper 行类型；线程池、`@Value`、`@Transactional` 自调用是直接规则。冻结 store 已提交，新增违反即失败；`allowStoreCreation=false`、`refreeze=false`，重新冻结必须走新的 ADR 而不是改基线。

票分支合入集成分支的唯一方式是 `scripts/merge-ticket.sh`：工作区干净、集成分支是票分支的祖先、guard 与 verify 在票分支同一提交上通过，最终只做 fast-forward。直接向集成分支提交的清理类改动不受该脚本保护，提交前必须运行 `scripts/verify.sh` 并如实记录检查范围。

当前冻结 7 处违反：4 个 Controller 依赖基础设施适配器（`AgentController`、`VerificationController`、`RecoveryController`、`AttachmentController`），3 个 Controller 方法返回 Mapper 行（`AgentController.invocations`、`EmbeddingController.configure`、`EmbeddingController.status`）。还账清单与修复方向见 [阶段 5 后续计划](../plans/stage-5-followups.md)，不得以重新冻结代替修复。

门栏脚本依赖 GNU awk（三参数 `match()`），启动时检查并在缺失时报错退出；集成测试依赖 Docker。`.githooks` 需每个克隆执行 `git config core.hooksPath .githooks` 启用，CI 配置见 `.github/workflows/gate.yml`。
