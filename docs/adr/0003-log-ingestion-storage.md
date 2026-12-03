# 日志以不可变事件身份进入 ClickHouse

日志身份定义为 `(service, timestampMillis, eventId)`，发送方重试必须保持三者及消息内容不变。ClickHouse 使用 ReplacingMergeTree 与服务/时间排序键，在查询时 `FINAL` 去重；这优先满足服务时间窗口查询和至少一次消费，而不是承诺跨服务、跨时间修改同一 UUID 的全局幂等。不同内容复用同一身份不受支持，更新日志必须产生新 eventId。

业务状态继续由 PostgreSQL + MyBatis 管理。ClickHouse 作为独立观测存储，通过 client-v2 以流式 JSONEachRow 与 LZ4 压缩批量写入，不新增 ClickHouse JDBC/ORM 依赖；参数化查询、容量限制和错误语义封装在观测适配器，Agent 不能传入任意 SQL。Kafka 确认不等于 ClickHouse 已就绪；消费者仅在批量存储成功后提交 offset，存储失败重试、非法批次先可靠隔离。

Kafka 原始数据与隔离 Topic 保留 7 天，ClickHouse 事件保留 30 天；这些是未测量环境的保守实现参数，不是吞吐承诺。存储不可用超过 Kafka 保留窗口可能丢失未消费数据，运维必须监控积压并调整容量/保留期。真实协议、合并、TTL 与重平衡验证须另行授权。
