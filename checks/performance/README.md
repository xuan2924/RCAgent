# 持续 HTTP 接入与查询性能脚本（尚未实测）

本目录交付脚本，不授权执行负载。仅进行了无网络纯函数测试、语法检查及 Compose 静态配置检查，**未测吞吐或延迟**。真实模型与故障演练不属于本脚本；测试只生成 INFO 日志。

## 设计与边界

使用 Node 内置 fetch（建议与前端工具链一致的 Node 24；本次静态验证为24.9.0），不引入负载框架依赖或第二套后端 Worker。需要 Bash、Docker Compose。按固定目标请求速率持续派发两条独立通道（接入、查询），分别限制并发；调度迟到或并发已满则记录 skipped，不累积无限队列或补发突发请求。请求超时10秒，不自动重试不确定接入。

响应202仅计为 Kafka 已确认接收，**不是 ClickHouse 持续落库吞吐**。查询走管理员实际 `/api/logs`，记录成功、失败、空结果及全部尝试（含失败）的延迟直方图上界。空数据不解释为健康/恢复；查询可以在入库追赶期间返回空。需结合 Kafka lag、ClickHouse 行数与资源监控人工记录真正端到端吞吐；脚本不把一次批量接收数冒充持续吞吐。

## 授权后由操作者执行

以下命令是操作说明，开发者未执行。使用新 RUN ID 和独立凭证文件，不得复用开发环境 `.env`。一组运行同时只开一个脚本；确认端口未被开发环境使用。`-p rcagent-perf-<run>` 覆盖Compose顶层项目名，所有命名卷和本地构建镜像归属独立项目；不启动 mock 或观测 profile。服务镜像、资源和必要依赖直接复用根 `compose.yml`，无需维护漂移的第二份拓扑。

```bash
export PERF_RUN=trial-001
export PERF_PORT=18080
cp .env.example ".env.perf-$PERF_RUN"
# 手动编辑该文件：独立数据库/接入凭证、独立管理员BCrypt哈希；密钥不要粘贴到命令行历史。
# 模型密钥保持空；脚本也强制覆盖为空。使用安全外部配置提供秘密。
bash checks/performance/environment.sh check  # 仅静态校验，不启动任何服务

# 仅在获得本次性能测试授权后：
export PERF_AUTHORIZED=yes
bash checks/performance/environment.sh up
# 按部署文档确认服务就绪；不要用重建开发环境解决失败。
export PERF_PROJECT="rcagent-perf-$PERF_RUN"
export PERF_URL="http://127.0.0.1:$PERF_PORT"
export PERF_DURATION_SECONDS=120
export PERF_BATCH_SIZE=100
export PERF_INGEST_RPS=10
export PERF_QUERY_RPS=1
export PERF_INGEST_CONCURRENCY=4
export PERF_QUERY_CONCURRENCY=2
# 使用安全方式注入与独立环境一致的 INGESTION_TOKEN、PERF_ADMIN_PASSWORD。
# PERF_ADMIN_USERNAME 默认为 admin。不要 source .env 文件或打印这些环境值。
node checks/performance/load.mjs            # 仅展示非秘密配置，无网络
node checks/performance/load.mjs --execute  # 真正负载：要求授权、项目和本次端口标记匹配

# 记录结果后务必清理本次专用资源，包括部分启动失败的环境：
bash checks/performance/environment.sh down
```

Compose子进程清除继承的数据库、管理员、接入、告警及Mock凭证变量，凭证仅从专用文件读取（避免shell优先级覆盖专用凭证）。Docker连接变量保留；模型密钥强制为空。

`up` 对容器/卷/镜像检查命令失败立即拒绝启动，也拒绝已有同名项目容器、卷或本地构建镜像，创建忽略提交的 `.runs/<run>` 标记。`down` 要求相同RUN ID与标记，仅执行该项目的 `down --volumes --rmi local`，保留共享上游版本镜像，不执行全局 prune。保留 `.env.perf-<run>` 至清理结束，再按本地秘密策略移除。清理不删除结果；不要提交秘密文件。

## 参数与结果

- durationSeconds：1–3600；batchSize：1–500（实际生成的最大请求仍小于512KiB）。
- ingestRps：0–1000 请求/秒，queryRps：0–100，两者不能都0；目标行速率=batchSize×ingestRps，**仅为目标**。
- ingestConcurrency：1–64，queryConcurrency：1–32。超过服务并发预算可能得到429，属于记录结果，不应删除。
- 目标仅允许 localhost/127.0.0.1 的18080及以上端口；禁止URL内凭证。真实远端环境性能不在此脚本授权范围。
- 自动结果：`checks/performance/results/performance-<run>.json`，权限0600、拒绝覆盖。配置/结果不含凭证、响应正文或Cookie。人工报告从 `result-template.md` 复制填写；已忽略原始结果目录以避免误提交。
- 输出区分 scheduled、skipped、attempted、succeeded、failed、uncertain、acceptedRows 和空查询。HTTP状态计数不含网络错误；uncertain是接入失败子集，不可再相加当作请求总数。
- 延迟记录P50/P95/P99直方图桶上界（1、5、10、25、50、100、250、500、1000、2000、5000、10000、30000ms及更长）。吞吐分母使用实际运行及尾部请求排空时间，不伪称完整目标速率。

## 无服务检查

```bash
node --check checks/performance/load.mjs
node --test checks/performance/load.test.mjs
bash -n checks/performance/environment.sh
bash checks/performance/environment.test.sh # Docker命令替身，无服务/无Docker daemon访问
PERF_RUN=static-check node checks/performance/load.mjs
```

没有运行测试专用容器/卷/镜像，因此本次没有此类资源需要清理。任何后续实测都应在报告中列清理资源及结果；测试中断不能跳过清理。
