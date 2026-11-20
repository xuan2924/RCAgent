# 冻结世界留出评测：仅规则基线已运行

|策略|案例与重复|通过门槛|用量|
|---|---|---|---|
|离线确定性规则|6 个消融视角 + 6 个留出案例，各 3 次|消融 18/18；留出 18/18|不调用模型；无调用，usage 覆盖率不适用|
|默认单 Agent|NOT_RUN_PENDING_LIVE_MODEL|未测|未测|
|隔离多角色|NOT_RUN_PENDING_LIVE_MODEL|未测|未测|

**6 个留出案例重复 3 次仍是 6 个独立案例**，而不是 18 个。开发集的 6 个消融视角来自两个基础场景，也不能视为 6 个独立故障。36/36 是规则在合成观测上的确定性结果，不能推断在线模型质量、成本或相对排名。第 31 个 Span 保留在底层案例，不进入投影；只看到共同症状时规则三次均拒答，没有把不可见调用用作判别证据。

本轮先补全裁判的坏发布、CPU、可配置下游目标及缺证判据，复跑既有 17 项检查，再锁定 scorer SHA-256：`5b1f7d191c2d819794d0b8ce4c5a6a51b79fcdfe4743c4501ccb04cb3b2d65c0`。执行器在调用任何策略前核对此摘要（源码 LF 换行）。规则消费按服务筛选、裁剪后的投影，而非裁判真值；本轮是离线投影评测，未经过线上 ClickHouse/Agent 链路。

`rule/results.json` 含每次运行的策略、集合、案例、序号、时间、锁定版本、各评分项以及引用/用量的分子分母。点耗时仅为本机离线投影与规则诊断耗时。`rule/blind-packets.json` 不含策略、真值或自动评分；给审阅者此文件和 `rule/blind-review.csv`，不提供结果映射。两位审阅者各自独立填写，最后按 blindId 登记分歧、理由与仲裁或保留意见。**目前没有人工判决或分歧数据。** `SHA256SUMS` 覆盖原始结果、盲包、空白模板；副本上填写，不改原始封存件。

## 复跑

```sh
node --test checks/evaluation/*.test.mjs
node checks/evaluation/paired-eval.mjs --mode rule
(cd docs/evidence/stage-5/holdout-eval/rule && sha256sum -c SHA256SUMS)
```

在线前提：操作者预置两套独立本机部署，分别关闭/打开 `rcagent.agent.allow-delegation`，配置相同固定模型版本、工具策略、角色配置、共享总预算、非等待审批。两套部署必须只读同一冻结库（无采集、无其他任务）。**原型后端固定发送 `database=rcagent`；须在隔离环境通过只读 ClickHouse 路由将其映射到 `EVAL_CH_DATABASE`，否则不可运行**。装载器只操作 `rcagent_eval_*`，不能指向开发环境。操作者核验这些部署和数据路由条件后再设置隔离确认。执行器校验两端公开模型设置和工具策略；不会把部署声明当作在线观测结果。

通过环境注入 `EVAL_AUTHORIZED=yes`、`EVAL_FROZEN_ISOLATED=yes`、`EVAL_MODEL_VERSION`、`EVAL_SINGLE_URL`、`EVAL_MULTI_URL`、`EVAL_ADMIN_PASSWORD`、`EVAL_CH_DATABASE`，按需提供 `EVAL_CH_URL`、`EVAL_CH_USER`、`EVAL_CH_PASSWORD`。不要在归档中放凭据。就绪后：

```sh
node checks/evaluation/paired-eval.mjs --mode all
```

`all` 在每案装载一次后才交替运行三方，3 次重复共用同一 UTC 窗口。可用 `--mode single-agent` 或 `--mode multi-role` 独立冒烟，不将分开实跑当作同次配对。模型耗时从提交至终态，token 取自实际 run 的 `/invocations`。未登记的用量不会补零，无法取得 run 身份时停止而不写成功报告。
