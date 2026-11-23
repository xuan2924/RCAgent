# 产品验收补充：回源放大、多信号贡献、人工取证耗时

前两项已实跑，第三项仅完成协议与采集工具。基线 `4c046e1` + 本次工作区实验脚手架；JDK 21、Node 24，未修改产品逻辑。Docker 引擎不可用，未启动服务或使用模型密钥。

## 1. 服务发现：请求合并会不会把不同窗口的数据也合并？

[DiscoveryFanInTest](../../../backend/src/test/java/io/rcagent/telemetry/DiscoveryFanInTest.java) 调用实际 `ObservationDiscovery.services` 和 `VolatileReadCache`。基线绕过缓存，实验组所有查询冷 miss，降级组的 Redis 接口替身每次抛连接异常。ClickHouse 传输接口替身计数并按查询窗口返回不同服务名。显式等待所有调用重叠再释放源读取，不用延迟差推算访问次数。

|同一轮 16 个调用分属多少个窗口|直查|冷 miss + 单机合并|Redis 异常 + 单机合并|
|---:|---:|---:|---:|
|1|16|1|1|
|4|16|4|4|
|16|16|16|16|

数值为每轮 `transport.query` 次数。每格独立跑 3 轮，共 27 轮、432 个返回值，逐个核对窗口。**同键才减负，不同键没有收益；这里证明的是单进程重叠读的回源次数和结果隔离，不是 ClickHouse QPS、缓存命中率或实测耗时。** [逐轮 CSV](discovery-fanin.csv) 来自本次 Surefire 输出。

## 2. 多信号为什么值得做？对同一案例移除证据再评分

[实验](../../../checks/evaluation/signal-contribution.mjs)复用已有规则基线、冻结输入、只读观测投影与锁摘要裁判。每个案例只投影一次，不重抽样；只改变诊断器能看到的来源，裁判也只能用该组实际可见的引用来验证。测量首选机制、支持性引用以及健康/缺证处理，不是只测猜中关键词。[逐案四组结果](signal-results.json)。

|同一案例的输入|日志|日志+指标|日志+链路|全部|
|---|---:|---:|---:|---:|
|独立合成留出案例：达到原裁判门槛|5/6|5/6|6/6|6/6|
|开发集：两个基础场景的 6 个消融视角|3/6|4/6|6/6|6/6|

- 在 4 个可定位的留出案例中，日志支持 3 个，链路额外支持 `ea72`：原日志只描述发货超时；客户端 Span 指向 `HTTP carrier-directory`，耗时 2.8 秒。能判定下游调用慢，不能判定对方哪台机器故障。
- `7ca3` 的判别 Span 排在第 31，超出 30 项可见范围，全部信号组仍然拒答；健康案例仍判为无异常。拒答不是故障命中。
- 留出集没有指标行，不能据此说指标没用；开发视角 `a301` 中，连接池排队指标确实使结果从缺证变为有据候选。开发与留出分母不合并。均为**规则投影回放**，不是线上模型准确率、人工耗时或真实生产故障。

## 3. 人工首证耗时：可以开测，尚无受试数据

[采集表与汇总工具](../../../checks/evaluation/first-evidence-study.mjs)。负责人事前封存六个参与者没见过的同版本案例和证据快照：S1–S4 可定位、S5 健康、S6 缺证；锁定每例正确服务、可接受机制和支持它的证据。用实际产品生成辅助报告，不把离线规则输出冒充 Agent 报告。组织者保管映射与答案，只在每轮开始时发任务，参与者不接触裁判或完整方案。

- 两人各做 6 轮，每人每案只看一次，各做 3 轮人工、3 轮辅助。同一案例由不同的人分别用两种方式处理；表内固定顺序，分两人独立操作，期间不共享答案。两组可查同样的原始数据，只有辅助组使用诊断平台的报告与引用。
- 从接手告警计至**首次提交**「服务 + 判断 + 可回查的原始证据」。两组同一时点开表，辅助组须计入排队和报告生成时间，不预先展示已生成报告；首次提交错误记 `wrong`，300 秒未提交记 `timeout`（不可删除或只比成功者）。健康/缺证分别要求识别无异常/拒绝归因及给出理由。独立评审不看组别，先判对错，主持人再录入秒数。
- 不对应任何真实同事身份，只用 A/B。`--template` 生成主持人空表；每条填 `status=correct/wrong/timeout` 和 `seconds`。空表、缺行、改组别均不能产出成功率。汇总并列完成数、错判、超时、成功样本中位耗时与双组都正确案例的配对差；健康/缺证不进定位耗时。**2 人 × 6 案只能作试点，不作显著性或 MTTR 结论**。另存脱敏的提交证据和裁判记录以便追问。

## 复跑

```sh
mvn -o -q -f backend/pom.xml '-Dtest=DiscoveryFanInTest,VolatileReadCacheTest,ObservationDiscoveryTest' test
node checks/evaluation/signal-contribution.mjs > /tmp/rcagent-signal-results.json
node --test checks/evaluation/*.test.mjs
(cd docs/evidence/product-acceptance && sha256sum -c SHA256SUMS)
# 人工试点：输出到新文件，切勿覆盖已有记录
node checks/evaluation/first-evidence-study.mjs --template > /tmp/new-study.json
# 完成真实试验及独立判分后，再执行：
node checks/evaluation/first-evidence-study.mjs --summarize /tmp/new-study.json
```

本次上述三个 Maven 类 9 项通过，Node 评测检查 25 项通过。测试里的虚构计时仅验证统计逻辑，不是实验结果。
