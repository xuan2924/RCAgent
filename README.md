# RCAgent（脉策）

面向日志、指标与调用链的多信号运维诊断原型：统一数据接入、规则告警关联、有界 ReAct Agent 与子角色协同、隔离沙箱分析，以及人工确认的模拟修复和独立观测恢复校验。

## 架构一览

```text
HTTP / OTLP ─▶ Kafka ─▶ 标准化投影 ─▶ ClickHouse（日志 / 指标 / Span）
                  └─▶ Prometheus ─▶ Alertmanager ─▶ 告警归档与任务派发（PostgreSQL + Outbox）
管理员工作台 ─▶ 有界 Agent 运行时（DeepSeek / LangChain4j）
                  ├── 只读查询 / 证据扩域 / RRF 知识检索 / 离线工作区沙箱
                  ├── 审批与报告发布（PostgreSQL 租约 fencing）
                  └── 事务提交后唤醒 ─▶ Redis Pub/Sub ─▶ SSE 游标推拉
```

## 快速启动

1. 按 [运行与自测指南](docs/running.md) 准备好 `.env`（含 `REDIS_PASSWORD`、`RCAGENT_MODEL_API_KEY` 等）。
2. 启动低资源核心 + Mock 观测栈：

```sh
docker compose --project-name rcagent --env-file .env -f compose.yml -f compose.low-resource.yml --profile mock up -d --build
```

3. 浏览器访问 `http://127.0.0.1:8080`。

## 文档阅读导航（按顺序读，每篇都很短）

0. **首次接手 / 还没看过代码，先读这篇**：[零黑话大白话导读（含 6 个必看核心类与实测战绩）](docs/onboarding-plain-guide.md)
1. **搞懂系统定位**：[精简功能规格](docs/spec-v0.md) · [领域术语表](GLOSSARY.md)
2. **理解演进脉络（为什么长成今天这样）**：
   - [阶段 1：V0 垂直切片与完整闭环](docs/evolution/stage-1-v0.md)
   - [阶段 2：架构与可维护性收敛](docs/evolution/stage-2-architecture-convergence.md)
   - [阶段 3：V0 收官与去冗减负](docs/evolution/stage-3-v0-convergence.md)
   - [阶段 4：调查能力解绑、因果闭环与深度审查加固](docs/evolution/stage-4-causal-loop-and-hardening.md)
3. **对照着读核心源码**：
   - [01：观测数据面与告警接入](docs/reading/01-telemetry-and-alerts.md)
   - [02：任务调度、Agent 运行时与 SSE](docs/reading/02-task-and-agent.md)
   - [03：知识库、离线沙箱与模拟恢复](docs/reading/03-knowledge-workspace-remediation.md)
   - [04：前端页面架构与数据库设计](docs/reading/04-frontend-and-db.md)
4. **查技术取舍与准备面试**：
   - [架构决策记录索引（ADR 0001–0020）](docs/adr/README.md)
   - [面试高频深挖 Q&A、Demo 路线与验证边界](docs/interview-qa.md)
