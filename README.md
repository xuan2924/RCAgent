# RCAgent（脉策）

面向日志、指标与调用链的多信号运维诊断原型：统一数据接入、不可变告警分批、PG 有界任务引擎、默认单角色只读 ReAct 取证（保留子角色开关，支持任务级只读文本附件），以及人工确认的模拟修复与独立观测恢复校验。

## 架构一览

```text
HTTP 接入 ──────────────▶ Kafka ─▶ 标准化投影 ─▶ ClickHouse（日志 / 指标 / Span）
OTLP ─▶ Collector ──────▶ Kafka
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

0. **首次接手 / 准备面试，先读这篇**：[RCAgent 手册：从一条告警到一份可验证的报告](docs/interview-qa.md)（5 分钟定位、四条链路、24 个高频追问、现场 Demo）。早期导读 [零黑话大白话导读](docs/onboarding-plain-guide.md) 保留作历史材料；其中任务 Outbox/Kafka 派发、把恢复验证说成单个 85 秒窗口等描述已过时，以手册为准。
1. **搞懂系统定位**：[精简功能规格](docs/spec-v0.md) · [领域术语表](GLOSSARY.md)
2. **理解演进脉络（为什么长成今天这样）**：
   - [阶段 1：V0 垂直切片与完整闭环](docs/evolution/stage-1-v0.md)
   - [阶段 2：架构与可维护性收敛](docs/evolution/stage-2-architecture-convergence.md)
   - [阶段 3：V0 收官与去冗减负](docs/evolution/stage-3-v0-convergence.md)
   - [阶段 4：调查能力解绑、因果闭环与深度审查加固](docs/evolution/stage-4-causal-loop-and-hardening.md)
   - [阶段 5：控制面收回 PG、可归因取证与可证伪自证](docs/evolution/stage-5-hardening.md) · [后续指南与契约速查](docs/plans/stage-5-followups.md)
3. **对照着读核心源码**：
   - [01：观测数据面与告警接入](docs/reading/01-telemetry-and-alerts.md)
   - [02：任务调度、Agent 运行时与 SSE](docs/reading/02-task-and-agent.md)
   - [03：知识库、任务附件与模拟恢复](docs/reading/03-knowledge-workspace-remediation.md)
   - [04：前端页面架构与数据库设计](docs/reading/04-frontend-and-db.md)
4. **查技术取舍与准备面试**：
   - [架构决策记录索引（ADR 0001–0020）](docs/adr/README.md)
   - [RCAgent 手册：系统链路、实现边界、故障推演与面试速查](docs/interview-qa.md)（[核心链路](docs/interview/01-system-and-decisions.md) · [实现边界与实测](docs/interview/02-boundaries-and-evidence.md) · [故障推演与 Git 踩坑故事](docs/interview/03-failures-and-interview.md)）
