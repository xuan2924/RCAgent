# 阶段 2：架构与可维护性收敛（16 张收敛切片）

> **核心目标**：在保留全部可靠性与安全护栏的前提下，修复真实启动与跨层接线隐患，统一前端样式体系，收窄隐晦的 Java 接口与工具分发路径。

## 1. 做了什么 & 修了什么真实问题

1. **真实组合与跨层契约修复**：
   - **UTC 保真**：统一前端观测查询窗口模型，未编辑时间控件时直接透传路由里的原始 UTC ISO 时间，修复夏令时重复小时下二次点击查询偏移 60 分钟的问题。
   - **Trace ID 契约**：统一前后端及接口间的 `traceId` 校验与展示契约。
   - **Kafka 新卷初始化**：在 `compose.yml` 增加一次性 `kafka-volume-init` 容器（仅 `chown 1000:1000 /data` 后退出），解决非 root Kafka Broker 在全新命名卷无写权限的问题。
   - **真实应用装配回归**：新增真实组件扫描与配置绑定测试（如 `SecurityBeanRegistrationTest`、`ModelPropertiesTest`），避免 `@Import` 切片测试漏掉生产 Bean 冲突。
2. **引入 Redis 短期协调（初版）**：
   - 将 HTTP 三信号采集入口限流接入 Redis；
   - 为管理员触发的向量索引引入 Redis 短期拥有者锁与 PG `embedding_request` 请求表（V17）。
3. **前端统一样式与状态同步**：
   - 全量页面迁移到 Tailwind v4 `@theme` 唯一 Token 体系（`frontend/src/style.css`）与可控公共组件（`Button`、`StatusBadge`、`DataTable`、`TimeRangePicker` 等），删除旧全局 CSS 兼容层并加入 `npm run check:styles` 防回流检查。
   - 抽离 `run-event-synchronization.ts`，集中处理历史事件与 SSE 实时事件的合并、去重和重连对齐。
4. **收窄后端接口与工具分发**：
   - 删除 `DiagnosticRuntime`、`RoleDelegations` 中绕过授权的便利构造器，`AgentJournal` 等能力改为显式实现。
   - 引入 `ToolDefinitions` 与 `DiagnosticToolDispatcher`，把原本靠工具类多层装饰 + `@Primary` 隐式选中的入口收拢为统一元数据与显式 switch 分发。
   - 集中表达任务状态语义谓词，修正在并行审批场景下错误冻结兄弟角色正常 `AUTO` 工具调用的问题。

## 2. 本阶段暴露的新问题（催生阶段 3）

架构收敛解决了“接线歪、样式乱、隐式入口多”的问题，但还有几块负担偏重：
- **数据库约束与向量状态双账本过重**：业务表之间大量物理外键和 SQL `JOIN` 增加了维护心智；向量协调同时存在 Redis 锁、本地信号量、`knowledge_vector` 租约与 `embedding_request` 状态，很容易出现状态分叉。
- **工作区联网控制面过重**：`workspace_network`、动态桥接网络与 Squid 代理带来了复杂的生命周期竞争（创建与清理栅栏竞态），与 V0 定位偏离。
- **低资源本地部署与观测发现**：缺少“页面直接查看有哪些服务/指标可查”的目录发现接口，也缺少适应 7 GiB Docker VM 的低内存 Compose 编排。
