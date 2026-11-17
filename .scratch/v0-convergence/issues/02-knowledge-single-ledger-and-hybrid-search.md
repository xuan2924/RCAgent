# 02: 业务表去外键、单请求表向量协调与混合检索降级

**What to build:** 数据库业务表不再使用物理外键约束，知识库与向量检索不再使用 SQL 多表 `JOIN` 或四重锁叠加；管理员触发向量生成由单一请求表保证幂等与唯一在途并在同事务原子发布向量；Agent 与运维人员在知识库存在待处理或失败向量、或外部 Embedding 服务超时/未配置时仍可正常检索知识，通过多词相关性召回与已就绪向量余弦相似度的内存 RRF 融合获得可解释参考结果。

**Blocked by:** None (can start immediately).

**Status:** resolved

- [x] 新增增量迁移 `V18`（不篡改已发布的 `V1–V17`），动态移除全部业务表的 `FOREIGN KEY` 约束（保留 Spring Session 框架内部表说明），清理 `workspace_network` 表，移除 `knowledge_vector` 的 `claim_token`、`lease_until` 与 `INDEXING` 状态，调整 `embedding_request` 以记录目标条目版本与精简状态（`RUNNING | READY | FAILED | STALE | NO_PENDING | UNCERTAIN`）。
- [x] 删除 `RedisEmbeddingCoordination`，将 `EmbeddingMapper` 中的多表 `JOIN` 全部拆分为单表查询与应用层批量组装；向量生成完成后的发布事务在锁住请求行与配置行后，原子核验请求仍处于有效 `RUNNING` 且条目版本/配置版本未变，同事务完成 `knowledge_vector` upsert 与请求终结；显式恢复仅将超时请求标为 `UNCERTAIN`，阻止迟到结果发布。
- [x] 公开修订 ADR0017/ADR0020 的可用性与协调取舍：删除知识检索时对全库 `pending/indexing/failed > 0` 的 409 阻断；为查询向量分配独立的短 HTTP 超时预算（2–3 秒真实绑定底层连接与读取超时），当未配置、超时、繁忙或空间不匹配时自动降级为关键词检索并明确返回 `mode`、`indexCoverage` 与 `degradedReason`。
- [x] 拆分管理列表分页（按更新时间排序）与检索词汇候选召回（支持有限多词切分、标题命中加权与正文命中计数的相关性排序）；对词汇候选与已就绪向量候选在应用层按统一条目版本执行纯函数 RRF（`k=60`）融合排序，返回前复核版本一致性，不再将 RRF 分数误标为余弦相似度。
- [x] 测试覆盖业务无外键与无 SQL `JOIN` 组装、同 `requestId` 幂等重放、迟到结果被发布栅栏拦截、配置或知识更新使在途结果转 `STALE`、全 `PENDING`/部分 `FAILED` 不阻断检索、多词与错误码召回、查询向量超时降级及 RRF 稳定排序。

## Answer

- V18 动态删除当前业务 schema 外键，保留 Spring Session 内部外键；删除 workspace_network，不修改 workspace_operation 或 V1–V17。knowledge_vector 仅保存已发布向量，更新/删除触发器删除旧向量；不存在当前版本即待索引。
- 删除 Redis 协调、本地生成信号量及向量第二账本。embedding_request 保留请求身份、目标版本、actor、错误和开始/完成时间，RUNNING 部分唯一索引约束唯一在途。发布在配置/请求/知识行锁保护的同一短事务内验证并终结；终结零行回滚，超时或显式恢复后的迟到结果不发布。
- Mapper 不使用 JOIN；已发布版本与知识版本在 Java 中关联，检索 Top-20 候选最终通过 IN 查询加载并复核版本。管理列表分页与最多 6 词项的相关性召回分离，Java 纯函数 RRF(k=60) 去重、融合与稳定排序。
- 查询推理独立使用 2.5 秒连接/完整响应预算，不重试；未配置、繁忙、超时、供应商或空间不可用显式降级 KEYWORD。HYBRID_RRF/KEYWORD 均披露覆盖率和降级原因；数据库、取消/租约错误不会被伪装为空库。Result 保留四参数兼容构造器。
- 参数说明：正文/来源各命中词项计 1、标题计 3；RRF 候选各最多 20；60 秒请求恢复阈值；pending 统一代表缺少当前版本已发布向量，FAILED/INDEXING 不再作为第二套向量状态计数。失败条目通过新的显式 requestId 重试，旧 ID 永不自动重放。
- ADR0017/0020 显式标记原决策为历史并补充本次取舍。未引入新依赖；查询专用 HTTP 适配器是因为现有 agent/BoundedModelHttp 固定 5 秒连接预算，且 agent 模块不在本票修改边界。

### Verification

- `mvn -f backend/pom.xml test`：**362 tests，0 failures / 0 errors / 0 skipped**，包含 `ApplicationWiringTest` 的 3 项测试。
- `git diff --check`：通过。
- 测试覆盖请求重放、恢复/超时迟到响应、版本变更/删除、终结回滚、无候选与并发删除区别、输入向量验证、查询降级、数据库/租约错误传播、RRF 去重稳定排序、批量加载后版本不一致、SQL 参数化与增量迁移契约。
- PostgreSQL/pgvector 实际迁移、真实数据库锁竞态及供应商网络超时未执行；Mapper 解析/确定性替身不是这部分集成验证的替代。没有启动服务、Docker 容器或故障演练，无一次性资源需要清理。

### Integration notes

- **与 Ticket03 一起集成后再运行 V18**：V18 按约定移除 workspace_network，旧工作区网络代码仍依赖该表。
- IndexResult 新账本状态 `RUNNING` / `UNCERTAIN` 需前端 embedding.ts/EmbeddingPanel.vue 同步展示并保留 RUNNING 请求身份；状态面板 executionState 暂保留 `IDLE` / `PROCESSING` / `RETRY_REQUIRED` 标签。已通知 rcagent-lead，由前端票处理（本票禁止修改 frontend/）。
- 未改 map.md（按任务精确边界要求）。
