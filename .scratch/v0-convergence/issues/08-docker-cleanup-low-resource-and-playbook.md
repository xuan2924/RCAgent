# 08: Docker 过时资源清理、低资源闭环验证与面试复盘手册

**Type:** task

**Status:** resolved

**Blocked by:** 05、06、07（均已 resolved，当前基线包含其合入结果）

**What to build:** 在严格保护共用 Docker daemon 上 CodeCraft 全部容器、卷、镜像的前提下，定向清理过时 RCAgent 与无主资源，交付低资源 Compose 覆盖、ClickHouse 配置与真实代码/实测结果支撑的面试手册。

**验收范围澄清：** 原票的“完整 Mock 故障诊断/模拟修复闭环”不属于规格 §13 允许自行执行的范围。任务书与用户后续明确指令限定为当前低资源核心栈的合法无凭证探活，不猜口令、不覆盖 ADMIN_PASSWORD_HASH、不修改 `.env`。已认证 API/SSE 与真实模型推理由用户后续验收；这些未测项不是通过项。ClickHouse 保持 users.d 不动，使用服务器级查询线程软预算，不声称完成单查询硬线程上限。

- [x] 白名单定向清理旧 RCAgent、未引用 todo-db/64 位 Hex 匿名卷、悬空镜像和未用构建缓存；清理前后核对 CodeCraft 完整性。
- [x] 新增 `compose.low-resource.yml` 与 `deploy/clickhouse/low-resource-memory.xml`，收敛核心内存/JVM、Kafka CLI 小堆；核对 Collector Go/limiter/cgroup 预算并记录未启动边界。
- [x] 预检内存/磁盘后顺序构建并启动核心栈，验证 V1–V18、无业务外键、ClickHouse/Redis、HTTP 静态资源与未认证 fail-closed；明确已认证查询、SSE、限流流量测试、在线推理与完整模拟修复未测。
- [x] 交付 `docs/interview-playbook.md`：定位、真实路径的 15 类走读、确定性围栏、状态机去冗、Redis/SSE/Hybrid RAG、严格离线沙箱、低资源实测、Q&A 和只读 Demo 清单。
- [x] 清理一次性 init 容器和悬空卷；保留六个核心运行容器；只提交本票四个允许文件，未修改 backend/frontend/.env/map/AGENTS。

## Answer

### 安全与操作记录

验证时间：2026-11-17（Docker 构建/运行环境时间）。分支 `v0c/08-verify-playbook`，基线 `f94a6f0`。

