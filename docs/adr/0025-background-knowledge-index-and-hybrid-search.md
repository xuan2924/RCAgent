# 后台批量向量化与历史参考检索

状态：已采纳，取代 [0017](0017-versioned-embedding-space.md) 与 [0020](0020-explicit-embedding-request-coordination.md)。

## 背景

V0 收官前的知识检索采用管理员逐条 `index-next` 与 `embedding_request` 执行账本：索引可用性取决于人工触发，单一 `RUNNING` 请求把“待索引/失败/超时”耦合进检索可用性，且外部超时后需要显式恢复。知识库规模与更新频率不需要这种逐条协调；管理员确认保存的知识应当自动沉淀为可检索的向量。

## 决策

- **后台批量索引**：`KnowledgeIndexWorker` 使用专用单线程调度器，每批最多 64 条，自动处理“当前配置版本下缺少该条目版本向量”的条目。待索引只是 `knowledge_vector` 中当前 `(entry_id, entry_version, configuration_version)` 的缺失，不引入第二份执行状态。删除 `index-next`、请求状态查询与手动恢复端点；`embedding_request` 表仅作为未使用的历史结构保留在不可变的 V1 基线中，应用 SQL 不再读写它。
- **发布围栏**：worker 在事务外调用 Embedding HTTP，发布事务按“配置行 → 知识条目行 → 向量行”加锁，复核配置版本、provider 身份与条目版本后才写入。配置变更持有同一配置行锁；条目更新/删除触发器删除旧向量。多实例可能重复推理，但条件发布保证幂等，旧版本结果不会落库。
- **重试**：进程内按条目版本记录失败次数与下次尝试时间，指数退避（5 秒起、上限 5 分钟）；重启后待索引条目自然重试。失败不写入检索结果，也不伪造向量。
- **固定向量空间**：`knowledge_vector.embedding` 固定为 `vector(1536)` 并建立 HNSW 余弦索引，应用层拒绝其他维度。配置空间变更（模型或 provider 身份）在同一事务显式清空全部旧向量并递增配置版本，由 worker 重建；仅修改阈值/开关时把现有向量迁移到新配置版本。检索只查询当前配置版本的向量，查询期间检测到配置版本变化即丢弃向量候选，绝不混用不同空间。
- **混合检索**：关键词路使用 `pg_trgm` GIN 索引上的 `ILIKE` 子串匹配（中文无需分词），标题权重 3、正文与来源各 1，最多 6 个词项、召回 20 条；向量路使用 HNSW 有序扫描并应用最低相似度。两路按 `(entryId, entryVersion)` 用 RRF(k=60) 融合，批量加载后复核当前版本。统计使用 PostgreSQL `COUNT(*)`。热点查询的查询向量进入 Caffeine 本地缓存（512 项、20 秒、键含配置版本与 provider 身份），避免重复付费推理；知识变更仍由融合后的版本复核与短 TTL 兜底。
- **降级可观测**：Embedding 未配置、provider 变化、索引未就绪、供应商失败/繁忙或查询超时都降级为纯关键词检索，并在 `KnowledgeSearch.Result.mode/degradedReason/indexCoverage` 中返回；数据库错误、取消与租约错误不降级为空结果。管理端状态返回 `COUNT(*)` 的 total/ready/pending 与最近批次、失败码，前端不再提供手动索引按钮。
- **历史参考边界**：重新开放只读 `search_knowledge`，其证据类型固定为 `REFERENCE`，不计作遥测观测，也不满足“每次运行至少一次真实观测查询”。报告校验要求 `CANDIDATES` 的原因与 `NO_ANOMALY_OBSERVED` 的观测至少引用一条有内容的观测查询；只引用知识结果的结论以 `REPORT_SUPPORT_MISSING`/`REPORT_OBSERVATION_REFERENCE_INVALID` 拒绝，运行时在尚无观测查询时直接以 `AGENT_NO_QUERY` 拒绝。

## 取舍

- 后台自动索引减少人工步骤，但索引完成前只有关键词召回；管理端明确展示 pending 与降级原因，不把未索引条目当作语义检索已覆盖。
- 失败重试状态只在进程内保存，多实例部署会重复推理；换来无需新增执行账本，且发布幂等。
- 固定 1536 维牺牲模型可替换性，换取基线 schema、HNSW 索引与向量列类型稳定；更换模型必须显式重建。
- 本地 Caffeine 缓存不跨实例共享，且最多 20 秒可能复用同一查询向量；它只缓存查询向量而非知识正文或最终排名，不改变正确性边界。
