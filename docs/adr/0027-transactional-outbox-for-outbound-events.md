# 事务性出站事件与独立租约投递

状态：已采纳。

诊断结论发布、处突审批状态变化与恢复校验结论需要可靠地通知外部系统，但外部 HTTP 不能放进业务事务：超时会拉长锁持有时间，端点故障还会让已经成立的业务写入回滚。采用 PostgreSQL 事务性发件箱（transactional outbox）把“业务状态改变”和“待发送事件”绑定在同一次提交，再由独立投递器在事务外推送。

## 决策

- **同事务入队**：报告完成（`diagnosis_task` 进入 `COMPLETED` 并绑定 `completed_run`）、`remediation_request` 的持久化状态迁移、`recovery_verification` 追加版本，都在同一业务事务里写入一条 `outbound_event`。任一写入失败则整体回滚：回滚后没有事件，提交后恰好一条。写入入口使用 `MANDATORY` 事务传播，未处于调用方事务时直接失败，杜绝提交后补写。
- **稳定事件身份**：`event_id` 是事件行主键并在首次写入时生成；自动重试与人工重投都复用同一个 `event_id`，接收方据此幂等去重。投递器同时发送 `Idempotency-Key` 头。
- **独立投递器**：按固定间隔以条件更新加 `FOR UPDATE SKIP LOCKED` 领取到期事件并写入租约令牌；外部 HTTP 调用在任何事务之外执行；回执后用另一个短事务结算。进程崩溃时租约到期，事件可被重新领取，最多导致至少一次投递。
- **失败退避与终态**：自动重试采用确定性指数退避（初始间隔 × 倍率^(失败次数−1)，上限封顶）。达到配置的尝试上限后进入 `DEAD` 终态，不再自动重试。
- **可查询与人工重投**：`DEAD` 事件通过 API/UI 查询；手动重投只把同一行从 `DEAD` 复活为 `PENDING`（尝试次数归零、清空错误），`event_id` 与载荷不变。并发人工重投中只有一个条件更新成功。
- **成功判定**：接收方必须回显同一 `event_id` 且状态为 `ACCEPTED` 才算送达；传输异常、非 2xx、回执缺失或不匹配都记为一次失败并进入退避。
- **配置与密钥**：Webhook URL 与令牌通过构造器绑定的配置属性从环境注入；日志只记录事件 id、事件类型与错误码，不记录令牌或载荷正文。
- **未配置端点**：事件仍会随业务事务写入并保持 `PENDING`，投递器明确跳过网络调用；业务完成不依赖外部端点可用。

当前事件类型：`REPORT_PUBLISHED`（`DIAGNOSIS_TASK`）；`REMEDIATION_REQUESTED`、`REMEDIATION_APPROVED`、`REMEDIATION_REJECTED`、`REMEDIATION_EXPIRED`、`REMEDIATION_CONSUMED`、`REMEDIATION_DISPATCHED`、`REMEDIATION_DISPATCH_FAILED`、`REMEDIATION_DISPATCH_UNCERTAIN`（`REMEDIATION_REQUEST`）；`RECOVERY_VERIFIED`（`RECOVERY_VERIFICATION`）。

## 取舍

- 至少一次投递意味着接收方必须按 `event_id` 幂等；V0 不提供事件保留期、归档或跨事件顺序保证。
- `DEAD` 是需要人工决定的终态；端点长期恢复后由操作员重投或忽略，系统不会无限重试。
- 出站事件记录业务事实，不替代恢复校验：投递成功只表示外部系统收到通知，不表示故障已恢复。
