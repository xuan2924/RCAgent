# 01: 管理员登录与手动诊断任务建档

**What to build:** 单管理员登录后输入现象、目标服务和故障时间范围，创建并查看持久化诊断任务；首个切片可独立部署，未执行的任务明确显示未执行。

**Blocked by:** None (can start immediately).

**Status:** ready-for-agent

Execution: claimed

## Comments

- 实施基点 `2521585`；设计和授权测试边界见 `docs/design-v0.md`。采用 Spring Security + JDBC Session，环境变量提供 BCrypt 密码散列，CSRF 保护写接口；任务时间 UTC，最长 24 小时。前后端代码已实现，正在验证和独立审查。
- 用户追加要求引入 MyBatis：已用 Mapper + XML 替换 JdbcClient，保留官方 Spring Session JDBC 和 Flyway，决策见 `docs/adr/0002-mybatis-persistence.md`。任务及 Outbox 同事务保存，列表 UUID 游标按 `(created_at,id)` 排序，避免同时间戳漏项。

- [ ] 提供登录、退出及受保护的任务创建和查询界面；不引入多用户角色体系。
- [ ] PostgreSQL 保存任务，校验时间范围，明确时间单位、状态、错误和空数据语义。
- [ ] 明确凭证存储、轮换和会话策略；密钥来自环境变量或外部秘密配置，不回显、不写日志。
- [ ] 建立最小 Compose 启动和数据库迁移，记录依赖版本及启动方式。
- [ ] 前端遵循规格指定技术栈和统一设计 Token，基础行为复用成熟组件。
- [ ] 编译、类型检查和单元测试通过；未执行验证如实记录。
