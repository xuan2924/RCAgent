# 04: 告警/任务/修复应用层关联组装与可解释模拟恢复校验

**What to build:** 告警归档、诊断任务与模拟修复模块全面消除 SQL `JOIN`，通过应用层批量查询清晰组装关联状态；管理员在确认模拟修复动作后，模拟恢复校验不再因单项样本缺失就丢弃全部已测数据，而是返回逐项指标的可解释判定明细（实测值、阈值、样本数、覆盖窗口与具体原因），并支持在观察窗口就绪后执行只读重查。

**Blocked by:** None (can start immediately).

**Status:** ready-for-agent

- [ ] 将 `AlertReadMapper`、`RemediationMapper`、`VerificationMapper` 中的全部 SQL `JOIN` 拆分为单表查询 + 应用层 `IN (...)` 批量查询与 `Map` 组装，确保无 N+1 查询且保持原有排序、分页与权限语义。
- [ ] 引入轻量 `RunIdentity(taskId, runId)` 并在 `alert/`、`task/`、`remediation/` 中展开单行多语句压缩排版，使任务领取、心跳续租、租约 fencing 与完成发布的代码清晰易读。
- [ ] 将 `RecoveryObservation` 中针对 OTLP 投影标签（含 `otel_attribute_keys`）的选择逻辑收口至独立的 `MockMetricSelector`，保留 `OtlpAttributeIdentity` 对属性键规范化碰撞的防护并补充清晰示例注释。
- [ ] 模拟恢复校验输出结构化 `List<CriterionResult>`（涵盖 `mock-orders` 与 `mock-gateway` 的请求增量、错误率、连接池等待数、连接池利用率及场景 revision 一致性，每项包含实测值、阈值、样本数、时间覆盖范围、`PASS/FAIL/INSUFFICIENT` 状态与原因）；总体结论由各条件归纳，部分条件数据不足时仍保留其余已获得的观测明细。
- [ ] 提供模拟恢复校验的只读重查入口（仅重新查询入库指标样本并更新校验结论，绝不重复触发模拟修复控制动作）。
- [ ] 测试覆盖告警/修复/校验的无 `JOIN` 批量组装、恢复校验正常恢复、未恢复、零请求、计数器重置、epoch/revision 变化、部分指标缺失时的 `CriterionResult` 明细保留，以及只读重查的幂等与安全边界。
