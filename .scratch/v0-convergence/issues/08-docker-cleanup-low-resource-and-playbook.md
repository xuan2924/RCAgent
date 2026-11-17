# 08: Docker 过时资源清理、低资源闭环验证与面试复盘手册

**What to build:** 在严格保护本机共存的 `codecraft` 项目容器、数据卷与镜像的前提下，清理过时的 `rcagent` 容器、`todo-db`、未挂载匿名卷及构建缓存；通过面向笔记本低资源环境调优的 Docker Compose 覆写配置安全拉起服务并验证从 Mock 故障接入到诊断、模拟修复与恢复校验的完整闭环；同时交付一份结构清晰、便于背诵与代码走读的《项目复盘与面试通关手册》。

**Blocked by:** 05 — Agent 跨服务证据扩域、只读工具自愈与 SSE 混合推拉事件流；06 — 前端观测查询与告警工作台接入真实信号发现；07 — 诊断详情页状态驱动改版、可点击证据芯片与修复校验时间线。

**Status:** ready-for-agent

- [ ] 定向清理本机过时 Docker 资源：停止并移除旧版 `rcagent-*` 容器，清理 `todo-db`、无容器引用的 64 位 Hex 匿名卷、悬空镜像（`dangling=true`）及陈旧构建缓存；**全程严禁使用无差别 `system prune` 误伤 `codecraft-ai-*` 容器、`codecraft-ai_*` 卷或 `codecraft/*` 镜像**，清理前后核对 `codecraft` 状态完好。
- [ ] 新增 `compose.low-resource.yml` 与 `deploy/clickhouse/low-resource-memory.xml`（不破坏默认 `compose.yml`）：提供 ~4.5 GiB 稳妥档与 ~3.5 GiB 实验档说明，修复 Kafka `healthcheck` 启动额外大堆 JVM 的隐患（为 CLI 检查单独设置小堆参数），同步对齐 OTel Collector 的 `GOMEMLIMIT` 与 `memory_limiter`，并限制 ClickHouse 单查询线程与缓存上限。
- [ ] 启动前只读检查本机与 Docker VM（6.77 GiB 配额）的当前可用内存与磁盘；在安全余量内分阶段构建并启动环境，验证 `V18` 迁移、Redis 令牌桶限流、观测目录发现、Agent 诊断（若配置真实 DeepSeek 密钥则验证真实多轮工具调用与跨服务排查，否则验证真实契约边界）、SSE 事件推送与可解释恢复校验，记录实测证据并按规则清理本次验证产生的一次性测试副产物。
- [ ] 编写 `docs/interview-playbook.md`（项目复盘与面试通关手册）：包含可直接写入简历的项目亮点描述、15 个核心类代码走读路线图、为什么做 V0 去外键/去联表/去冗余锁重构的工程权衡，以及后端与 Agent 面试高频追问（Outbox + 租约 Fencing、ClickHouse 三信号模型、OTel 尾部采样、Redis 令牌桶、SSE 混合推拉、Hybrid RAG 与跨服务证据约束）的标准回答话术。
