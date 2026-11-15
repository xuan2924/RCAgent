# 09: 首个场景的 Mock 数据源

**What to build:** 用户可启动订单服务连接池异常引发订单请求及上游网关超时的模拟数据源，并通过标准查询查看正常和故障阶段数据。

**Blocked by:** 07 OTel 标准采集与 Java 接入示例。

**Status:** ready-for-agent

Execution: resolved

- [x] 持续生成正常与指定场景的日志、指标及关联 spans，包含连接获取超时、网关 504 等观测。
- [x] 数据经标准采集入口和相同处理流程入库，包含真实可关联标识，不写入诊断结论。
- [x] 提供受控阶段切换能力供后续预定义模拟动作调用，不操作真实业务服务。
- [x] 提供 Mock Compose 分组与用户操作说明，说明场景数据与真实故障的区别。
- [x] 用单元测试验证生成数据、关联标识及阶段转换；不得自行开展端到端故障演练。

## Comments

- 前置 07 已解决，08 亦已交付。拟提供独立 Java Mock 源进程和 mock Compose profile；生产诊断后端保持现有模块/依赖，不将模拟状态写成诊断结论。
- 使用官方 protobuf 模型经 OTLP HTTP/protobuf 发往 Collector，让指标同时进入 Prometheus 和 Kafka 路径；服务名使用 mock- 前缀，数据点/Span/日志明确标记模拟来源。
- NORMAL / POOL_TIMEOUT 阶段只改变合成观测，不操作业务进程。控制接口使用独立环境凭证；切换需实例 epoch 与 revision，重启更换 epoch，防止旧模拟动作跨重启误重放。阶段变更确认不代表已经观测到恢复。
- 固定时钟/标识及发送替身测试生成、关联、阶段和失败语义；只编译与单元/静态检查，不启动数据源、不进行真实采集或故障演练。
- 已实现独立源、受保护控制 API、单帧有界发送、mock profile 和 docs/mock-source.md；设计取舍记录在 ADR 0009。阶段切换与累计计数、实例身份、发送确认及恢复观测严格分开。
- 本轮 Mock 21 个测试及打包、后端 86 个测试及打包、前端 40 个测试/类型检查/构建、官方 Collector 6 个内存组件检查通过；core/observability/mock 三组 Compose 静态解析和 diff 检查通过。MockMvc 不监听网络，发送替身没有发送遥测；真实接入和完整闭环未执行。随后独立 Standards/Spec 审查均 PASS、无发现，见 docs/reviews/mock-source.md。勾选代表实现与约定检查完成，不代表真实接入已经验收。

## Answer

实现提交 de6bca3。独立 Java 模拟源通过标准 OTLP 通道输出合成观测；控制与发送的身份、版本、确认和不确定性边界均已实现。运行说明见 docs/mock-source.md，决策见 ADR 0009；真实接入及完整模拟闭环留给用户验收。
