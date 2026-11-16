# V0 实施设计与验证账本

规格入口：[spec-v0.md](spec-v0.md)。开始基点：`2521585ddfee41c0c038cdfd8ec2588c84b9fe77`。

## 实施顺序与测试边界

用户授权实现者决定参数和测试边界。逐个垂直切片推进，不将脚手架视为功能完成。

- 管理员 HTTP / 任务应用接口：测试认证、参数、创建查询及取消；单元测试不证明 PostgreSQL 事务隔离。
- 调度存储接口：测试重复消息、租约、取消竞争及安全恢复；真实 SQL 语义需另行组件集成验证。
- 接入与查询公共接口：测试转换、空值、错误、链路重建及关联；不声称单元测试验证 Kafka/ClickHouse 性能。
- 模型运行时接口：确定性模型替身测试自主工具调用、预算、引用、子任务和审批；不预置生产结论。
- 前端 API 边界和业务组件：验证加载、失败、空值、提交及事件释放；不替代用户浏览器验收。
- 模拟动作与观察器接口：可控时间和替身验证状态，不运行完整故障演练。

## 首个切片

后端 Java 21、Spring Boot 3.5.16、Maven；Spring Security 会话认证，BCrypt 管理员密码散列由环境注入。Spring Session JDBC 保存会话（8 小时），重启不使任务丢失。生产 Cookie Secure，开发显式关闭；SameSite=Lax、HttpOnly，写请求使用 CSRF。轮换密码后须删除旧会话。无默认密码。

PostgreSQL 17（pgvector 镜像复用同一库），Flyway 迁移；用户追加要求引入 MyBatis，采用 Starter 3.0.5 + XML Mapper，详见 ADR 0002。时间使用 UTC ISO-8601（数据库 timestamptz），范围闭开，最长 24 小时；任务列表游标分页，每页最多 100。状态 QUEUED 明确表示未执行，不伪造报告。

前端 Vue 3 / TypeScript / Vite、Pinia、Vue Query、Vue Router、Tailwind、Reka UI、lucide；shadcn-vue 风格可控源码组件。npm 锁文件作为版本事实来源。

### 视觉设计

当前视觉基线以用户既有“脉策”改版为准（独立基线提交873f437），不恢复早期配色。雾白工作区、靛蓝主操作、深蓝灰文字、青色证据提示；Inter/中文系统字体与 JetBrains Mono 标识字体；236px侧栏与独立滚动正文，650px以下纵向排列。颜色、阴影、字体、间距以 `frontend/src/style.css` 的 Tailwind `@theme` 为唯一事实源，本文不复制色值。

样式采用 Tailwind utilities 与组件 variants；Button、StatusBadge、PendingButton、HelpTip、TimeRangePicker 为公共交互入口。状态使用浅底深色与文字，不以颜色代替含义；禁用原因保留可聚焦 Tooltip。原始布局尺寸保留为任意值，不借收敛重新设计布局。原生交互继续复用 Reka UI。

迁移阶段：07外壳/公共组件；08观测与图表；09诊断；10管理；11删除所有临时全局布局/组件规则。07期间 style.css 旧规则仅兼容尚未迁移的观测、诊断、管理消费者，不得新增旧类。删除规则以前先核对全仓消费者。离线组件测试不替代用户浏览器响应式和像素验收。

## 验证纪律

只运行编译、类型检查、单元测试、构建和静态配置检查。未授权运行容器集成、真实性能负载、故障注入或完整模拟闭环。不得修改勾选状态来掩盖未完成项。一次性本地构建产物在完成验证后清理；依赖缓存不纳入 Git。

## 标准采集源

OTLP 独立 protobuf Kafka Topic 通过官方协议类映射到共享入库边界；Prometheus 与 Kafka 明确独立时间/交付语义，见 [OTel 接入说明](otel-ingestion.md) 与 ADR 0007。Java 示例复用既有 BOM，仅引入稳定 API 与 Logback，由外部 Agent 提供 SDK。Collector/Prometheus 采用 observability 分组。当前仅验证协议样本、构建、静态配置；不将示例编译或 Collector validate 当作真实 Java Agent 接入验收。

