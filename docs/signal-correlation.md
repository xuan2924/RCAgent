# 关联证据与服务依赖拓扑

## 入口

管理员在调用链 Span 明细中选择“按此版本查看关联证据与拓扑”，携带服务、实例、Trace ID 及查询窗口；也可从侧栏“关联与拓扑”手动输入范围。导航只携带这些标识和时间，不将状态消息、属性或日志内容放入 URL。

拓扑节点和可访问服务列表均可用于跨服务排查；切换服务清除旧实例筛选，保留已提交时间窗口。边的示例证据可返回具体 Trace。图表复用 ECharts GraphChart，无新增依赖；箭头表示观测到的父关系，错误同时显示文字和颜色。

Trace 可使用纳秒窗口，日志/指标使用毫秒。前端导航对 start 向下、end 向上对齐至毫秒，显式提示扩大后的关联窗口；超过 24 小时则不自动查询，要求用户调整，不静默裁剪。原始 Trace 查询导航仍保留精确纳秒参数。

## GET /api/correlation

需要管理员会话。参数：service、start、end 必填；instance、traceId、metricName 可选；metricKind 为 GAUGE（默认）或 COUNTER。start/end 必须是毫秒精度、递增、左闭右开、最长 24 小时。

服务直接复用 LogQueries 和 MetricQueries：

1. 指定 Trace ID 时优先取最多 100 条匹配日志；未指定则 linkedLogs.state=NOT_REQUESTED、page=null。
2. 独立读取同服务/实例/窗口的最多 100 条日志作为时间上下文，各项分类：
   - TRACE_ID：与指定标识相同，只证明标识关联，不证明故障因果。
   - UNLINKED：无 Trace ID，不补造标识。
   - INVALID_TRACE_ID：无效标识，例如历史日志中的全零值；不强行对应 Span，也不改写历史内容。
   - OTHER_TRACE：其他 Trace 的日志，仅时间上下文。
   - HAS_TRACE_ID：日志有合法标识，但本次未指定关联目标。
3. 指定 metricName 时按同服务/实例/窗口查询 RAW 指标，最多 500 点；单位与标签保持分组，不把时间相关当成调用关系。未指定则 metrics.state=NOT_REQUESTED、result=null。

响应保留 start/end、source=CLICKHOUSE、consistency=INDEPENDENT_QUERIES。关联日志可能同时出现在时间上下文，不应把两份列表相加当作事件总量。各部分暴露截断，NO_DATA 仅表示目前未取得数据，不表示正常或不存在异常。任一实际查询失败返回明确错误，不伪装成空结果；最多三个顺序、有界查询，没有循环轮询。底层使用公共读取并发、超时和返回体积预算。

## GET /api/topology

需要管理员会话。参数：service、start、end 必填；instance 可选。窗口规则复用 Trace 查询，支持纳秒且最长 24 小时。

- 先按目标服务、实例和窗口检索前 50 个候选 Trace。实例筛选只决定候选 Trace，不抹去这些 Trace 内跨服务/跨实例的父节点。
- 一次批量读取所有候选 Trace 在窗口内开始的 spans，最多 2000 个观测版本，额外读取一条判断截断。采用类型化 `Array(String)` 参数，不执行逐 Trace 的数据库查询；无候选时跳过 Span 扫描。
- 对每条 Trace 复用 TraceAssembly；每条仍最多 1000 个版本，缺失、环、冲突和多根均保留提示。只使用重建中保留的父边，去除同服务边后按服务对聚合。
- 服务节点包含全部保留版本涉及的服务、实例、唯一 Span 标识数、含 ERROR 的标识数及冲突标识数；不丢弃冲突替代版本涉及的服务。
- 边包含 observedRelations、errorRelations 和最多 20 个 `(traceId,parentSpanId,spanId)` 示例。ERROR 仅统计被调用侧 Span 的标记；这些不是请求总量、真实错误率或全环境依赖覆盖率。示例截断由 examplesTruncated 单独标识。

响应包含节点、边、逐 Trace issues、restrictions、candidateTraceIds、truncated、completeness、state、窗口与来源。候选/版本截断、候选暂未返回或结构异常会暴露限制；即使没有已识别缺失，完整性也只是 UNKNOWN。空拓扑不代表没有上下游，孤立服务仍显示，不推测缺失的边。两个数据库读取不是原子快照，采样、TTL 和入库延迟可能改变可见观测。

API 中的独立服务可供后续 Agent 直接复用，必须保留关联方法、范围及限制，不能丢掉 UNKNOWN/INCOMPLETE 再输出确定结论。

## 迁移、依赖与检查

复用现有 logs/metrics/spans 表，无新增迁移、存储依赖或图表依赖。已有卷仍需先应用 04/05 的建表脚本，见各自接入说明。

类型化 HTTP 参数遵循 [ClickHouse HTTP 接口](https://clickhouse.com/docs/interfaces/http) 的 `param_<name>` 约定。适配器测试检查数组绑定、半开窗口及容量，不冒充真实 ClickHouse 执行验证。

本轮验证：后端 67 个测试，前端 37 个测试、类型检查和构建，Maven package、Compose 静态配置、diff 检查通过。新增图表共享后，Vite 自然拆分的最大图表引擎 chunk 约 474 KiB（gzip 164 KiB），本轮不再出现 >500 KiB 提示；没有调高阈值，也没有宣称渲染性能已测试。

未执行真实 Kafka/ClickHouse、浏览器渲染、性能负载或故障演练。图表测试检查 renderer 输入与交互转发，页面测试覆盖正常、空、失败、跨服务导航与时间边界；这些不替代真实环境验收。
