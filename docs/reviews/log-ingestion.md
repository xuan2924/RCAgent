# 03 日志接入审查与验证

初次审查范围 `4c34a14...4ea04f1`，Standards / Spec 两个只读 reviewer。两轴最初均 BLOCK，修复后分别复审为 OK；无真实服务或容器参与。

## Standards

1. P1：存储读写共用六并发配额，查询可能耗尽入库预算。已拆分 READ4 / WRITE2，保留同一 HTTP 实现；确定性测试验证读饱和时仍能写、释放后恢复预算。
2. P1：采集和诊断共用 KafkaTemplate/生产 buffer。已使用独立且明确限定的 ProducerFactory/Template，诊断 4 MiB、采集 32 MiB；上下文测试确认不同实例和预算，不执行 send、不创建连接。
3. P2：新增日志样式绕过字号/间距 Token。已补统一 Token 并替换新增声明。

汇总：3 项，最高 P1，全部修复并复审确认。没有额外需处理的代码异味。

## Spec

1. P1：RestClient String 默认字符集可能损坏中文/emoji。改为显式 UTF-8 字节和 Content-Type；MockRestServiceServer 验证原始请求字节，无网络。
2. P1：超范围 Instant 被接收后可能在 toEpochMilli 处溢出，永久阻塞消费。共享校验限制 `[1900,2300)`，HTTP 应用服务接收前拒绝、消费端进入隔离；查询也先校验。测试覆盖 Instant.MAX 发布前拒绝和消费隔离，前者为服务层而非端点集成测试。

汇总：2 项，最高 P1，全部修复并复审确认。独立凭证、消费确认顺序、不可变身份/FINAL、UI 空值错误语义符合该切片。

## 验证与边界

后端全量 39 项、前端 16 项测试通过；Maven 打包、vue-tsc / Vite 构建、Compose config 静态检查及 diff 检查通过。真实 ClickHouse HTTP/JSONEachRow、FINAL/TTL、Kafka 重平衡、容器部署和浏览器视觉尚未验证，不能将协议/存储替身当成真实数据库验证。

清理 target/dist 和本次临时审查 diff；不清理开发依赖、数据库卷或无关资源。HTTP/查询接口和凭证轮换见 `docs/log-ingestion.md`。
