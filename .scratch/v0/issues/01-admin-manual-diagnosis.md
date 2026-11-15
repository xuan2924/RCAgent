# 01: 管理员登录与手动诊断任务建档

**What to build:** 单管理员登录后输入现象、目标服务和故障时间范围，创建并查看持久化诊断任务；首个切片可独立部署，未执行的任务明确显示未执行。

**Blocked by:** None (can start immediately).

**Status:** ready-for-agent

Execution: resolved

## Comments

- 实施基点 `2521585`；设计和授权测试边界见 `docs/design-v0.md`。采用 Spring Security + JDBC Session，环境变量提供 BCrypt 密码散列，CSRF 保护写接口；任务时间 UTC，最长 24 小时。前后端代码已实现，编译、类型检查、单元测试和独立审查已完成。
- 用户追加要求引入 MyBatis：已用 Mapper + XML 替换 JdbcClient，保留官方 Spring Session JDBC 和 Flyway，决策见 `docs/adr/0002-mybatis-persistence.md`。任务及 Outbox 同事务保存，列表 UUID 游标按 `(created_at,id)` 排序，避免同时间戳漏项。

- [x] 提供登录、退出及受保护的任务创建和查询界面；不引入多用户角色体系。
- [x] PostgreSQL 保存任务，校验时间范围，明确时间单位、状态、错误和空数据语义。
- [x] 明确凭证存储、轮换和会话策略；密钥来自环境变量或外部秘密配置，不回显、不写日志。
- [x] 建立最小 Compose 启动和数据库迁移，记录依赖版本及启动方式。
- [x] 前端遵循规格指定技术栈和统一设计 Token，基础行为复用成熟组件。
- [x] 编译、类型检查和单元测试通过；未执行验证如实记录。

## Answer

实现位置：`backend/src/main/java/io/rcagent/auth/`、`task/`、`backend/src/main/resources/mappers/TaskMapper.xml`、`frontend/src/`。部署见 `compose.yml` 和 `docs/running.md`；独立审查及验证记录见 `docs/reviews/initial-slice.md`。

后端 15 项测试、前端 11 项测试、类型检查和双端构建通过；Compose 仅静态检查。没有执行真实 PostgreSQL、浏览器视觉、容器或故障闭环验证。当前创建的任务维持 QUEUED，不输出伪诊断；可靠派发在 02 继续。
