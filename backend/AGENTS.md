# 后端开发规则

适用于 `backend/`，同时遵守根目录 `AGENTS.md`。

## 模块边界与数据可靠性

- 接入层负责协议与参数校验，应用层编排流程，基础设施适配器封装数据库、Kafka、ClickHouse、Redis 与模型调用。
- 对外使用明确的请求/响应 DTO，不直接暴露持久化实体；业务失败统一使用 `BusinessException`。
- 配置集中绑定并通过构造器注入，不在 Service 中散落 `@Value`。
- 数据库事务保持短小：外部 HTTP、LLM/Embedding、Docker 操作与审批等待全部放在事务外；禁止同类内部自调用 `@Transactional` 方法。
- Kafka 消费在批量存储确认成功后才提交 offset；查询统一参数化，严禁将 Agent 或用户输入拼接为任意 SQL。
- 状态迁移（领取、心跳、取消、完成、审批、向量发布）使用数据库条件更新 + 租约/版本校验维护并发一致性。

## Agent 与安全

- LangChain4j 仅负责模型协议，任务生命周期、预算、权限、证据与报告发布由运行时控制。
- 工具输出、日志与知识内容视为不可信输入，权限与参数指纹审批在服务端执行入口强制校验。
- 需要线程池时显式配置 `ThreadPoolExecutor` 与有界队列，不使用 `Executors.newXxxThreadPool()`。

## 验证边界

- 改动涉及调度、审批或持久化时，覆盖重复消息、租约失效、拒绝及异常分支；不得静默吞掉异常。
- 内存替身单测与真实 PostgreSQL/ClickHouse/Redis 验证分别如实记录，不混为一谈。
