# 运行和配置

> 当前交付进度以 `.scratch/v0/issues/` 和 `docs/design-v0.md` 为准；不要把首个任务建档切片当作完整诊断平台。

## 最小核心启动（用户操作）

安装 Docker Compose v2。复制 `.env.example` 为 `.env`，填写随机数据库密码、ClickHouse 密码、32–1000 字符独立接入 Token 及管理员 BCrypt 散列。可以使用可信密码管理器或本地 BCrypt 工具生成，**不要在在线网站输入管理员密码**。散列用单引号包围，避免 Compose 展开 `$`。没有默认管理员密码。

```sh
docker compose up -d --build
```

浏览器打开 `http://localhost:8080`。默认端口只绑定回环地址。HTTP 本地开发设置 `COOKIE_SECURE=false`；对外部署必须使用 HTTPS 反向代理并设置 `COOKIE_SECURE=true`。不得直接将未配置 TLS 的端口公开。

首次启动由 Flyway 建表。PostgreSQL 持久卷保存任务和会话，Kafka 持久卷保存通知；Kafka 不映射宿主机端口，仅在 Compose 网络可达。`docker compose down` 保留数据；不要使用 `down -v` 清理开发数据库。镜像、资源限制及构建版本见 Compose、Dockerfile、pom 和 package-lock。

## 凭证及会话

- 管理员用户名和 BCrypt 散列来自环境；不提供读取密码或散列的 API。
- 会话保存在 PostgreSQL，8 小时无活动过期，登录更换会话标识，退出销毁会话。Cookie HttpOnly / SameSite=Lax。
- 写请求使用 CSRF；先 GET `/api/session/csrf`，再把返回的 `headerName` / `token` 放入请求头。登录为 POST `/api/session/login` 的表单 `username/password`，退出 POST `/api/session/logout`。
- 轮换管理员凭证：维护窗口更新环境并重建 backend，然后在数据库执行 `DELETE FROM spring_session` 撤销所有旧会话。单改密码不会撤销既有会话。
- 数据库密码轮换需要同时更新 PostgreSQL 角色密码与 backend 环境；修改 `POSTGRES_PASSWORD` 不会改已有卷中的角色密码。
- 不开启 SQL 参数、请求体或安全过滤器 DEBUG 日志，不记录密码、Cookie 或 CSRF token。

## 任务接口

所有任务接口需要管理员会话。POST `/api/tasks` 接收 `{symptom, service, start, end}`；`start/end` 为 UTC ISO-8601，左闭右开，最长 24 小时。返回 201 和任务 DTO。GET `/api/tasks` 返回数组，空数组为没有任务；GET `/api/tasks/{uuid}` 不存在返回 404。列表 `limit` 为 1–100，默认 20，`before` 为上一页末尾任务 UUID，按 `(created_at,id)` 稳定排序，不跳过相同时间的任务。

错误为 `{code,message}`，认证失败为 401、CSRF/权限失败为 403、参数错误为 400；不把失败解释成空数据。状态 `QUEUED` 为未执行。任务现在经 Outbox/Kafka 派发；模型运行时（12）接通前明确返回 `DIAGNOSTICS_NOT_CONFIGURED`，不生成伪诊断报告。取消使用 POST `/api/tasks/{uuid}/cancel`，重复取消幂等，已完成/失败任务返回 409。详见 [任务执行设计](task-execution.md)。

## 日志接入

HTTP 日志协议、独立凭证轮换、ClickHouse 初始化/保留策略及查询语义见 [日志接入说明](log-ingestion.md)。ClickHouse 仅通过内部网络访问，外部采集器使用同源 `/api/ingest/logs` 入口。

## 指标接入

指标类型、累计计数/瞬时值、标签单位、窗口聚合及升级脚本见 [指标接入说明](metric-ingestion.md)。新环境自动创建指标表；已有卷需应用 `deploy/clickhouse/002_metrics.sql`，不要删除已有数据。指标查询与日志共用观测通道资源策略，保持与诊断资源隔离。

## Trace 接入与瀑布图

见 [Span 接入与调用链说明](trace-ingestion.md)。已有卷需应用 `deploy/clickhouse/003_spans.sql`；界面可按服务筛选或直接输入 Trace ID。父关系可连接不等于调用链完整；缺失、冲突和采样限制会显式展示。

## 关联证据与拓扑

见 [跨信号关联说明](signal-correlation.md)。从 Span 明细进入，或使用侧栏“关联与拓扑”。标识关联、时间上下文、缺失信息分开显示；拓扑只聚合已观测且无歧义的父关系，不宣称全量覆盖。

## OTel / Java 标准采集

见 [OTel 编码与双路径说明](otel-ingestion.md) 和 [Java Agent 示例](../examples/java-otel/README.md)。`observability` profile 增加 Collector/Prometheus；OTLP 使用独立 Topic，不与自定义 HTTP JSON 混用。默认端口只绑定回环，外部采集必须配置 TLS。静态校验不代表真实接入已验收。

## 尾部采样

标准 Trace 通道采用可配置尾部采样，配置在 `deploy/otel/tail-sampling.yml`，与基础 Collector 配置合并加载。默认参数、迟到/淘汰/重启及查询证据边界见 [尾部采样说明](tail-sampling.md)。正常 Trace 可能缺失，不能据此认定没有请求或服务健康。

## Mock 场景数据源

见 [Mock 源说明](mock-source.md)。用户可通过 `docker compose --profile mock up -d --build` 启用独立模拟源及必要 Collector/Prometheus；额外配置不同于采集凭证的 `MOCK_CONTROL_TOKEN`。只合成 `mock-gateway` / `mock-orders` 的观测，不操作真实业务。阶段切换确认不是模拟恢复验证结论。

## 告警接入与归档

见 [告警接口与关联规则](alert-ingestion.md)。配置独立 `ALERT_WEBHOOK_TOKEN` 后接收 Alertmanager v4 通知；管理员通过侧栏“告警归档”查询状态、通知历史与关联诊断。Flyway V3 增加业务归档、事件与任务上下文，复用任务 Outbox。恢复通知不直接完成诊断，202归档确认不代表数据已就绪。默认Prometheus规则、Alertmanager内部部署与任务内观测检查见 [规则与数据就绪说明](alert-rules-readiness.md)。启用observability/mock前配置独立告警凭证；Alertmanager不映射宿主端口，运维静默通过容器内官方工具管理。

## 本地开发及检查

Java 21 / Maven 3.9+ / Node 22.12+，数据库连接通过环境配置。

```sh
mvn -f backend/pom.xml test
mvn -f backend/pom.xml -DskipTests package
mvn -f mock/pom.xml test
mvn -f mock/pom.xml -DskipTests package
cd frontend
npm ci
npm run typecheck
npm test
npm run build
```

前后端开发分别使用 `mvn spring-boot:run` 和 `npm run dev`（Vite `/api` 代理 localhost:8080）。运行服务由操作者按需执行，不是单元测试步骤。

## 排障及验证边界

- 启动失败先检查数据库 health、环境是否齐全、BCrypt 格式、迁移日志；不要删除卷来绕过迁移失败。
- 登录后仍 401：检查 HTTPS / Secure Cookie 与代理来源；所有页面和 API 必须同源。
- 创建任务 400：检查服务名称、ISO 时间、时间先后与 24 小时限制。
- 只通过编译或单元测试不能证明数据库、真实接入、LLM 或完整模拟修复已验证。相关验证须独立记录。
