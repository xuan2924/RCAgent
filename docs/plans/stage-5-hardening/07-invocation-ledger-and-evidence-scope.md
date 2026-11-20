# 07: 极简模型调用账本、唯一工具调用身份与证据实际范围（2B-核心）

**What to build:** 让每一次诊断运行与工具取证做到“查过什么说得清、花掉多少算得清、失租迟到不越权”：模型调用前先登记内部 `invocationId`，返回后无业务写权单次落账真实用量或显式 `USAGE_UNKNOWN`；工具调用以系统唯一 `invocationId` 取代模型会话内的 provider call ID，并在证据与前端工作台中完整呈现实际查询子窗、基线前置窗、标签选择器与截断状态。

**Blocked by:** 03: 默认单 Agent 只读降险、零等待拒批与前端证据入口修复（1D）, 06: 一步切换 PostgreSQL 任务队列与有界准入（2A）

**Status:** done (Docker 未启动，AgentAttributionIT 待 Docker 启动后统一补跑)

### 极简持久化与归因契约

- **独立调用账本（无业务写权）**：记录 `(invocation_id, task_id, run_id, actor_role, child_id, round_no, mode, state, input_tokens, output_tokens, total_tokens, finish_reason, latency_ms, started_at, finished_at)`；调用前写 `STARTED`，返回或中断后按 `invocation_id` 在独立短事务单次更新为 `COMPLETED` / `FAILED` / `USAGE_UNKNOWN`，严禁借此获取写证据或发布报告的权限
- **精简运行 manifest**：记录本次运行的 `inputDigest`、模型名与关键参数、有效工具目录、预算上限及提示词摘要（不保存密钥或隐藏思考）
- **证据范围元数据**：每份证据绑定唯一 `invocation_id` 与结构化 `scope_json`（实际 `service`、实际查询窗口、基线比较的前置窗口、实例与标签选择器、源端截断与展示裁剪标记、采集 run 与采用 run）

- [x] 新增顺序 Flyway 迁移落地极简模型调用账本、精简运行 manifest 及证据 `invocation_id` / `scope_json` 字段
- [x] 每次模型调用在发起远端请求前先登记账本，请求返回或异常中断后单次落账真实用量或 `USAGE_UNKNOWN`；真 PG17 验证在运行失租、取消或超时后，迟到回执仍能补记已登记调用的用量，但写入证据或发布报告的成功数为 `0`（已编译，实跑待 Docker 启动）
- [x] 每次工具调用分配内部唯一 `invocationId` 并贯穿事件、证据与恢复检查点；provider call ID 仅用于模型会话协议；多信号与日志工具的返回信封准确填写实际查询子窗、基线前置窗、实例与 `labelKey/labelValue` 及截断标记；元数据发现、知识引用与空查询结果严禁通过报告判别证据校验
- [x] 前端时间线优先按后端 `invocationId` 精确配对（彻底根治父子/双子同 `call_0` 串线）；前端证据卡片补齐日志模式聚合、指标基线双窗与直方图分位数展示；指标观测页支持透传与展示 `labelKey`/`labelValue` 及子时间窗
- [x] 四类契约 fixture（双角色同 provider call ID、日志 `severity` 透传、指标标签与子窗下钻、基线双窗范围）端到端测试与前后端门禁全绿
