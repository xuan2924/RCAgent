# 06: Redis协调管理员触发的向量生成

**What to build:** 单管理员重复点击、多标签页或请求重试不会无控制地同时启动向量生成；处理中、忙碌、失败与需重试在界面可区分，旧调用不会发布过时结果。

**Blocked by:** 05 — Redis接入采集入口限流。

**Status:** resolved

- [x] 复用既有Redis主依赖实现短期执行协调，明确范围、拥有者标识、TTL、到期及拥有者条件释放规则。
- [x] 不预设多管理员；覆盖单管理员并发请求、请求中断、执行超时、协调过期和迟到完成。
- [x] PostgreSQL继续保存索引事实并核对知识版本、配置版本与结果归属；Redis不成为结果事实源。
- [x] 对现有领取令牌、租约、INDEXING恢复机制逐项说明保留或替代理由；仅在替代方案覆盖同等故障语义时删除，不遗留职责重复的两套互斥。
- [x] 处理Redis失败、锁到期而旧调用仍存活及配置变化场景，不能仅凭获得新锁推断旧副作用不存在；明确忙碌、过期与重试的用户语义。
- [x] 同步接口、界面和回归，防止旧结果覆盖新知识或配置；不隐式启动后台付费批处理。

## Final integration

前端交接b0f4285与认证恢复修复a6aa60d已整合；保留requestId/version跨SPA登录路由和面板重挂，401/403不清除不确定身份，旧响应不能清除新意图。完整刷新后不保证客户端意图保留，此限制已披露；服务端持久请求事实不受影响。

父级在0bcd25b执行完整后端365项、前端135项、类型检查、样式契约、生产构建及部署静态5项，全部通过。独立复审确认发布/账本一致性、移除终生上限、认证重试身份三个发现均关闭。真实PG事务竞争、Redis原子执行及冷启动仍待16授权，不以替身冒充。

下方历史Answer中的前端待办为当时进度，已由本节整合证据关闭。
- [x] 若改变既有架构决策则显式记录原因与新保证；真实验证由第16票使用模型测试替身执行，不调用付费模型。

## Decisions

- 2026-02-23: worker认领；测试边界经supervisor确认。EmbeddingService/Controller公开操作，DB/model/Redis边界替身覆盖并发、过期、迟到、配置修改；不调用付费模型。05完成后实施。

- supervisor批准最小PG请求身份记录及requestId API变更。V17新表必要性：当前向量行不能保存已删除知识、NO_PENDING及历次生成请求的重放结果。旧迁移完全保留。原实施设置记录上限10000且满时拒绝新ID（已被下述独立审查纠正，非当前契约）；记录不自动删除，避免旧重试重复付费。
- Redis复用05主依赖，一个固定Key、随机拥有者、60秒TTL、Lua条件释放；TTL为现有模型30秒超时两倍。进程内仅1在途容量护栏保持到实际返回，不作为持久状态机。
- PG知识/配置版本、claim_token及60秒发布租约保留，作用为结果fencing；过期INDEXING自动领取取消，改显式retry-failed恢复。请求ledger用于幂等及未知副作用阻断，不后台调度、不续租。Redis过期不代表旧付费调用不存在。
- 同ID同version重放状态/结果，不推进下一条；同ID不同version拒绝。BUSY未受理不写请求记录。配置变更不删除旧请求事实。API和UI精确契约已发送父级转前端lane，详见knowledge-vectors.md；本worker不修改frontend。

## Answer

- 后端、V17迁移、部署复用及文档/ADR0020已实现。06维持claimed，唯一未勾选项是前端lane契约集成证据；父级获得前端测试证据后再resolve，不以本后端测试冒充界面完成。
- TDD：必填ID先编译RED→Controller4项GREEN；并发另一标签页测试先失败→本地护栏GREEN；Redis失效/迟到及请求重放测试先RED→协调和PG请求记录GREEN。
- 最终目标命令 `mvn -f backend/pom.xml -Dtest=EmbeddingServiceTest,EmbeddingControllerTest,EmbeddingPersistenceTest,RedisEmbeddingCoordinationTest,ApplicationWiringTest test`：29项通过；完整 `mvn -f backend/pom.xml test`：342项通过；`mvn -f backend/pom.xml -DskipTests package`通过；deployment静态5项通过；git diff --check通过。
- 覆盖响应丢失同ID重放、重启替身、同ID版本冲突、不同ID并发、Redis故障/到期、迟到结果、请求中断、显式恢复、SQL条件发布及知识更新/删除替身；真实PG迁移/竞态和Redis Lua原子执行均未验证，留16授权，绝不调用付费模型。
- 资源：本worker未创建或启动任何容器/镜像/卷，无此类待清理资源；仅当前backend/target构建验证产物和本次临时日志。活跃worktree由父级整合审查后移除，未触碰其他worktree或开发数据。
- 已读取code-review技能，未擅自启动子代理；父级需按Standards/Spec两轴独立审查03–06，重点检查PG请求事务/fencing、过期恢复及部署镜像空卷权限。原10000请求终生上限决策已被独立审查否定并删除；不宣称exactly-once远端费用。

## Decisions — 独立审查纠正

- 按父级批准删除任意10000请求终生熔断及requestCount全表计数。原限制会永久阻断正常索引、NO_PENDING也耗配额，不符合用户需求，不能以“明确限制”宣称原决策正确。ledger是持久业务事实，按requestId唯一索引读取、每行有界；总存储随显式请求增长，未实施自动保留策略，不新增归档框架/端点，不自动删除记录。契约唯一删项为EMBEDDING_REQUEST_HISTORY_FULL，已通知父级。
- 修复忽略finishRequest条件更新行数的问题。请求租约可能先于向量租约到期：先完成向量条件更新，再在同一事务锁定请求行并实时复核租约；请求终结非一行即抛EMBEDDING_RETRY_REQUIRED使整个事务回滚。该错误不再进入第二次FAILED终结。向量complete/fail零行明确记录STALE；NO_PENDING也检查请求终结行数。保留全部历史迁移。

## Answer — 审查修复证据

- RED：新增READY/STALE/失败终结零行、NO_PENDING零行及fail零行测试，旧实现3项失败。GREEN：目标30项通过；完整backend346项通过（0失败/错误/跳过）。
- 新增锁等待越过请求租约的边界替身：RETRY_REQUIRED终结零行必须回滚且不能再FAILED终结；SQL契约验证MATERIALIZED FOR UPDATE后使用locked.lease_until与clock_timestamp比较。事务管理器替身验证回滚调用及仅admission提交，不声称已在真实PG验证锁竞争。
- 命令：`mvn -f backend/pom.xml -Dtest=EmbeddingServiceTest,EmbeddingPersistenceTest,EmbeddingControllerTest,RedisEmbeddingCoordinationTest test`；`mvn -f backend/pom.xml test`。前端由其他lane集成，此次无frontend修改。
- 本次未启动任何服务或付费模型、未创建容器/镜像/卷；只有backend/target验证产物及临时日志，日志交付前清理。活跃worktree继续交父级整合后定向清理。
