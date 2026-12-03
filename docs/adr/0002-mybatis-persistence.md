# 业务持久化统一采用 MyBatis

按用户要求，业务持久化使用 MyBatis Mapper + XML，替换初始 `JdbcClient` 适配器；保留应用层 `TaskStore` / `ExecutionStore` 接口、Spring 事务以及 Flyway 迁移，避免控制器耦合 SQL 或同时维护两套业务数据库访问方式。选择 MyBatis Spring Boot Starter 3.0.5（官方兼容 Spring Boot 3.2–3.5），不引入 MyBatis-Plus 或通用 CRUD 框架，租约 fencing 由显式参数化 SQL 表达；诊断任务派发已收回 PostgreSQL 队列，出站回调由事务性 Outbox 承担（见 [0027](0027-transactional-outbox-for-outbound-events.md)）。

会话使用 Spring Session Redis 存储，不进入业务库，也不重写为自研 Mapper。PostgreSQL UUID 使用统一 TypeHandler，时间使用 Instant；所有业务 SQL 采用 `#{}` 绑定，禁用用户 SQL 插值，查询显式字段映射到 DTO 投影。事务保持在服务/适配器边界，模型调用与外部 HTTP 不在数据库事务内执行。

参考：[官方版本兼容表](https://mybatis.org/spring-boot-starter/mybatis-spring-boot-autoconfigure/)。
