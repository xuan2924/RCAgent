# 运行、配置与部署交接

部署命令供**用户按需执行**，不代表实现者已经运行。当前实现验收入口见 [用户清单](acceptance.md)、[验证记录](validation-v0.md)及[任务地图](../.scratch/v0/map.md)。完整模拟闭环、真实接入和真实诊断效果由用户验收。

## 1. 环境与秘密

需要Docker Compose v2（支持environment来源的secrets）；工作区另要求Linux Docker Engine 28+。本地构建使用Java21、Maven3.9+、Node22.12+；实际构建镜像版本见下表。复制 `.env.example` 到 `.env`（已忽略），填写独立随机数据库/ClickHouse/Redis密码、管理员BCrypt散列，以及32–1000字符的采集Token。观测或Mock组合还须告警Token，Mock须独立控制Token。示例值只是占位符，必须替换。

管理员散列用单引号包围以保留 `$`；使用可信本地BCrypt工具，不在在线网站输入密码。不要 `source .env`、打印完整环境或将密钥作为命令参数。安全检查用 `docker compose config --quiet`，**不要把完整渲染配置写入报告或日志**。

- `RCAGENT_MODEL_API_KEY` 空：明确 `DIAGNOSTICS_NOT_CONFIGURED`，不生成替代诊断。配置后才会产生真实远端模型调用及费用。
- `RCAGENT_MODEL_BASE_URL` 默认HTTPS DeepSeek；非秘密模型/提示词/预算在登录后的配置页保存，每次运行读取快照。
- Embedding为独立密钥/HTTPS端点，默认空且关键词检索仍可用；启用向量与重建索引由管理员确认，见[向量说明](knowledge-vectors.md)。空间变更同时更新SPACE_ID并重新配置/建索引。
- 本机HTTP使用 `COOKIE_SECURE=false`；外部部署必须TLS反向代理、`COOKIE_SECURE=true`，页面/API同源。不得直接把明文管理/采集端口公开。

## 2. 分组与完整启动命令

以下从仓库根目录执行，使用同一项目保存开发数据；不是故障演练脚本。

| 组合 | 服务与依赖 | 用户命令 |
| --- | --- | --- |
| 核心 | PostgreSQL、Kafka、ClickHouse、Redis、backend、frontend | `docker compose up -d --build` |
| 核心+观测 | 核心+Collector、Prometheus、Alertmanager | `docker compose --profile observability up -d --build` |
| 核心+Mock完整观测 | 核心+Mock源及必要Collector/Prometheus/Alertmanager | `docker compose --profile mock up -d --build` |
| 性能 | 单独项目、端口、秘密文件、资源标记，不复用开发数据 | 见 `checks/performance/README.md`，实际负载须单独授权 |

需要包含工作区的完整组合时，先配置 `.env` 中 `RCAGENT_MOCK_CONTROL_URL=http://mock-source:8091/`（仅想启用模拟恢复时），然后由用户执行：

```sh
# 在运行rootful Linux Docker daemon的宿主机获取Socket组ID（不是任意填写组号）
export WORKSPACE_DOCKER_GID="$(stat -c '%g' /var/run/docker.sock)"
# 或将该数字保存到本地.env的WORKSPACE_DOCKER_GID；不要提交实际环境配置。
# 仅构建工作区镜像，不启动构建占位服务
docker compose -f compose.yml -f compose.workspace.yml --profile workspace-build build workspace-image workspace-proxy-image
# 核心 + 观测 + Mock + 工作区控制面
docker compose -f compose.yml -f compose.workspace.yml --profile observability --profile mock up -d --build
```

工作区叠加文件仅为**可信后端**挂载本地Docker Socket并通过group_add加入其宿主数值GID，保留UID/GID10001的非root运行。未设置GID则Compose直接拒绝解析；普通root:docker、0660的Socket需要该补充组。禁止chmod666/全局放宽Socket权限或改后端为root来绕过。此命令支持rootful Linux标准Socket路径；rootless或其他Socket位置/权限需用户明确适配，不能套用错误GID。Socket和补充组不进入Agent数据面；不适合不信任多租户宿主。无叠加文件时工作区关闭。`WORKSPACE_NETWORK_TARGETS`默认空；目标白名单不是执行授权，详见[工作区运行说明](workspace-runtime.md)。只需要观测而非Mock时省略mock profile，不要配置Mock控制URL。

`depends_on`只保证指定依赖顺序：后端等待PG/Kafka/ClickHouse/Redis健康；Collector等待Kafka健康和backend进程开始；Prometheus、Alertmanager及Mock的启动并不代表链路已就绪。用户应查看 `docker compose ps` 和脱敏日志、登录页面及真实查询结果。backend首次启动负责创建受限Kafka Topic；Collector禁止自动创建OTLP Topic，启动期可能先重试。

### 端口与资源