1. 预检 `docker system df`、`docker ps -a`、卷列表、stats、VM/宿主内存。Docker VM 总内存 7,268,368,384 bytes（约 6.77 GiB），初始 MemAvailable 3,169,008 KiB；宿主总内存 15,985,568 KiB、可用 2,390,600 KiB。旧 RCAgent 约 2087.58 MiB，CodeCraft 运行容器约 507.52 MiB。
2. 按精确名称 stop/rm 旧 frontend/backend/postgres/kafka/clickhouse 五容器。**保留 rcagent_postgres-data、rcagent_kafka-data、rcagent_clickhouse-data**，验证既有开发库的增量迁移。
3. 逐一确认无容器引用、卷 inspect 不涉及 CodeCraft，删除 `todo-db` 与 42 个 `^[0-9a-f]{64}$` 旧匿名卷。只用 `docker image prune -f`（无 `-a`）；构建前 `docker builder prune -f --filter until=24h` 报告释放 12.94 GB。
4. 成功拉取根编排指定的 `redis:7.4.2-alpine`，未改版本。旧 `.env` **缺少 REDIS_PASSWORD**；只检查键名与空值，不输出密码。启动时生成随机 Redis 密码，仅通过 Compose 进程环境注入，未改 `.env`。`RCAGENT_MODEL_API_KEY` 为空，未调用模型。
5. 显式使用 `docker compose --project-name rcagent --env-file D:/hot/prototype/RCAgent/.env -f compose.yml -f compose.low-resource.yml`，先 `config --quiet`，再顺序构建 backend/frontend，启动六个核心服务。未启动 observability/mock/perf/workspace profile，未注入故障或执行修复。
6. 后端 Maven package 成功，Dockerfile 指定跳过单元测试；前端样式契约、vue-tsc、Vite build 成功。npm 报 4 项 moderate 漏洞，未越界改写依赖。无宿主源码/构建文件被改写。
7. 验证后删除已 Exited(0) 的 `rcagent-kafka-volume-init-1`；清除旧悬空 RCAgent 镜像与未用构建缓存（后一次 builder prune 报告 2.134 GB）；逐一核对并删除 init 遗留 3 个未引用 Hex 匿名卷。最后 `docker volume ls --filter dangling=true` 为空。仍被核心容器挂载的匿名卷不是孤儿，未误删。
8. CodeCraft 仅只读核对：**3 个容器 ID、镜像、挂载、StartedAt/FinishedAt/Running/OOM 状态完全一致；2 个命名卷完整 inspect 元数据一致；14 个 codecraft/* 镜像标签/ID 完全一致**。Java/Postgres 无重启，sandbox 维持原来的 Exited(0)。未对 CodeCraft 执行任何 stop/rm/rebuild，未运行 system prune、volume prune、image prune -a。

### docker system df 前后数据

| 阶段 | Images | Containers | Local Volumes | Build Cache |
|---|---|---|---|---|
| 清理前 | 22 / 5.430 GB，reclaimable 2.377 GB | 8 / 1.626 GB，7 active | 48 / 3.954 GB，8 active | 1388 / 16.88 GB，reclaimable 14.38 GB |
| 旧栈/旧卷清理与 24h 缓存清理后 | 19 / 5.346 GB | 3 / 63 B，2 active | 5 / 2.272 GB，2 active | 136 / 3.944 GB，reclaimable 1.521 GB |
| 新栈构建、探活与副产物清理后（约 6 分钟） | 20 / 5.391 GB，reclaimable 2.293 GB | 9 / 24.62 MB，8 active | 9 / 2.241 GB，9 active | 71 / 2.434 GB，reclaimable 0 B |

构建缓存统计减少 14.446 GB，卷统计减少约 1.713 GB；Docker 共享层/持续写入会影响口径，不把这些相加宣称宿主 VHD 同量缩小。数据盘最后只读检查约 1006.9 GiB 总量 / 12.1 GiB 已用 / 943.5 GiB 可用；未做 VHD 压缩，前后磁盘比较使用上表。

### 资源配置与实测

核心常驻限额共 **3520 MiB**，加 64 MiB 一次性 Kafka init 为 3584 MiB。ClickHouse 当前 1536 MiB；2048 MiB 稳妥备选加 Collector 后约 4.31 GiB（约 4.5 GiB 档）。1024 MiB ClickHouse 未运行实验，旧空闲接近 1 GiB，不能直接降低并宣称安全。

| 容器 | 旧栈 MiB | 新栈约 3 分钟 MiB | 新栈约 6 分钟 MiB | 限额 MiB |
|---|---:|---:|---:|---:|
| frontend | 12.50 | 13.58 | 13.58 | 96 |
| backend | 446.20 | 385.00 | 391.50 | 640 |
| postgres | 51.18 | 60.13 | 61.34 | 512 |
| kafka | 593.40 | 409.90 | 501.50 | 640 |
| clickhouse | 984.30 | 448.10 | 657.30 | 1536 |
| redis | 无 | 9.19 | 9.23 | 96 |
| 核心合计 | 2087.58 | 1325.90 | 1634.45 | 3520 |

ClickHouse 多次快照 448.1–657.3 MiB，后台活动仍有波动；只代表短时空闲稳态观察，不代表长期平台值、持续吞吐或负载峰值。CodeCraft 同期约 504.03 MiB。VM 中间采样 MemAvailable 3,978,904 KiB，宿主后续可用 1,139,524 KiB，故不再增加测试负载。

- Kafka broker Xms192m/Xmx320m，healthcheck CLI 独立 Xms16m/Xmx64m，避免探活再启动一份大堆。
- backend `JAVA_TOOL_OPTIONS=-Xms128m -Xmx384m`；显式 Xmx 优先于镜像 MaxRAMPercentage。
- ClickHouse 官方 `<clickhouse>` 配置调低缓存、后台调度池、并发查询和全局查询线程软预算；保持 merge pool=16 避免破坏 MergeTree free-entry 阈值，保持 users.d 不动。**未实现单查询 max_threads 硬限制**，不能把全局软预算等同它。
- Collector GOMEMLIMIT=230MiB、既有 memory_limiter 256/64MiB、容器 384MiB，仅配置核对，未启动验证。

### 迁移与基础服务

实际 PostgreSQL 查询结果：

```text
flyway_schema_history: versions 1,2,...,18 全部 success=t
pg_constraint WHERE contype='f':
  spring_session_attributes | spring_session_attributes_session_primary_id_fkey
 to_regclass('workspace_network'): NULL
 to_regclass('spring_session_attributes'): spring_session_attributes
```

业务物理外键 0，框架外键 1。没有重建 PostgreSQL 卷，不声称测了全新初始化。

ClickHouse 认证客户端 `SHOW TABLES FROM rcagent`：`logs / metrics / spans`；密码仅在容器内部变量展开，未输出。Redis 通过 secret 内部认证 `PING` 返回 `PONG`。

Redis/Postgres/Kafka/ClickHouse 均 **healthy**；backend/frontend 原编排无 healthcheck，实际是 **running**。六个容器 OOMKilled=false、RestartCount=0。不捏造所有容器的 `(healthy)`。

### 合法无凭证 HTTP 探活

通过 `http://127.0.0.1:8080`（关闭探针代理，避免 localhost 代理超时）：

| 请求 | 结果 |
|---|---|
| `/` | 200，text/html |
| `/assets/index-DCVJzhRG.js` | 200，application/javascript |
| `/assets/index-Ba9becGD.css` | 200，text/css |
| `/api/session` | 401，application/json;charset=UTF-8 |
| `/api/telemetry/services?start=2026-11-17T00:00:00Z&end=2026-11-17T06:00:00Z` | 401，同上 |
| `/api/tasks` | 401，同上 |
| `/api/configuration/agent` | 401，同上 |

这些只证明静态资源可用与未认证 fail-closed。任务书原写的 `/api/auth/me` 实际应为 `/api/session`。`/actuator/health` 经前端返回的是 SPA HTML 200，不算后端健康；内部直连 backend 返回 401。未为补齐表格而改路由/认证。

**两项必须保留的未测边界：**

1. 缺少管理员明文，未执行已认证 API、Discovery 查询和 SSE 推送探活；未猜测口令、伪造 Cookie、修改管理员 hash 或认证状态。
2. `.env` 中 RCAGENT_MODEL_API_KEY 为空，未运行在线模型推理；没有以 mock 模型替代并宣称真实 DeepSeek 通过。

另：未发采集流量验证令牌桶、未运行尾采样或持续性能测试、未进行真实故障或完整模拟修复演练；这些依照规格由后续授权验收。

### 交付后状态与复现注意

- 保留运行：rcagent-redis-1、postgres-1、kafka-1、clickhouse-1、backend-1、frontend-1（均 rcagent 前缀）。CodeCraft 保持既有两运行一停止状态。
- 用户应在私密 `.env` **补齐 REDIS_PASSWORD**，后续同步重建 redis/backend，确保两端一致。当前随机密码只通过启动进程注入，没有写入仓库或报告；不要打印展开后的 Compose 配置。
- 当前 bind mount 来自本 worktree，移除 worktree 前先由主仓以同项目名/相同私密配置重建服务，防止挂载丢失。
- `docs/interview-playbook.md` 包含真实 15 类走读、低资源预算、上面结果与未测边界，不能被理解为完整诊断修复验收。
- 本次可核查静态检查：Compose `config --quiet` 成功、XML 解析成功、手册中 Java 路径存在、`git diff --check` 无错误；backend/pom.xml 与 frontend 均无改写。
- 交付只包含本票允许的四个文件。提交后由 `herdr agent prompt rcagent-lead` 发送分支、commit 与运行状态。
