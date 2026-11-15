# 03: HTTP 日志接入与查询

**What to build:** 外部采集器使用独立凭证提交规范化日志，经 Kafka 写入 ClickHouse 后，管理员可在界面查询真实接入的数据。

**Blocked by:** 01 管理员登录与手动诊断任务建档。

**Status:** ready-for-agent

Execution: resolved

## Comments

- 接入采用独立 Bearer 凭证（环境变量、支持新旧双凭证轮换）；管理员会话不能替代接入凭证。每批最多 500 条，日志消息最多 16 KiB，UTC 毫秒精度，eventId 由发送方保持稳定以便重试去重。
- ClickHouse 使用原生 HTTP 批量 JSONEachRow 适配器，不给 PostgreSQL/MyBatis 引入第二套 ORM。HTTP 202 仅表示 Kafka 确认，并不表示已入 ClickHouse。日志 Topic/consumer 与诊断隔离。
- 测试边界为接入 HTTP、批次转换、存储查询接口及失败语义；不启动真实 Kafka/ClickHouse 集成环境。
- 已接通独立凭证和请求容量限制、Kafka 发布/消费/隔离、ClickHouse 批量插入/查询及日志界面。协议与部署见 `docs/log-ingestion.md`，不可变事件身份和去重边界见 ADR 0003。完整检查和两轴独立审查及修复复审已完成，真实服务集成尚未执行。

- [x] HTTP 接入凭证独立于管理员会话，明确校验、轮换、请求错误及接收成功语义。
- [x] 定义内部日志模型、时间单位、关联标识、Topic、表结构和保留策略。
- [x] 批量入库，记录批大小、刷新间隔、重试、异常数据和重复数据处理策略。
- [x] 界面支持按服务、实例、时间范围和关键字查询，明确分页及空结果语义。
- [x] 补齐迁移、部署和接入说明；单元测试覆盖映射、查询和失败路径，集成测试仅在授权范围执行。

## Answer

见 `docs/log-ingestion.md`、`docs/adr/0003-log-ingestion-storage.md`、`docs/reviews/log-ingestion.md`。后端 39 / 前端 16 项测试、类型检查、构建和 Compose 静态检查通过。资源隔离、UTF-8 编码、时间范围校验的审查发现已修复并复审 OK；未运行真实 Kafka/ClickHouse 集成、负载或故障演练。
