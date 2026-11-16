# 02: 统一Trace ID查询契约

**What to build:** 日志、调用链和关联查询一致接受合法Trace ID、拒绝全零或非法标识；可选条件缺省保持其原有含义，无效输入返回明确错误而非伪装为空结果。

**Blocked by:** None (can start immediately).

**Status:** resolved

- [ ] 核对接口、Agent工具调用与界面的输入消费链，明确必填、可选、空字符串和非法值语义。
- [ ] 复用标识校验定义，保留不同入口必要的空值差异，不扩大到无关标识协议。
- [ ] 所有适用入口拒绝全零、错误长度、非法字符及不支持的大小写形式，合法输入可继续查询。
- [ ] 增加覆盖生产校验及消费者错误展示的回归，验证未提供可选Trace ID时查询不受影响。
- [ ] 保留当前视觉改版并记录实际验证范围。

## Decisions
- 查询使用统一 TraceId.PATTERN：32 位小写十六进制且非全零；不做大小写归一化。可选 null 保留“不按 Trace 筛选”，显式空串非法；详情必填。
- 本票不改变历史采集数据协议；关联结果中的非法历史标识仍明确分类。Agent get_trace 已使用同样严格规则，query_logs 不接受 traceId 参数。
- 前端由并行负责人接手，已向协调者交接输入及错误展示契约；未修改视觉或 map.md。

## Answer
- LogQuery、CorrelationQuery、TraceWindow 复用定义，补齐日志全零拒绝；SignalCorrelation 使用同一合法性定义。
- TDD：LogQueriesTest 新拒绝用例先失败（全零进入存储），修复后通过；补充合法/缺省及详情必填回归。
- 验证：`mvn -q -f backend/pom.xml -Dtest=LogQueriesTest,TraceQueriesTest,SignalCorrelationTest test` 通过。前端展示验证交给前端负责人，未运行服务或真实故障。
