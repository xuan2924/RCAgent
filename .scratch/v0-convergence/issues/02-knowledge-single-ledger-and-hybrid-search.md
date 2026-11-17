# 02: 业务表去外键、单请求表向量协调与混合检索降级

**What to build:** 数据库业务表不再使用物理外键约束，知识库与向量检索不再使用 SQL 多表 `JOIN` 或四重锁叠加；管理员触发向量生成由单一请求表保证幂等与唯一在途并在同事务原子发布向量；Agent 与运维人员在知识库存在待处理或失败向量、或外部 Embedding 服务超时/未配置时仍可正常检索知识，通过多词相关性召回与已就绪向量余弦相似度的内存 RRF 融合获得可解释参考结果。

**Blocked by:** None (can start immediately).

**Status:** ready-for-agent

- [ ] 新增增量迁移 `V18`（不篡改已发布的 `V1–V17`），动态移除全部业务表的 `FOREIGN KEY` 约束（保留 Spring Session 框架内部表说明），清理 `workspace_network` 表，移除 `knowledge_vector` 的 `claim_token`、`lease_until` 与 `INDEXING` 状态，调整 `embedding_request` 以记录目标条目版本与精简状态（`RUNNING | READY | FAILED | STALE | NO_PENDING | UNCERTAIN`）。
- [ ] 删除 `RedisEmbeddingCoordination`，将 `EmbeddingMapper` 中的多表 `JOIN` 全部拆分为单表查询与应用层批量组装；向量生成完成后的发布事务在锁住请求行与配置行后，原子核验请求仍处于有效 `RUNNING` 且条目版本/配置版本未变，同事务完成 `knowledge_vector` upsert 与请求终结；显式恢复仅将超时请求标为 `UNCERTAIN`，阻止迟到结果发布。
- [ ] 公开修订 ADR0017/ADR0020 的可用性与协调取舍：删除知识检索时对全库 `pending/indexing/failed > 0` 的 409 阻断；为查询向量分配独立的短 HTTP 超时预算（2–3 秒真实绑定底层连接与读取超时），当未配置、超时、繁忙或空间不匹配时自动降级为关键词检索并明确返回 `mode`、`indexCoverage` 与 `degradedReason`。
- [ ] 拆分管理列表分页（按更新时间排序）与检索词汇候选召回（支持有限多词切分、标题命中加权与正文命中计数的相关性排序）；对词汇候选与已就绪向量候选在应用层按统一条目版本执行纯函数 RRF（`k=60`）融合排序，返回前复核版本一致性，不再将 RRF 分数误标为余弦相似度。
- [ ] 测试覆盖业务无外键与无 SQL `JOIN` 组装、同 `requestId` 幂等重放、迟到结果被发布栅栏拦截、配置或知识更新使在途结果转 `STALE`、全 `PENDING`/部分 `FAILED` 不阻断检索、多词与错误码召回、查询向量超时降级及 RRF 稳定排序。