默认宿主回环端口：页面/同源API 8080、OTLP gRPC4317/HTTP4318、Prometheus9090、Mock控制8091。可由HTTP_PORT/OTLP_GRPC_PORT/OTLP_HTTP_PORT/PROMETHEUS_PORT/MOCK_CONTROL_PORT改变。PG、Kafka、ClickHouse、Alertmanager不映射宿主端口。Prometheus及Mock控制不能裸露到公网；OTLP跨机须TLS与Bearer鉴权。

当前Compose显式预算（不是实测需求或吞吐承诺）：

| 服务 | 镜像/构建 | 内存上限 | CPU配额 |
| --- | --- | --- | --- |
| PostgreSQL | pgvector/pgvector:0.8.0-pg17 | 1GiB | 1 |
| Redis短期协调 | redis:7.4.2-alpine | 128MiB | .25 |
| Kafka单节点 | apache/kafka:4.0.0 | 1GiB | 1 |
| ClickHouse | clickhouse/clickhouse-server:25.3.3.42 | 2GiB | 2 |
| backend | Maven3.9.9/Temurin21构建，Temurin21.0.7_6运行 | 768MiB | 1 |
| frontend | Node22.17.0构建，nginx-unprivileged1.28.0 | 128MiB | .5 |
| Collector | contrib0.165.0 | 512MiB | .5 |
| Prometheus | v3.16.0 | 512MiB | .5 |
| Alertmanager | v0.35.0 | 256MiB | .25 |
| Mock | 独立Java构建 | 384MiB | .5 |

核心内存上限合计5120MiB，完整Mock组合6784MiB；还需宿主OS、构建、临时工作区/代理/holder及tmpfs余量，不应把总和当作宿主最小可用内存。工作区动态容器配额及并发另见运行说明。版本以当前Compose/Dockerfile/锁文件为准；升级需重新校验，不承诺本地单节点拓扑高可用。

## 3. 数据与升级

- PostgreSQL由Flyway启动时按V1–V16迁移：任务/会话、Outbox、告警、Agent/子角色、审批、知识/向量、模拟动作、查询检查点、恢复观察及工作区账本。业务SQL使用MyBatis；V8要求pgvector扩展能力，使用仓库PG镜像。部署前备份；迁移失败先检查日志/权限/版本，不删除数据或手工跳过校验。
- ClickHouse初始空卷运行 `deploy/clickhouse/001_logs.sql`、`002_metrics.sql`、`003_spans.sql`。**既有卷不会自动重跑初始化目录**；用户备份后按序通过可信管理员连接应用缺失脚本，检查数据库rcagent中的logs/metrics/spans表。不要把Flyway成功当作ClickHouse升级成功。
- Kafka启动前由同版本镜像的一次性`kafka-volume-init`以root只设置卷根目录所有者1000:1000，成功退出后broker显式以1000:1000运行；不递归改写文件、不放宽权限、不删除卷。挂载路径及卷名保持原样，已有数据无需搬迁；异常历史文件所有权需管理员单独检查，不自动重写。新卷不再依赖手工修复。
- Kafka持久卷保留通知和观测Topic；观测/隔离Topic7天、ClickHouse30天TTL异步清理。Prometheus30天/2GB双保留限额；Alertmanager120小时。Collector队列非磁盘持久化，不能据OTLP接受应答保证落库。
- 卷名归Compose项目。`docker compose down`保留数据，但会停止该项目服务，用户仅在明确维护时使用；**不要使用down -v或全局prune清理开发环境**。工作区只自动清理其精确登记资源；未确认副作用即使清理成功也不自动重放。
- 升级前记录Git版本、镜像、Compose组合与迁移版本，备份PG/CH及需要保留的观测数据。旧应用回滚不自动撤销新迁移；不兼容回退由用户在隔离恢复环境验证，禁止静默降级业务库。

## 4. 凭证轮换与会话

| 秘密 | 轮换与依赖 |
| --- | --- |
| 管理员 | 更新用户名/BCrypt环境并在维护窗口重建backend；用可信DB管理连接执行 `DELETE FROM spring_session` 才撤销旧会话。单改密码不撤销已有会话 |
| PG | 既有角色密码与backend同时协调；修改POSTGRES_PASSWORD不更改已初始化角色 |
| ClickHouse | 同时核对服务端用户实际配置与backend；不能仅改客户端值或假定旧卷用户必随环境同步 |
| HTTP采集 | 新当前INGESTION_TOKEN+旧PREVIOUS，更新发送端，再删除旧值；与管理员Cookie和告警凭证分离 |
| OTLP采集 | Collector默认仅当前Token，不自动使用HTTP的PREVIOUS；使用官方tokens/filename外部配置双Token窗口或维护窗口切换，并同步Mock/Java客户端 |
| 告警 | 新ALERT_WEBHOOK_TOKEN+旧PREVIOUS，更新/重建读取secret的Alertmanager，再删除旧值；保持ALERT_SOURCE_ID和分组不变避免身份漂移 |
| Mock控制 | 无previous窗口，维护时协调Mock与backend；不改变已登记动作身份，不重放UNCERTAIN动作 |
| 模型/Embedding | 外部秘密配置更新并重建backend；避免在途请求，确认新端点/空间配置；无密钥回显API |

