# 可选向量知识检索（票19）

## 配置与操作

1. 部署端单独设置`RCAGENT_EMBEDDING_BASE_URL`（HTTPS、按提供方要求包含`/v1`）、`RCAGENT_EMBEDDING_API_KEY`。不继承DeepSeek对话配置；密钥不入业务表、不通过API/页面回显。配置数据将发送给该受信任提供方，先确认其数据处理政策。
2. 诊断配置页“可选语义检索”选择模型、维度1–2000（默认1536）、最低余弦相似度[-1,1]（默认0.2），显式确认后启用。默认模型名称`text-embedding-3-small`只是可编辑选项，不自动调用；提供方必须支持OpenAI兼容embeddings及指定维度。
3. 每次“建立下一条索引”只处理一个待索引条目，需要重新确认。进度包含PENDING/INDEXING/READY/FAILED。管理员生成由Redis单执行门禁和本地1个在途请求保护；模型客户端总计最多2个请求（含搜索），无排队，30秒请求期限、零SDK重试、请求1MiB/响应256KiB上限。
4. 失败不伪造向量，不静默回落关键词；通过“重排失败条目”显式重试。进程中断的INDEXING条目60秒后进入需显式恢复状态，不再自动领取；重排会清除旧领取令牌，且不会自动调用模型。没有自动批量调用或无限重试。
5. 每次保存配置都会增加版本并将所有向量置PENDING（包括关闭或只改变阈值），原始知识不删除。部署端点变化或`RCAGENT_EMBEDDING_SPACE_ID`改变后，必须重新保存并重建；提供方在相同URL/模型名下更换模型空间时，管理员须变更space-id或重新保存。凭证正常轮换不强制改变空间。

## 一致性与搜索语义

`V8__knowledge_vectors.sql`启用pgvector；配置、向量、生成状态与审计使用MyBatis/PostgreSQL。现有Compose已使用pgvector 0.8.0/PG17，无新增主依赖。知识INSERT/UPDATE触发器与原文变更同事务失效，删除FK级联；报告显式入库走相同路径。生成在事务外执行，发布绑定知识版本、配置版本、领取令牌及锁后实时租约检查，不能复活被删除条目或覆盖新版本。

使用无固定维度的`vector`列容纳配置切换，查询通过物化CTE先筛选当前代次/维度/知识版本再计算距离。向量须维度匹配、非零、全有限；单位化防止浮点范数溢出，按`1 - cosine_distance`精确排序，来源/知识版本/分数语义及hasMore保留。分数不是诊断置信度，也不能将知识作为当前任务观测证据。检索最多5项，与关键词共享`KnowledgeSearch`和`search_knowledge`契约；知识管理列表仍采用字面子串，以便不依赖模型维护条目。

启用期间只要有待索引/处理中/失败条目，返回`KNOWLEDGE_INDEX_NOT_READY`，不把部分索引伪装成完整搜索或空库；空库不请求模型。查询期间配置改变返回冲突。可关闭向量检索立即使用关键词，关闭不调用Embedding。pgvector距离SQL设5秒超时；未进行吞吐或大库性能验证，不声称已提供近似索引性能。

## 接口

认证会话和CSRF保护所有变更，真实Principal写审计：

- `GET /api/knowledge/embedding`：非秘密配置及总体索引状态。
- `PUT /api/knowledge/embedding`：`version/enabled/model/dimensions/minimumScore/confirmed`，CAS保存并失效旧索引。
- `POST /api/knowledge/embedding/index-next`：`version/confirmed/requestId`，requestId为必填UUID，返回下述状态和可空entryId；失败返回明确错误并置FAILED（仍拥有有效租约时）。
- `POST /api/knowledge/embedding/retry-failed`：`version/confirmed`，重排本配置的失败项和已过期INDEXING，不自动执行模型；存在仍有效的请求返回409 EMBEDDING_BUSY。

## 验证边界

