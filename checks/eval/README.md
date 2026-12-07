# 离线 RCA 评测基准

本目录是 Agent 根因诊断的**离线、可复现评测集**。它不进入生产镜像；确定性模式在 CI 中随
`mvn -B -f backend/pom.xml test` 自动执行，真实模型消融模式只能由操作者显式授权后运行。

## 目录

- `cases/*.json`：20 个标准故障用例，覆盖数据库死锁/连接池耗尽、下游两跳/三跳级联超时、
  错误发布（关联变更事件）、K8s CPU 限流/OOMKill、日志噪音与正常流量不误报、采样缺失/水位滞后、
  长篇中文 Runbook 召回、多跳拓扑与只读护栏拒绝。
- 评分卡输出写入 `results/`（已忽略提交），不随工作树提交。

用例同时包含两套数据：

1. `rounds` / `toolData`：确定性协议回放使用的脚本化模型回合与工具返回；
2. 同一份 `toolData` 也是真实模型模式下的 fixture 数据源，保证两种模式评估同一故障场景。

## 模式一：确定性协议回放（无外网、无需模型 Key、CI 必跑）

```bash
mvn -B -f backend/pom.xml test -Dtest=OfflineRcaEvaluationTest
```

每个用例通过生产 `DiagnosticRuntime` 与真实护栏执行两遍，断言：

- 两次运行结果完全一致；
- 报告结论与用例期望一致，Top-1 原因包含期望关键词；
- 用例要求的工具确实执行；
- 应被拒绝的调用被 `ReadOnlyGuardrail` 拒绝；
- 证据归属、未读拦截、多跳授权（最多 3 跳）、预算熔断、入库水位滞后均有独立回归测试。

确定性模式不访问网络，不创建容器，不读取任何模型凭证。

## 模式二：真实模型消融（操作者显式授权）

```bash
export RCAGENT_EVAL_AUTHORIZED=yes
export RCAGENT_EVAL_MODEL_KEY=...          # 只放环境变量，不要写进命令行或文件
# 可选：
export RCAGENT_EVAL_MODEL_BASE_URL=https://api.deepseek.com
export RCAGENT_EVAL_MODEL=deepseek-chat
export RCAGENT_EVAL_CASE_LIMIT=6           # 先用少量用例试跑，控制成本
mvn -B -f backend/pom.xml test -Dtest=RealModelRcaBenchmarkTest
```

输出：`checks/eval/results/eval-<UTC 时间戳>.json` 与同名 `.md` 评分卡。

消融臂：

| 变体 | Prefetch 摘要 | 变更信号 | 中文分块 RAG |
| :--- | :---: | :---: | :---: |
| `baseline` | 关 | 不可用 | 不可用 |
| `prefetch` | 开 | 不可用 | 不可用 |
| `full` | 开 | 可用 | 可用 |

基线臂通过 fixture 数据源不可用来表达“未接入”，而不是伪装工具不存在；模型仍可调用对应工具，
但会得到 `coverage=UNAVAILABLE`，与真实环境中数据源未入库时的表现一致。

### 五维指标口径

| 指标 | 计算方式 |
| :--- | :--- |
| Top-1 根因定位准确率 | `CANDIDATES` 且 `causes[0].description` 命中用例声明关键词；无根因期望的用例按结论匹配计分 |
| 证据引用合规率 | 报告引用的每个 evidenceId 都属于本次运行且已进入模型上下文 |
| 幻觉拦截率 | 被运行时报告校验拒绝的次数 /（拒绝次数 + 成功报告数） |
| 平均诊断轮次 | 每次运行实际完成的模型回合数 |
| 平均 Token / 成本 | `RunBudget` 账本中的 totalTokens 与 estimatedCostUsd |
| 端到端延迟 P50 / P95 | 每次用例执行的墙钟时间（含模型与工具调用） |

评分卡只记录模型名、用例结果与聚合指标；不记录 Key、Base URL 或任何凭证。真实模型存在采样
与网络波动，单次结果不应冒充稳定结论；建议固定模型、重复运行并在报告中注明运行次数。

## 安全与边界

- 绝不在命令行、提交或日志中粘贴真实模型 Key；只通过环境变量注入。
- 结果目录 `checks/eval/results/` 已被忽略；不要把原始结果或凭证提交到仓库。
- fixture 数据是人为编写的标准故障样本，不代表生产容量或线上准确率。
- 该套件只评估诊断与报告质量，不执行任何修复动作。
