# 多场景诊断评测

离线验证（不访问网络）：

```sh
node --test checks/evaluation/*.test.mjs
node checks/evaluation/eval.mjs
```

### 冻结世界配对评测

`frozen/bundles.mjs` 提供 `shuffledIds()` 与 `bundleFor(id)`。编排器持有不透明 ID；参赛策略只获本案 `task` 和隔离观测库的只读访问权，不得读取案例注册表、其他案例或 `frozen/judge/truth.json`。`loadFrozen(bundle, { database, origin })` 仅接受本机 `rcagent_eval_*` 专库；须预先有 `rcagent` 中的三张模板表。该函数会清空目标库对应三表。每案只加载一次、等待全部行数校验成功，再把返回的同一 UTC 任务窗口交给所有策略。不能在尚有读者时重装该库。装载器凭据通过 `EVAL_CH_USER`、`EVAL_CH_PASSWORD` 注入，不给参赛者。

裁判调用 `scoreFrozen({ truth, report, runId, evidence, invocations, latencyMs })`；`evidence`、`invocations` 必须由编排器从当前 run 的只读 API 获取，不接受参赛者自报。`pass` 是门槛；同时保留机制命中、额外错因、有效/支持引用、拒答、误报与成本各项。无引用或无调用时相应比率为 `null`。规则是针对已登记机制的可复核判据，不是通用自然语言裁判；追加机制时需同时追加可观察判别信号和反例。

### 原有实时 smoke

实跑必须由操作者授权，仅允许本机 HTTP 地址。先启动并配置独立本地环境、真实模型与 Mock；初始 Mock 阶段必须是 `NORMAL`。仅在进程环境注入 `EVAL_AUTHORIZED=yes`、`EVAL_ADMIN_PASSWORD`、`MOCK_CONTROL_TOKEN`，可选 `EVAL_ADMIN_USERNAME`、`EVAL_URL`（默认 localhost:8080）、`EVAL_MOCK_URL`（默认 localhost:8091）。模型密钥由后端环境注入，脚本不读取或输出模型密钥。

```sh
node checks/evaluation/eval.mjs --execute
```

脚本依次切换五类模拟阶段，每阶段采样 `EVAL_SAMPLE_SECONDS`（默认30，10–600），创建任务并等待最多 `EVAL_TIMEOUT_SECONDS`（默认600，30–1800）。运行时不存在运行中人工审批，脚本也不触发审批、不注入真实故障、不启动或清理容器。结束/异常时使用 epoch/revision CAS 恢复 `NORMAL`，不会覆盖其他操作者的新状态；进程被强杀或控制接口不可达时须人工核验恢复。

输出只有任务 ID、评分和统计，不包含原始报告、日志、凭据。根因命中是候选原因中的中英文关键词启发式，需人工复核；强引用必须指向本运行已保存且非空的 ClickHouse 观测。健康噪声场景要求 `INSUFFICIENT_EVIDENCE` 且无候选原因。轮次统计 `MODEL_ROUND` 事件（单 Agent），耗时为任务端到端时间；失败进入分母，无报告不计成功，无引用的引用率为 null。结果不宣称真实环境准确率，只有授权实跑才产生测量结果。
