# 可选向量知识检索（票19）

## 配置与操作

1. 部署端单独设置`RCAGENT_EMBEDDING_BASE_URL`（HTTPS、按提供方要求包含`/v1`）、`RCAGENT_EMBEDDING_API_KEY`。不继承DeepSeek对话配置；密钥不入业务表、不通过API/页面回显。配置数据将发送给该受信任提供方，先确认其数据处理政策。
2. 诊断配置页“可选语义检索”选择模型、维度1–2000（默认1536）、最低余弦相似度[-1,1]（默认0.2），显式确认后启用。默认模型名称`text-embedding-3-small`只是可编辑选项，不自动调用；提供方必须支持OpenAI兼容embeddings及指定维度。
3. 每次“建立下一条索引”只处理一个待索引条目，需要重新确认。进度包含PENDING/INDEXING/READY/FAILED。每实例最多2个模型请求，无排队，30秒请求期限、零SDK重试、请求1MiB/响应256KiB上限。
4. 失败不伪造向量，不静默回落关键词；通过“重排失败条目”显式重试。进程中断的INDEXING条目60秒后可重新领取。没有自动批量调用或无限重试。
5. 每次保存配置都会增加版本并将所有向量置PENDING（包括关闭或只改变阈值），原始知识不删除。部署端点变化或`RCAGENT_EMBEDDING_SPACE_ID`改变后，必须重新保存并重建；提供方在相同URL/模型名下更换模型空间时，管理员须变更space-id或重新保存。凭证正常轮换不强制改变空间。

## 一致性与搜索语义

`V8__knowledge_vectors.sql`启用pgvector；配置、向量、生成状态与审计使用MyBatis/PostgreSQL。现有Compose已使用pgvector 0.8.0/PG17，无新增主依赖。知识INSERT/UPDATE触发器与原文变更同事务失效，删除FK级联；报告显式入库走相同路径。生成在事务外执行，发布绑定知识版本、配置版本、领取令牌及锁后实时租约检查，不能复活被删除条目或覆盖新版本。

使用无固定维度的`vector`列容纳配置切换，查询通过物化CTE先筛选当前代次/维度/知识版本再计算距离。向量须维度匹配、非零、全有限；单位化防止浮点范数溢出，按`1 - cosine_distance`精确排序，来源/知识版本/分数语义及hasMore保留。分数不是诊断置信度，也不能将知识作为当前任务观测证据。检索最多5项，与关键词共享`KnowledgeSearch`和`search_knowledge`契约；知识管理列表仍采用字面子串，以便不依赖模型维护条目。

启用期间只要有待索引/处理中/失败条目，返回`KNOWLEDGE_INDEX_NOT_READY`，不把部分索引伪装成完整搜索或空库；空库不请求模型。查询期间配置改变返回冲突。可关闭向量检索立即使用关键词，关闭不调用Embedding。pgvector距离SQL设5秒超时；未进行吞吐或大库性能验证，不声称已提供近似索引性能。

## 接口

认证会话和CSRF保护所有变更，真实Principal写审计：

- `GET /api/knowledge/embedding`：非秘密配置及总体索引状态。
- `PUT /api/knowledge/embedding`：`version/enabled/model/dimensions/minimumScore/confirmed`，CAS保存并失效旧索引。
- `POST /api/knowledge/embedding/index-next`：`version/confirmed`，返回READY/STALE/NO_PENDING和可空entryId；失败返回明确错误并置FAILED（仍拥有有效租约时）。
- `POST /api/knowledge/embedding/retry-failed`：`version/confirmed`，重排本配置的失败项，不自动执行模型。

## 验证边界

使用Embedding替身验证空库、错误维度/非有限/零向量、生成失败、知识更新/删除后拒绝旧结果、配置空间切换、关键词回退、匹配契约；MVC检查认证/CSRF及身份；前端检查零值、空库、失败、确认重置及单次索引。SQL解析/静态契约及CAS替身不等于真实PostgreSQL触发器、pgvector距离、锁竞争或迁移验证；未启动服务/容器、未调用真实Embedding。

一手资料：pgvector 0.8.0 README https://github.com/pgvector/pgvector/blob/v0.8.0/README.md（`vector`变维列、`<=>`、精确搜索、非有限/零向量语义）；LangChain4j 1.23.0现有本地SDK签名确认OpenAiEmbeddingModel支持dimensions、maxRetries和HttpClientBuilder。
