# 故障矩阵：复跑与证据边界

从含本矩阵的提交检出后，在项目根目录执行：

```sh
mvn -f backend/pom.xml -Pintegration-tests verify -Dit.test=FaultMatrixIT
```

需要本机 Docker、JDK 21 和 Maven。矩阵自行创建并关闭四个随机端口的一次性容器，不挂载开发卷。默认写入 `backend/target/fault-matrix-evidence/run-*`，可传 `-Drcagent.faultMatrix.out=<绝对路径>`。目录内执行 `sha256sum -c SHA256SUMS`。`seed` 只控制试验顺序，不承诺线程竞争胜者固定。每个试验独立断言；任一失败均不会生成完整成功包。

`run-b0cf2a0b-9674-446b-bb95-f644bf3cf69c` 是本次实跑归档：基线 SHA `db3e9f2b41549e7a7ea080a7bc017cef89704bea` 加尚未提交的 Ticket 09 实现，**不是**该基线裸提交的验证结果。Docker Server 29.4.0，Docker VM 报告 16 CPU、7268368384 字节内存；每次竞争 2 线程。429 项单测通过，Failsafe 矩阵 73.54 秒通过。进程退出后按 Testcontainers 标签查询无残留容器。未执行全局清理。

失租复活试验让旧工作线程暂停跨过真实 2 秒 PG 壁钟租约，再让其尝试写入；其他过期窗口使用受控 DB 时间注入。进程退出、HTTP 丢响应是边界模拟，不终止业务进程。SSE 窗口验证无 Redis 订阅者时、按 SSE 使用的 PG 游标跨页读回事件集合，不是浏览器流式传输测试。Kafka 窗口以同组新消费者重新读取未提交的 offset；恢复对照调用真实 Mock 状态机及帧生成器、ClickHouse 指标投影与判定器，不走外部模型或修复 HTTP 接口。`trials.json` 中只含状态、计数和身份指纹，没有原始凭证、模型内容或报告正文。
