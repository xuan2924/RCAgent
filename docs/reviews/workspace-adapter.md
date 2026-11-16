# 工作区Docker适配器基础切片双轴审查

范围 `cc2dd93...6c6ac6c`；实现 `6772898`，修正 `6c6ac6c`。**只审查未接线的适配器/操作账本/网络策略契约，不代表票16完成。**

## Standards

初审67ca188f-f7da-4413-8c82-4708854e7a06指出输出drain超时仍被当完整输出，以及SQL使用SELECT *违反ADR0002。修正为OUTPUT_INCOMPLETE/truncated和显式列投影。

复审31070293-6caa-4099-a8f4-c3b0e4c5c01a：**PASS**，无剩余硬性或可操作启发式问题。

## Spec

初审77493168-449b-4ecf-a785-c139c75dcffa指出同步Docker控制调用可能无限等待，deadline从start返回后才开始，以及输出不完整问题。修正为有界控制调用槽（最多2线程、无排队、每调用2秒）、准备总预算、start前命令期限、独立清理/关闭预算及本地客户端连接/响应/连接数限制；取消但未返回的底层调用保留原槽，不无限创建替代线程。

复审801f9999-6129-4844-83d8-b090c74af1bb：**PASS，仅限本基础切片**。

## 验证边界

定向DockerWorkspaceExecutorTest、WorkspaceNetworkPolicyTest、WorkspaceJournalTest共10项通过，包含阻塞start与不结束输出流替身。不调用Docker daemon，不运行容器或真实DB。后续未提交材料/session/seed实现明确排除在本审查外。完整生命周期、产物、授权与Agent/UI接线以及联网实际资源仍需完成，不能关闭票16。
