# 业务持久化统一采用 MyBatis

按用户要求，业务持久化使用 MyBatis Mapper + XML，替换初始 `JdbcClient` 适配器；保留应用层 `TaskStore` / `ExecutionStore` 接口、Spring 事务以及 Flyway 迁移，避免控制器耦合 SQL 或同时维护两套业务数据库访问方式。选择 MyBatis Spring Boot Starter 3.0.5（官方兼容 Spring Boot 3.2–3.5），不引入 MyBatis-Plus 或通用 CRUD 框架，租约 fencing 和 Outbox 仍由显式参数化 SQL 表达。

Spring Session JDBC 属于成熟框架的会话存储实现，不重写为自研 Mapper。PostgreSQL UUID 使用统一 TypeHandler，时间使用 Instant；所有业务 SQL 采用 `#{}` 绑定，禁用用户 SQL 插值，查询显式字段映射到 DTO 投影。事务保持在服务/适配器边界，未来 Kafka 发布、模型调用和 Shell 均不在数据库事务内执行。

参考：[官方版本兼容表](https://mybatis.org/spring-boot-starter/mybatis-spring-boot-autoconfigure/)。本次测试使用真实 MyBatis + JDBC 协议替身检查映射和参数绑定，不声称已验证 PostgreSQL 并发和事务语义。
