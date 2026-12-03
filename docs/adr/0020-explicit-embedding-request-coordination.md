> **已被 ADR 0025 取代，以下为历史设计。** `embedding_request` 执行账本与手动请求协调已删除，该表也已从现行 V1 schema 移除；现行方案见 [0025](0025-background-knowledge-index-and-hybrid-search.md)。

# 向量生成按显式请求身份协调，未知副作用不自动重放

## 0025 之前的方案（历史）

删除早期的 Redis 锁、本地生成信号量以及 `knowledge_vector` 的状态/租约列，收敛为以 `embedding_request` 作为唯一执行与幂等账本：记录目标条目/配置版本、actor、错误码与起止时间；保留历史 `requestId`，并用部分唯一索引确保全局最多一个 `RUNNING` 请求（状态集合：`RUNNING`、`READY`、`FAILED`、`STALE`、`NO_PENDING`、`UNCERTAIN`）。

接受请求在配置行锁保护的短事务中查询已发布版本和知识版本，选择缺失向量条目并落库请求；外部 Embedding HTTP 调用在事务外执行。发布事务按配置行、请求行、知识行的顺序加锁，确认请求仍为 `RUNNING` 且目标条目与配置版本一致后，原子 upsert 向量并终结请求（更新 0 行则回滚）。配合知识更新/删除触发器，在无物理外键下防止发布孤儿或过期向量。

60 秒开始时间阈值仅用于显式恢复与拒绝超时发布，不做自动续租或后台重领。管理员显式恢复将超时 `RUNNING` 标为 `UNCERTAIN`，迟到响应无法再发布；新显式请求可重新触发缺失或失败条目（不复用旧 `requestId`）。

## 历史演进说明

早期曾引入 Redis 60 秒拥有者锁 + 本地信号量 + `knowledge_vector` 租约与 `embedding_request` 双账本（另曾误加 10000 次终生熔断，后经审查移除）。由于多账本在外部超时后容易状态分叉，V0 收官阶段已全部简化并统一到上述单账本方案。
