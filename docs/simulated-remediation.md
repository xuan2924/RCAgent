# 人工确认的预定义模拟修复（票20）

## 已实现边界

只支持`RESTORE_MOCK_OUTPUT`：调用独立Mock源现有`POST /api/mock/phase`，固定设置NORMAL，影响该源后续mock-orders及mock-gateway模拟帧；绝不执行模型建议、脚本、宿主Shell、SSH或真实环境命令。工作区默认网络none且不持有控制凭证；可选按目标联网仅限批准的公网443，不允许内网Mock控制端点。没有自动执行报告命令或绕过此入口的工具。

新生成报告的建议包含action/risk/target/steps/commandExamples/preconditions/rollback；命令示例不适用时为空数组。旧报告仍可读，缺失字段显示历史缺失，不能被新运行继续发布为完整建议。报告与子报告均只显示文本，不附带命令执行按钮。

## 启用（用户操作，本文不授权执行）

- 核心部署默认`RCAGENT_MOCK_CONTROL_URL`为空：无控制调用。
- 使用已有mock profile时，由用户设置`RCAGENT_MOCK_CONTROL_URL=http://mock-source:8091/`及独立`MOCK_CONTROL_TOKEN`，后端与Mock源共享该控制凭证；它不得与采集Token相同。独立运行可用受控本地地址，必须是HTTP(S)源根路径且无userinfo/query/fragment。
- HTTP仅用于可信本机/Compose网络；跨主机使用HTTPS与访问控制，不能指向真实业务控制端点。端点由部署控制，不接受Agent或页面提供地址；密钥不通过页面/API回显。
- 诊断任务须针对mock-orders或mock-gateway且有COMPLETED对应的已发布报告。详情面板读取源当前epoch/revision/phase，只有POOL_TIMEOUT阶段允许确认。源已经NORMAL并不代表恢复验证完成。

## 确认与审计

`GET /api/tasks/{task}/remediations/catalog`给出固定动作、目标、资格及当前源版本；未配置/不适用时不访问源。`POST .../remediations/restore-mock`业务参数为`requestId/runId/sourceEpoch/expectedRevision/confirmed`，没有可执行的command/host/phase字段（额外字段不参与执行），真实身份取认证Principal，变更须通过会话认证及CSRF。审批绑定源/报告身份；任一变化需要重新核对。`GET .../remediations`返回最近50条记录，包含动作、目标、确认人、报告运行、源版本、时间、状态与原动作回执。

持久化`V9__simulated_remediation.sql`中的意图之后才调用模拟器。事务内不执行HTTP。请求ID重用且参数不同拒绝；相同ID只查询原结果，无论APPLIED/REJECTED/EXECUTING/UNCERTAIN都不重放。另一ID对同一epoch/revision，在前项执行中/已执行/不确定时受唯一约束阻止，不能通过连续点击绕过。明确REJECTED可在新确认下使用新ID再试。

每实例最多2个控制请求，无等待队列；连接2秒、整个请求5秒、响应最多16KiB，无重定向/自动重试。固定POST正文远小于Mock的4096字节限制并有Content-Length。成功回执必须匹配请求ID、epoch、NORMAL和预期递增revision；未知响应、异常或超时记UNCERTAIN，不泄露远端异常内容或凭证。

## 状态不等价

- EXECUTING：确认意图已保存，尚未保存确定回执。超过30秒或重启后仍未完成时，持久化deadline驱动视图显示UNCERTAIN，不产生自动新执行。
- APPLIED：原模拟动作获得有效回执。回执的appliedState与currentState保留，后者可能已不同。**不表示数据就绪或模拟恢复成功**。
- REJECTED：源明确拒绝或已知未发送，不是已执行。
- UNCERTAIN：不能判断副作用是否发生；先核对源及动作记录，不盲重放。数据库在HTTP后失联也可能留下EXECUTING，之后按deadline显示不确定。

恢复数据继续走既有Collector/Kafka/ClickHouse/Prometheus路径。观察窗口内的恢复判断已由独立观测校验实现（见observation-recovery.md）；不能用动作状态替代。再次模拟故障必须由用户另行操作；此实现没有故障注入按钮或自动回滚到故障阶段。

## 验证

确定性Mock控制/存储/HTTP替身覆盖确认拒绝、匹配成功、重复请求、源变化、真实目标拒绝、超时/错误回执及竞争丢失；SQL解析检查已发布运行绑定、唯一意图和中断状态；MVC检查认证、CSRF及真实身份；UI检查空记录、配置缺失、参数变化清除同意、失败保持请求ID以及执行/恢复区分。

未启动任何服务或容器、未切换实际模拟源阶段、未执行真实故障或完整修复流程；SQL契约不等同真实PG并发与迁移验证。完整模拟修复效果仍由用户验收。