使用Embedding替身验证空库、错误维度/非有限/零向量、生成失败、知识更新/删除后拒绝旧结果、配置空间切换、关键词回退、匹配契约；MVC检查认证/CSRF及身份；前端检查零值、空库、失败、确认重置及单次索引。SQL解析/静态契约及CAS替身不等于真实PostgreSQL触发器、pgvector距离、锁竞争或迁移验证；未启动服务/容器、未调用真实Embedding。

一手资料：pgvector 0.8.0 README https://github.com/pgvector/pgvector/blob/v0.8.0/README.md（`vector`变维列、`<=>`、精确搜索、非有限/零向量语义）；LangChain4j 1.23.0现有本地SDK签名确认OpenAiEmbeddingModel支持dimensions、maxRetries和HttpClientBuilder。

## 单管理员生成协调与请求重试

- Redis只保存一个部署级Key `rcagent:embedding:generation`，随机UUID拥有者，SET NX PX 60000，释放必须GET匹配后DEL（同一Lua）。TTL为客户端30秒请求期限的两倍，不续租；Redis到期不是允许重放未知付费副作用的依据。
- 本地1个在途护栏直到调用实际返回才释放，即使Redis到期也不能在同进程重新并发调用。Redis获得失败返回409 `EMBEDDING_BUSY`；连接/脚本失败返回503 `EMBEDDING_COORDINATION_UNAVAILABLE`。模型前后均检查拥有者，发布继续通过PG知识版本、配置版本、claim_token及实时租约fencing。
- V17新增最小`embedding_request`持久记录，以requestId绑定配置版本和结果。已有knowledge_vector只保存每条知识当前版本，无法保存NO_PENDING、已删除知识或上一条成功请求的重放结果，因此不足以承担HTTP幂等。
- 请求记录无自动删除（否则旧ID可能再次付费）；总存储随显式请求增长，未实施自动保留策略。每行数据有界，使用requestId唯一索引读取，不为请求历史全量计数或设置终生熔断。配置变化不删除记录，同ID不同version返回409 `EMBEDDING_REQUEST_CONFLICT`。记录不含知识正文、模型向量或秘密。
- GET状态增加`executionState: IDLE | PROCESSING | RETRY_REQUIRED`，来自PG而非Redis。counts仍为当前配置的pending/indexing/ready/failed；配置修改使向量PENDING，但旧PROCESSING请求继续阻止新调用直到结束或显式过期恢复。

`index-next`的200响应为`{state,entryId}`：READY已发布；NO_PENDING无待处理；STALE版本/归属变化未发布；PROCESSING同ID仍在执行；RETRY_REQUIRED过期/不确定；FAILED同ID失败缓存。除PROCESSING外均不可用该ID触发新调用。首次模型失败返回409 `EMBEDDING_GENERATION_FAILED`，同ID再请求读取FAILED；若租约已经过期则读取RETRY_REQUIRED。缺少/非法requestId返回400 INVALID_REQUEST。

前端每次新的显式生成点击创建UUID，网络中断/503或PROCESSING轮询重用同ID，不能自动换ID推进下一条。未受理BUSY可稍后同ID重试。其他过期请求阻塞新ID时409 `EMBEDDING_RETRY_REQUIRED`；管理员确认后POST retry-failed `{version,confirmed:true}`，204后刷新状态，再次显式生成才创建新ID。
显式恢复可能遇到旧远端请求仍在执行，不能保证供应商exactly-once或撤销费用；旧结果因token/版本/租约检查不能覆盖新结果。没有后台付费批处理。

第16票需用测试模型验证V17真实PG事务/唯一索引、Redis拥有者条件释放与TTL、进程重启及迟到结果；本票仅离线契约和边界替身，不声称已验证这些真实竞态。

审查修正：请求终结与向量更新必须同一事务提交；请求行锁等待之后重新检查实时租约，终结零行则整笔回滚并返回EMBEDDING_RETRY_REQUIRED，不能出现向量READY但请求仍PROCESSING的半提交。
