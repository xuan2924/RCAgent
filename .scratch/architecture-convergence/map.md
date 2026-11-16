# 架构与维护性收敛任务地图

## Notes

- 用户已确认16张票的粒度、阻塞边及Redis落点。01–15已实施、整合、离线验证并完成独立审查修复；16等待真实环境启动授权。
- 范围与共同边界见[功能规格](spec.md)。不修改或关闭原V0任务。
- 执行前保存claimed状态；完成后追加Answer与验证证据，设为resolved并更新本地图。依赖全部resolved后才进入frontier。
- 无依赖不代表同工作区可安全并行；01/02与08、09与15、06与10有重叠区域，应协调交接。
- 第16票另有用户真实环境启动授权门禁，任务发布本身不构成授权。

## Tickets

| 编号 | 任务 | Blocked by |
| --- | --- | --- |
| 01 | [观测页面查询保持原始UTC时间](issues/01-observation-utc.md) | 无 |
| 02 | [统一Trace ID查询契约](issues/02-trace-id-contract.md) | 无 |
| 03 | [Kafka全新数据卷可直接初始化](issues/03-kafka-fresh-volume.md) | 无 |
| 04 | [实际应用装配与配置绑定回归](issues/04-application-wiring.md) | 无 |
| 05 | [Redis接入采集入口限流](issues/05-redis-ingestion-limits.md) | 无 |
| 06 | [Redis协调管理员触发的向量生成](issues/06-redis-embedding-coordination.md) | 05 |
| 07 | [建立Tailwind唯一Token与公共组件基线](issues/07-tailwind-foundation.md) | 无 |
| 08 | [观测查询页面迁移至统一样式体系](issues/08-tailwind-observations.md) | 07 |
| 09 | [任务与诊断页面迁移至统一样式体系](issues/09-tailwind-diagnosis.md) | 07 |
| 10 | [告警、知识与配置页面迁移至统一样式体系](issues/10-tailwind-management.md) | 07 |
| 11 | [删除旧全局样式体系并建立防回流检查](issues/11-remove-legacy-styles.md) | 08、09、10 |
| 12 | [任务状态按业务用途集中表达](issues/12-task-status-semantics.md) | 无 |
| 13 | [显式声明运行授权与恢复能力](issues/13-explicit-runtime-capabilities.md) | 无 |
| 14 | [统一工具定义与分发入口](issues/14-tool-definitions-dispatch.md) | 13 |
| 15 | [集中诊断运行事件同步](issues/15-run-event-synchronization.md) | 无 |
| 16 | [验证含Redis的全新部署并记录现状](issues/16-authorized-fresh-deployment.md) | 03、04、05、06；另需启动授权 |

## Frontier

01–15均已resolved。16的代码依赖均已完成，但尚未获得单独真实启动授权，不启动环境、不标记通过。最终离线验证与审查账本见[验证记录](../../docs/architecture-convergence-validation.md)。

## Decisions-so-far

- 单管理员；不以未来多人竞争保留多余设计，但覆盖重复请求和迟到结果。
- Redis用于HTTP采集限流和管理员向量生成短期协调；PostgreSQL正确性护栏保留。
- 前端统一到Tailwind，保留视觉成果，最终删除平行样式体系。
- NEEDS_ATTENTION继续接收告警上下文，不改变现行业务策略。
- 样式采用扩展、分批迁移、最终收缩；真实部署验证不依赖无关UI工作。

## Fog

- Redis采用固定信号Key原子固定窗口限流；向量生成采用拥有者条件释放、60秒TTL、本地在途容量保护及PG版本/发布fencing。具体参数与理由已记录于05/06及ADR0020。
- 幂等请求历史持续增长，不自动删除；删除任意10000次终生上限。客户端请求身份跨SPA路由保留，不承诺完整刷新持久化。
- 第16票真实启动授权尚未获得；不得提前执行。真实PG迁移/并发、Redis Lua及Kafka新卷尚未验证。
- 浏览器像素/响应式人工验收未执行；现有锁定依赖报告4项moderate advisories，未在本轮擅自升级。
