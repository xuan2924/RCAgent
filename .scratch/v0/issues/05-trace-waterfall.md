# 05: Trace 接入与调用链瀑布图

**What to build:** 接入 spans 后，管理员按 Trace 查看真实调用链的层级、耗时和错误，并识别不完整链路。

**Blocked by:** 03 HTTP 日志接入与查询。

**Status:** ready-for-agent

Execution: resolved

## Comments

- 已核对规格 3–5、11、13–15 和现有观测实现。继续复用独立接入凭证、KafkaBatches、ClickHouse HTTP 和读写预算；不新增存储/图表依赖。
- spans 使用非零小写十六进制 traceId（32 位）/spanId（16 位），父标识可为空；只接收已结束 span，开始/结束保留纳秒，单 span 最长 24 小时。重试保持 traceId/spanId 与内容不变。
- 查询按服务、实例、窗口和名称关键字检索；详情限定 24 小时窗口及最多 1000 spans。依据原始父 ID 重建，不以时间相关性补造边；缺失父节点、环、冲突/截断及多根显式标记。
- 即使已收到的关系可连接，也只报告结构可连接，完整性仍为 UNKNOWN（采样或尚未就绪可能隐藏子 span）；无数据不视为正常。
- 瀑布图复用 ECharts 堆叠条形表达偏移/耗时，配可访问明细表；正常、残缺、乱序、错误和查询失败用确定性替身验证，不启动真实服务。

- [x] spans 经受保护的 HTTP 接入、Kafka 和消费者写入 ClickHouse，明确时间精度、标识和重复处理。
- [x] 依据 trace_id、span_id、parent_span_id 重建关系，处理乱序、缺失父节点及异常关系。
- [x] 提供调用链查询及瀑布图，明确标记缺失 span 和不完整链路，不补造关系。
- [x] 优先选择成熟 Vue 兼容可视化能力，核对现有依赖，记录选型必要性。
- [x] 补齐迁移及说明；单元测试覆盖完整、残缺、乱序和错误 spans。

## 交付与检查

- 实现提交 `20875d8`；协议和升级见 `docs/trace-ingestion.md`，长期决策见 ADR 0005。
- 双线审查 Standards 无问题；Spec 发现冲突版本的缺失父标识未汇总，已用先红后绿回归修复，复核 OK。详见 `docs/reviews/trace-ingestion.md`。
- 后端 59 个测试与 Maven package；前端 27 个测试、类型检查及 Vite build；Compose 静态配置与 diff 检查通过。
- 不新增图表依赖；共享引擎约 533 KiB 的构建提示保留。未验证真实 Kafka/ClickHouse、浏览器图形和性能；未运行故障演练。
- 清理本轮 target/dist 和临时审查文件，保留依赖缓存及开发数据。