## 有界尾部采样

复用固定版本 Collector 原生处理器，采用错误/慢调用/正常概率策略及有限等待、数据和决策缓存。Trace/拓扑查询把总体覆盖未知与结构缺失分开，空结果也返回采样边界。Go 仅存在于 `checks/collector`，直接验证官方内存组件，不新增生产语言或 Worker；详见 [尾部采样说明](tail-sampling.md) 和 ADR 0008。

## 独立模拟数据源

`mock/` 复用 Java 21、Spring Boot 与官方 OTLP protobuf，只合成观测并走标准入口，不把模拟状态置入生产诊断后端。独立凭证、实例/版本护栏和有界不可变帧重试将阶段控制与数据可见性分开；重启不承诺状态或回执无损恢复。参数、指标语义及用户操作见 [Mock 源说明](mock-source.md)、ADR 0009。仅编译/单元/静态检查，不启动源或演练闭环。

## 告警归档与任务关联

独立凭证接收 Alertmanager v4；完整标签身份、语义事件去重、生命周期优先级与业务分组冷却分开。MyBatis 通过告警护栏/候选任务行锁和批量写入保持任务、Outbox及上下文的短事务一致性；来源时间保存为纳秒 BIGINT，避免时间戳舍入破坏发生周期。协议、限制与失败语义见 [告警接入说明](alert-ingestion.md)、ADR0010。

前端沿用白底蓝色工作台，以归档表格而非健康统计卡并列呈现告警和任务状态；弹性名称列提供原生展开，状态/时间/操作列固定 Token 宽度，长文本按纯文本呈现。使用既有 Button、PendingButton、Vue Query 与图标，不新增依赖。组件测试覆盖加载、错误、空归档、长名称、缺失值、分页、截断和状态分离；未执行浏览器视觉验收或真实告警/数据库集成。

## 规则与数据就绪

默认两级ERROR日志速率规则由Prometheus计算，Alertmanager复用独立Webhook凭证，在内部告警网络上路由/抑制/去重，不开放宿主管理端口。官方promtool/amtool只做样本与静态检查，不启动服务。就绪策略复用现有查询，按目标窗口/信号有限重试，保留等待、已见观测、数据不足、读取失败及未检查语义；并发2，不新增后台任务队列。

任务详情新增同一设计语言的“观测可见性”区块，以信号事实和实际窗口为主，不展示健康统计或用绿色代表成功；选项为原生可访问控件，操作沿用PendingButton，服务端状态交给Vue Query。就绪结果独立于诊断任务状态，不是完整入库水位；调用方的租约控制与事件持久化仍由运行时负责。见 [规则与就绪说明](alert-rules-readiness.md)、ADR0011。

## Tailwind收敛维护约定（票11）

迁移兼容层已删除。页面布局、控件、状态和响应式只通过Tailwind表达；重复表格框架使用DataTable的default/trace/alert variants，状态用StatusBadge tone，按钮用Button variants。不可恢复.panel/.badge等语义CSS入口，也不在scoped style中复制一套框架。新增同类颜色/字体/阴影必须复用或扩展style.css的唯一@theme；相同颜色只保留一处值，语义别名引用它。

全局CSS白名单：文档字体/前景/背景与字体渲染；box sizing、body默认排版、原生控件字体继承；系统减少动画偏好。除此不含布局或组件选择器。ECharts采用chart-theme.ts从theme读取颜色和几何数值，data-chart只用于拓扑画布局部Tailwind变体。Trace深度缩进是唯一动态style：仅由返回深度（最多12）计算几何位置，不定义颜色或通用布局规则。Reka/ECharts库内部运行时样式不属于自建样式系统。

`npm run check:styles`检查重复Token、全局选择器白名单、Vue style块/静态inline style、旧类和硬编码色值；`npm run build`强制执行它。检查不证明像素一致，独立浏览器仍须验收长名称/ID、缺失与0、禁用原因、650/1100断点及键盘焦点。当前仅离线构建和组件公共行为验证。
