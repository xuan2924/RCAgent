# 后端开发规则

适用于 `backend/`，同时遵守根目录 `AGENTS.md`。

## 模块边界与数据可靠性

- 接入层负责协议与参数校验，应用层编排流程，基础设施适配器封装数据库、Kafka、ClickHouse、Redis 与模型调用。
- 对外使用明确的请求/响应 DTO，不直接暴露持久化实体；业务失败统一使用 `BusinessException`。
- 配置集中绑定并通过构造器注入，不在 Service 中散落 `@Value`。
- 数据库事务保持短小：外部 HTTP、LLM/Embedding 与审批等待全部放在事务外；不要同类内部自调用 `@Transactional` 方法。

## Agent 与安全

- 需要线程池时显式配置 `ThreadPoolExecutor` 与有界队列，不用 `Executors.newXxxThreadPool()`。
