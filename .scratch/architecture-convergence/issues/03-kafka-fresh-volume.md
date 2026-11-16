# 03: Kafka全新数据卷可直接初始化

**What to build:** 全新部署的Kafka不再需要管理员手工修正卷所有权，非root运行身份可以初始化数据目录；已有数据卷保持可用且不被重建。

**Blocked by:** None (can start immediately).

**Status:** resolved

- [x] 核对当前镜像支持的目录和初始化方式，完成运行身份、挂载点与卷初始化策略接线。
- [x] 不以常驻root、宽放目录权限或清空已有数据规避问题；明确全新卷与已有卷行为。
- [x] 增加配置回归并提供可由第16票执行的独立空卷验证步骤。
- [x] 同步首次部署与已有环境升级说明，删除对手工修复新卷的常规依赖。
- [x] 本票未获另行授权时不启动真实环境；静态检查不声称证明卷实际可写，真实验证由第16票完成。

## Decisions

- 2026-02-23: worker认领；测试边界经supervisor确认。使用现有deployment静态Compose契约；仅证明配置，不证明卷实际可写。

- 保持apache/kafka:4.0.0与既有卷路径；同镜像一次性root初始化仅chown卷根目录，broker显式1000:1000。避免变更数据位置及递归修改历史文件。

## Answer

- 已接线成功退出依赖、非root broker和幂等卷根初始化；首次部署/升级说明及第16票独立项目验证步骤已更新。
- RED: 新增静态契约测试因缺少kafka-volume-init失败；GREEN: `python -B -m unittest discover -s checks/deployment -p '*_test.py' -v` 4项通过。
- 未启动服务或访问daemon。镜像命令/新卷实际写入/已有消息重启保持仍须第16票授权验证；异常旧文件权限不自动递归修复。
