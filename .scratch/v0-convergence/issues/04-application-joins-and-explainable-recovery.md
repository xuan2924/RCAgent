# 04: 告警/任务/修复应用层关联组装与可解释模拟恢复校验

**What to build:** 告警归档、诊断任务与模拟修复模块全面消除 SQL `JOIN`，通过应用层批量查询清晰组装关联状态；管理员在确认模拟修复动作后，模拟恢复校验不再因单项样本缺失就丢弃全部已测数据，而是返回逐项指标的可解释判定明细（实测值、阈值、样本数、覆盖窗口与具体原因），并支持在观察窗口就绪后执行只读重查。

**Blocked by:** None (can start immediately).

**Status:** resolved

- [x] 将 `AlertReadMapper`、`RemediationMapper`、`VerificationMapper` 中的全部 SQL `JOIN` 拆分为单表查询 + 应用层 `IN (...)` 批量查询与 `Map` 组装，确保无 N+1 查询且保持原有排序、分页与权限语义。
- [x] 引入轻量 `RunIdentity(taskId, runId)` 并在 `alert/`、`task/`、`remediation/` 中展开单行多语句压缩排版，使任务领取、心跳续租、租约 fencing 与完成发布的代码清晰易读。
- [x] 将 `RecoveryObservation` 中针对 OTLP 投影标签（含 `otel_attribute_keys`）的选择逻辑收口至独立的 `MockMetricSelector`，保留 `OtlpAttributeIdentity` 对属性键规范化碰撞的防护并补充清晰示例注释。
- [x] 模拟恢复校验输出结构化 `List<CriterionResult>`（涵盖 `mock-orders` 与 `mock-gateway` 的请求增量、错误率、连接池等待数、连接池利用率及场景 revision 一致性，每项包含实测值、阈值、样本数、时间覆盖范围、`PASS/FAIL/INSUFFICIENT` 状态与原因）；总体结论由各条件归纳，部分条件数据不足时仍保留其余已获得的观测明细。
- [x] 提供模拟恢复校验的只读重查入口（仅重新查询入库指标样本并更新校验结论，绝不重复触发模拟修复控制动作）。
- [x] 测试覆盖告警/修复/校验的无 `JOIN` 批量组装、恢复校验正常恢复、未恢复、零请求、计数器重置、epoch/revision 变化、部分指标缺失时的 `CriterionResult` 明细保留，以及只读重查的幂等与安全边界。

## Answer

- 告警分页先取单表归档，再对本页非空且去重后的 taskId 一次 IN 查询并组装；缺失任务保留 null 状态。模拟动作通过 TaskMapper.completedRun 与单表报告存在性检查确认发布身份，不再调用 AgentMapper。插入仍保留 COMPLETED / completed_run / mock 服务条件。
- 校验登记按动作 UUID 每次扫描 100 条 APPLIED 记录，批量查询已有校验 ID，在 Java 求差集；唯一键与 ON CONFLICT DO NOTHING 保证重复扫描/并发登记安全。游标轮回，避免已登记前缀导致后续动作饥饿。
- RunIdentity 明确调度 runId 的租约 fencing 含义；保留 DiagnosticExecutor.execute(UUID, UUID) 及跨模块接口。三个包展开压缩排版，无新增运行依赖。
- MockMetricSelector 独立维护 OTLP 投影身份。每次批量读取 9 个指标序列，形成 8 条条件：两个服务各自 revision / requests / errorRatio，以及 pool.peakPending / pool.peakUtilization。缺样本、重置、epoch 或 revision 不匹配不宣称恢复，其他已完成条件及标量观测继续保留。
- API 兼容原 `criteria` 配置 JSON 字符串、`observations` JSON 字符串。后者保留原标量字段并新增 `criteria` 数组；响应另有可直接渲染的 `criterionResults` 数组。每项包含名称、服务、指标、观测值、阈值、样本数、状态和原因；共同观察窗口由响应 `start/end` 给出。请求增量阈值 0 表示必须严格为正，不是上限。
- 新增 `POST /api/tasks/{task}/verifications/{action}/recheck`，返回刷新后的校验列表。复用管理员 API 认证与 CSRF 保护；数据库条件同时约束 task/action、可重查状态和 ingestion grace，未就绪/其他任务/正在检查返回 409。只重读原持久化窗口，不移动窗口、不调用 MockControl、不重放动作；同样使用 claim token 与到期时间 fencing。
- 验证：`mvn -f backend/pom.xml test`：371 tests，0 failures，0 errors，0 skipped；`git diff --check` 通过；三份关联 Mapper 无 JOIN 的契约测试通过。新增覆盖批量去重组装、局部指标缺失保留、零请求、epoch、只读重查及 DTO 明细。既有恢复成功/失败、counter reset、revision、投影身份与任务租约测试均通过。
- 未进行真实故障演练、模拟控制调用、外部数据库集成或性能测试；未创建容器/卷。按照任务文件边界未修改 map.md、AgentMapper 或其他模块。
