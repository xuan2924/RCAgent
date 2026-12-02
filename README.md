# RCAgent（脉策）

面向日志、指标与调用链的多信号运维诊断原型：统一数据接入、不可变告警分批、PG 有界任务引擎、单 Agent 只读 ReAct 取证与无状态只读护栏（支持任务级只读文本附件），以及双人审批的处突动作与 ActionDispatcher Webhook 下发。

## 架构一览

```text
OTLP ─▶ Collector ──────▶ Kafka ─▶ 标准化投影 ─▶ ClickHouse（日志 / 指标 / Span）
           └─指标抓取─▶ Prometheus ─▶ Alertmanager ─▶ 告警归档与分批建单（PostgreSQL）
管理员工作台 ─▶ PostgreSQL 有界任务队列 ─▶ PG 领取器（租约 fencing）
                  └── 有界 ReAct 运行时（默认单 Agent 只读取证，DeepSeek / LangChain4j）
                        ├── 多维观测 / 证据范围 / 调用账本（扩展能力按策略冻结）
                        ├── 报告校验与条件发布（PostgreSQL）
                        └── 事务提交后唤醒 ─▶ Redis Pub/Sub ─▶ SSE 游标推拉
```

## 快速启动

1. 按 [运行与自测指南](docs/running.md) 准备好 `.env`（含 `REDIS_PASSWORD`、`RCAGENT_MODEL_API_KEY` 等）。
2. 启动低资源核心 + Mock 观测栈：

```sh
docker compose --project-name rcagent --env-file .env -f compose.yml -f compose.low-resource.yml --profile mock up -d --build
```

3. 浏览器访问 `http://127.0.0.1:8080`。

## 文档阅读导航（按顺序读，或按问题查）

1. **定位与术语**：[精简功能规格](docs/spec-v0.md) · [领域术语表](GLOSSARY.md)
2. **启动、验证与门栏**：[运行指南](docs/running.md)
3. **技术取舍**：[架构决策记录索引](docs/adr/README.md)（0001–0022）
4. **历史材料**：阶段演进、评测证据与面试手册不再保留在工作树，需要时从 git 历史检索（例如 `git log -- docs/evolution`）。
