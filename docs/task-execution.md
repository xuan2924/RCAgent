# 诊断任务可靠执行

## 通知与所有权

PostgreSQL 保存任务和事务 Outbox。MyBatis 插入两者后统一提交；Kafka 不参与数据库事务。诊断 Topic `rcagent.diagnosis.v1` 两分区，消费者组 `rcagent-diagnosis-v1`，两条消费线程和独立的两线程有界执行池；后续采集消费者必须使用其他 Topic、组和消费容器。

Outbox 每 2 秒领取最多 10 条，使用 `FOR UPDATE SKIP LOCKED` 和 90 秒发布租约。每条 Kafka send 等待确认最多 5 秒，metadata 最大阻塞 1 秒；全部发布完成后批量删除已确认项，失败项批量延后 2–60 秒。数据库确认失败也不会删除通知，可能重复投递，任务条件领取负责幂等。不可用期间保留通知、持续有界重试，不因重试耗尽丢任务。数据库连接池 10、查询超时 5 秒；队列、Kafka buffer 和批次均有上限。

Kafka acks=all、生产幂等、关闭消费自动提交，监听器完成后按 record 提交。数据库故障向监听器传播，基础设施错误无限次、每 3 秒重试而非静默确认。Kafka Topic 不对外开放；格式非法的非 UUID 通知记告警并丢弃，不输出原始消息内容。单节点 Kafka 仅用于本地部署，不承诺高可用。

## 状态与竞争

- QUEUED → RUNNING：条件 UPDATE，领取时生成随机 fencing token，增加 attempts。
- RUNNING → COMPLETED；RUNNING / WAITING_APPROVAL → FAILED。仍有待批请求时不允许完成；要求令牌和未过期租约同时匹配，且执行时间未超限。最终更新若replay_safe=false则改为NEEDS_ATTENTION/SIDE_EFFECT_UNCERTAIN且不发布报告。
- QUEUED / RUNNING / WAITING_APPROVAL → CANCELLED：管理员认证及 CSRF 保护的 POST `/api/tasks/{id}/cancel`。重复取消幂等；其他终态返回 409。取消后旧 Worker 不能写入完成状态。
- RUNNING 租约失效或达到超时：安全阶段回 QUEUED 并同事务产生通知；最多领取 3 次，再失败 RETRY_EXHAUSTED。`replay_safe=false` 的不确定副作用进入 NEEDS_ATTENTION，不重放。

默认租约 60 秒；每 10 秒一次批量心跳与恢复。发布与维护分离调度线程，避免 broker 等待饿死心跳。续租仅更新仍归属本进程、未过期且在 600 秒任务上限内的记录。续租拒绝向执行线程传递中断；执行器必须响应中断、每次工具执行前核对租约，远程调用必须另有超时。每个执行句柄将关闭与中断串行化，防止旧租约中断已复用的池线程。关闭时取消在途和排队 Future、最多等待 5 秒，Worker 使用 daemon 线程，不让拒绝中断的操作阻止 JVM 退出。线程中断不是安全隔离边界，不能保证任意不可中断 Java 操作即刻停止；数据库 fencing 确保它不能覆盖新所有者状态。工作区进程硬限额由 16 实现。

## 当前诊断能力边界

生产模型运行时已接入多信号查询、子角色、审批、查询检查点及工作区。仅在未提供模型密钥时明确 `DIAGNOSTICS_NOT_CONFIGURED`、任务FAILED，不把空执行标记成功。测试模型替身仅存在于测试源码；真实效果由用户验收。

前端任务列表每 5 秒、详情每 3 秒重新读取持久化状态，离开页面由 Vue Query 释放订阅。取消只在后端确认后刷新；错误不乐观伪装为已取消。持久化SSE事件补充实时过程，断线重连按事件ID去重，仍与持久化任务状态对齐。

## 验证边界

单元测试覆盖发布确认/失败、重复通知、失效租约、取消竞争、批量心跳和查询故障；MyBatis 协议替身验证参数映射。未启动 Kafka/PostgreSQL 容器、未运行真正的中断恢复或故障演练，真实事务并发与消费重平衡尚需获授权的组件验证。