管理员会话保存在PG，8小时无活动过期；登录换session ID，退出销毁会话，Cookie HttpOnly/SameSite=Lax。写API须CSRF：先GET `/api/session/csrf`，使用返回headerName/token；POST `/api/session/login`为username/password表单，退出POST `/api/session/logout`。不记录Cookie、CSRF、请求体或SQL参数，不开启安全过滤器DEBUG。

## 5. 接入与运行契约

- HTTP [日志](log-ingestion.md)/[指标](metric-ingestion.md)/[Span](trace-ingestion.md)：独立Bearer，202 KAFKA_ACCEPTED仅表示通知已入Kafka，不保证CH可见。超时重试复用不可变事件身份。
- [OTel](otel-ingestion.md)/[Java](../examples/java-otel/README.md)：三信号独立OTLP Topic，指标同时去Kafka和Prometheus但非同一事务/快照。[尾采样](tail-sampling.md)只保证按策略尝试保留，缺Span不是健康证据。
- [告警](alert-ingestion.md)/[规则与就绪](alert-rules-readiness.md)：归档、冷却/任务关联与有界数据就绪等待独立；resolved不等于诊断完成或修复成功。
- 手动POST `/api/tasks` 的service和UTC ISO start/end固定本次诊断范围，[start,end)最长24小时。列表limit默认20/最大100；before游标为上页末UUID。错误 `{code,message}`，认证401、权限/CSRF403、参数400；错误不当空数据。
- [主Agent](agent-runtime.md)/[子角色](role-delegation.md)/[审批](tool-approvals.md)：至少一次真实查询，证据按运行隔离；角色与父权限相交，等待不暂停任务期限；独立兄弟审批不互相授权。报告仅条件发布的COMPLETED运行可见；NEEDS_ATTENTION不自动恢复。
- [检查点](safe-checkpoint-recovery.md)只采用已完成查询，不恢复审批/待执行调用/不确定副作用；[工作区](workspace-runtime.md)结果不是遥测观测；[知识](knowledge.md)需要显式入库确认，历史参考不是当前证据。
- [模拟动作](simulated-remediation.md)仅固定RESTORE_MOCK_OUTPUT，APPLIED是回执而非健康；[观测恢复](observation-recovery.md)独立返回模拟恢复/未恢复/数据不足，不能宣布真实业务修复。

## 6. 无服务检查与排障

```sh
mvn -f backend/pom.xml test
mvn -f backend/pom.xml -DskipTests package
mvn -f mock/pom.xml test
mvn -f mock/pom.xml -DskipTests package
mvn -f examples/java-otel/pom.xml -DskipTests package
# 在frontend目录：npm ci（需要时）、npm run typecheck、npm test、npm run build
python -B -m unittest discover -s workspace -p 'test_*.py' -v
# 仅Compose解析：使用示例凭证及合成GID，不连接daemon
python -B -m unittest discover -s checks/deployment -p '*_test.py' -v
```

本地服务开发命令为backend目录 `mvn spring-boot:run`、frontend目录 `npm run dev`（Vite代理localhost:8080），它们不是单元测试，不由实现者擅自运行。离线性能脚本检查和Collector/Prometheus规则检查见各checks目录；运行负载与真正容器validate必须另获授权。故障处理、验收记录模板及未验证项目见 [acceptance.md](acceptance.md) 和 [validation-v0.md](validation-v0.md)。

### 第16票：独立空Kafka卷验证（仅另行授权后）

使用独立临时项目名与仅占位符的外部环境文件（不得复用开发项目）。执行
`docker compose --env-file <test-env> -p <unique-test-project> up -d kafka`，
检查初始化容器退出码0、broker健康，`exec kafka id`为1000:1000，
通过Kafka CLI创建专用Topic并写入/读回测试消息。再次重建该项目broker和initializer，
确认消息仍可读。记录镜像摘要和结果；清理时只对该精确临时项目执行`down -v`。
静态配置测试不证明镜像内命令、卷权限或消息持久化；本次未执行这些命令。

### Redis协调部署

Redis仅内网、无宿主端口、无持久卷；64MiB noeviction，容器128MiB，禁RDB/AOF。
`REDIS_PASSWORD`为独立随机秘密：服务器从Compose secret读取并哈希写入仅本用户可读的tmpfs ACL，
后端从环境读取；不将明文放入进程参数。轮换需在维护窗口协调Redis与backend，短暂不可用时HTTP采集失败关闭。
不要把Redis用作PG索引/任务事实库。临时初始化Kafka容器额外64MiB，只启动期间存在。
第16票需使用独立项目验证Redis鉴权、并发窗口上限及TTL、故障返回503和恢复；不得对开发实例注入故障。
