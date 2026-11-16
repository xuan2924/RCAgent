# 15: 集中诊断运行事件同步

**What to build:** 历史记录、实时事件、重连和缓存更新通过明确入口协同，迟到历史响应不会覆盖已接收实时事件，切换任务或卸载后不残留订阅。

**Blocked by:** None (can start immediately).

**Status:** resolved

- [x] 集中合并、去重、排序、游标、订阅生命周期、重连对齐及相关缓存失效，删除重复事件合并实现。
- [x] Vue Query继续作为服务端数据事实源，不在其他状态库重复存储相同事实。
- [x] 保留运行选择、历史分页、子记录、报告和证据展示行为，不改变视觉设计。
- [x] 回归覆盖乱序、重复、迟到历史、永久关闭、重连、切换任务和组件卸载。
- [x] 与任务页面样式迁移协调交接，不覆盖当前未提交改动；记录验证结果与剩余风险。

## Decisions
- useRunEventSynchronization集中历史分页、不可变事件合并/按BigInt排序/去重、2000条上限、缓存游标、订阅生命周期和相关Query失效。Vue Query是唯一事件事实源，不引入Pinia副本。
- subscribeRun只负责协议解析和原生EventSource连接状态；不以最大已见ID丢弃乱序事件。永久关闭后忽略迟到消息，显式重连使用缓存最大ID并重新对齐历史。
- 历史请求捕获queryKey任务ID并传AbortSignal；切换任务/卸载释放订阅，避免跨页混用ID。选中运行仍为局部UI状态。事件摘要不直接判定任务完成/报告发布。
## Answer
- RED: HTTP/EventSource边界回归发现乱序较小ID丢失、手动重连after始终0；GREEN: RunEventSynchronization三项（含迟到历史/重复/大ID/分页/永久关闭/重连/任务切换/卸载）、现有AgentRunPanel七项与API两项通过；typecheck通过。
- 保留报告/证据/子记录渲染和轮询兜底；未执行真实SSE服务器、网络故障或业务故障。
