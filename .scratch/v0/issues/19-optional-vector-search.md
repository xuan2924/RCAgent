# 19: 可选向量知识检索

**What to build:** 管理员独立配置 Embedding 后启用向量检索；未配置时仍可用关键词检索，Agent 无需改变工具接口。

**Blocked by:** 18 知识管理与关键词检索。

**Status:** ready-for-agent

Execution: resolved

- [x] 使用 PostgreSQL + pgvector，独立配置 Embedding 模型、向量维度及检索参数，不假定 DeepSeek 对话模型可生成向量。
- [x] 配置界面不回显密钥，记录模型与维度选择及变更后的已有知识处理策略。
- [x] 知识导入、更新、删除与向量索引一致，明确向量生成失败及待索引状态。
- [x] 未配置时关键词检索正常工作，配置后通过相同工具契约返回内容、来源和匹配信息。
- [x] 使用 Embedding 替身测试维度不匹配、失败、更新删除及空库；不以模型不可用静默伪造向量结果。

## Comments

- 已实现独立配置/有界LangChain4j Embedding、MyBatis/pgvector精确余弦检索、知识版本与配置代次失效、逐条领取/发布/重排、配置UI；见`docs/knowledge-vectors.md`、ADR0017。默认关闭，未完成索引明确报错而非伪空结果，关闭可回关键词。
- 后端全量测试及打包通过；前端88测试、类型检查、构建通过。Embedding与CAS使用替身，SQL使用解析/静态契约；未验证真实PG触发器/向量距离/竞争，未调用真实模型或启动容器。初审发现的配置切换伪空结果和重排HTTP响应问题已修正并补回归；修正后相关测试、打包、前端类型检查/定向测试/构建通过，双轴复审PASS。

## Answer

提交`90016cc`实现独立配置、版本隔离的pgvector精确检索与UI，`86d6ac5`修正审查问题。完成范围及配置/重建策略见`docs/knowledge-vectors.md`；审查见`docs/reviews/knowledge-vectors.md`。不把未执行的真实数据库/Embedding验证计为通过。
