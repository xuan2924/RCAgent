# 05: Trace 接入与调用链瀑布图

**What to build:** 接入 spans 后，管理员按 Trace 查看真实调用链的层级、耗时和错误，并识别不完整链路。

**Blocked by:** 03 HTTP 日志接入与查询。

**Status:** ready-for-agent

- [ ] spans 经受保护的 HTTP 接入、Kafka 和消费者写入 ClickHouse，明确时间精度、标识和重复处理。
- [ ] 依据 trace_id、span_id、parent_span_id 重建关系，处理乱序、缺失父节点及异常关系。
- [ ] 提供调用链查询及瀑布图，明确标记缺失 span 和不完整链路，不补造关系。
- [ ] 优先选择成熟 Vue 兼容可视化能力，核对现有依赖，记录选型必要性。
- [ ] 补齐迁移及说明；单元测试覆盖完整、残缺、乱序和错误 spans。
