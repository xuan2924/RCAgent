# 05: Redis接入采集入口限流

**What to build:** HTTP日志、指标和Span接入受可配置Redis原子限流保护；超限和协调设施不可用返回明确结果，已接受数据继续走既有持久化链路。

**Blocked by:** None (can start immediately).

**Status:** resolved

- [x] 同时完成Redis部署、客户端、秘密管理、配置绑定及三个HTTP信号入口的真实业务消费者，不交付空置依赖。
- [x] 明确并记录限流身份、维度、窗口、预算单位、TTL、原子算法及边界行为；版本和参数按项目规格决策入口核对。
- [x] 未认证请求不能任意创建Redis Key；Key数量与生命周期有界，秘密不出现在日志、报告或示例中。
- [x] 超限返回明确可识别的限流响应；Redis不可用时拒绝受限的新接入而非静默无限放行，并与正常超限区分。
- [x] Redis入口失败不停止已有Kafka数据消费，不改变已接受数据的确认语义；保留本地连接、线程及并发容量保护。
- [x] 覆盖正常接入、边界超限、并发原子性契约、Redis失败及恢复后的行为；替身与真实Redis证明范围分别记录。
- [x] 更新部署、错误语义和配置说明；真实Redis验证由第16票在授权后执行。

## Decisions

- 2026-02-23: worker认领；测试边界经supervisor确认。公开HTTP请求及Redis适配器原子协议契约；替身不证明真实Redis原子执行。

- Redis 7.4.2-alpine，Spring Data Redis/Lettuce复用Boot 3.5.16依赖管理；内网、秘密ACL、64MiB noeviction、无持久化。预算采用部署凭证身份（轮换共享）×三个信号，固定三Key、首次请求起60秒TTL、每窗120 HTTP批次，可配置范围见文档。
- 单Lua比较/INCR/首条PEXPIRE；拒绝不增长、不续TTL。固定窗口跨边界可能双倍突发，保留本地4并发与512KiB保护；Kafka失败/非法JSON消耗预算。Redis命令/连接1秒超时，异常失败关闭。

## Answer

- 三个HTTP入口在认证及本地容量保护后真实调用Redis Lua，429与503分别可识别；未认证不创建Key。Kafka消费者未改动。
- RED: 公开HTTP超限测试期望429实际202；GREEN: IngestionSecurityTest 8项、RedisIngestionLimitsTest 1项通过；含并发原子边界替身20请求恰好3接受/17拒绝、模拟过期、失败/恢复、未认证无Redis访问。
- `mvn -f backend/pom.xml -Dtest=ApplicationWiringTest,IngestionSecurityTest,LogConsumerTest,MetricConsumerTest,SpanConsumerTest test` 17项通过；deployment静态5项通过。
- Redis真实执行/镜像ACL健康检查尚未运行，留16；静态/替身不证明真实Lua原子性。没有创建容器/镜像/卷；仅本工作树target与临时测试日志，活跃worktree留父级整合后清理。
