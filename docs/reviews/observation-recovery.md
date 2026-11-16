# 票21 观测恢复校验双轴审查

固定范围 `1686af8...d75077e`；实现 `24c6d7c`，修正 `d75077e`。

## Standards

初审 `fc37ddb0-878a-4874-a37a-8116a1c29538`：池判定二次读取revision未校验、错误类型丢失、服务循环查询数据库；重复读取亦为DuplicatedCode启发式。修正为有界九组选取的单次参数化UNION ALL、复用同一已校验revision结果、保留安全错误码和动作标识。

最终复审 `6b45c5dc-58b7-46b5-8673-8fce38799014`：**PASS，零剩余问题**。

## Spec

初审 `f1a86700-b3b0-4b81-b5d1-a06a3c86cbdf`：实际OTLP投影带有otel_attribute_keys，选择器遗漏导致总是数据不足；另发现二次revision校验缺失。修正完整属性键摘要，提取生产者/消费者共享摘要逻辑，增加真实Mock纯数据生成器→生产OTLP解码→MetricQueries→判定的离线契约测试，无预设诊断或恢复结论。

最终复审 `efdb4bc0-a6c0-4706-bdf2-0cd436f785cc`：**PASS，零剩余问题**。

## 审查故障及验证

首次复审两个分支均遇到 `Client network socket disconnected before secure TLS connection was established (ECONNRESET)`；已报告错误并确认工作树clean/HEAD d75077e，从失败子运行5d294696-0261-4652-b874-5a9854416ce5和fa915a79-cb8b-4e51-af2e-3f3b1ae13ad0原方式各重试一次，得到上述最终PASS。失败不算通过，未切换CLI。

初实现全量后端test/package、前端typecheck/test（29文件99测试）/build通过；修正后后端全量test/package再次通过。所有数据来自确定性替身或离线真实生成器，SQL仅解析/断言，未运行真实PG迁移、ClickHouse入库、源控制或完整模拟修复，真实效果由用户验收。审查者未执行服务或测试，引用的是父代理测试记录。
