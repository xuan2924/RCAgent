# 初始切片与 MyBatis 审查

基点 `2521585`，审查提交 `80a63d5`；两个独立只读 reviewer 分别执行 Standards / Spec。范围为 01、用户追加的 MyBatis 要求和 02 存储基础，**不是完整 V0 验收**。原始审查均为 OK with notes，不构成真实运行认证。

## Standards

1. **P1，硬性违例：认证错误缺少类型。** SecurityConfig 返回空 401，与运行文档 `{code,message}` 及 backend/AGENTS 接口错误语义不符。已统一 401/403/登录失败 JSON，并补回归测试。
2. **P2，硬性违例：禁用动作缺可访问说明。** 登录和创建任务禁用按钮未使用 Tooltip。已使用 Reka Tooltip + 可聚焦包装组件，保留进度文字。
3. **P2，硬性违例：语义色绕过 Token。** 次要文字、错误、Badge 色值内联且重复。已提取为统一语义 Token。
4. **P2，启发式异味：任务状态使用原始字符串。** ExecutionStore 接受字符串，适配器运行时校验。暂保留，完整状态机在 02 后续实现时统一类型；当前映射边界和数据库 CHECK 均限制状态。

正面结论：提交信息符合中文格式；MyBatis 参数绑定、显式 DTO 投影和任务/Outbox 事务边界符合规则；文档未将替身测试称为真实数据库验证。

**汇总：4 项（3 项硬性、1 项判断性）；最高 P1 已修复，剩余状态类型建议随 02 推进。**

## Spec

1. **P2：认证错误丢失含义。** API 客户端把所有 401 转为重新登录，路由把网络故障也重定向登录。已保留 INVALID_CREDENTIALS 响应；仅 401 跳登录，网络/服务故障显示可重试的不可用页面；补客户端和路由测试。
2. **P2：管理员名称长度不一致。** 配置无限长，前端和 JDBC Session 上限 100。已补 `@Size(max=100)`。

正面结论：没有发现范围膨胀；原生 UUID、Instant 映射、参数化 SQL 和同事务 Outbox 符合规格第 7 节。未证实启动或事务缺陷，但 MVC slice / JDBC double 不验证生产启动、会话持久化、迁移排序或真实回滚。

**汇总：2 项，最高 P2，均已修复；PostgreSQL 运行验证仍未执行。**

## 本地验证记录

- 后端 15 项单元/边界测试通过；包括真实 MyBatis 引擎 + JDBC 协议替身，不连接数据库。
- 前端 11 项测试、vue-tsc、Vite 构建通过。
- Maven 打包、Compose 静态 `config --quiet`、`git diff --check` 通过。
- npm 生产依赖审计 0 项；全部依赖仍有 4 项 moderate 开发期传递依赖告警（js-beautify/glob/editorconfig/minimatch）。已升级 Vitest 移除 critical 告警，不运行公开测试服务器、不处理不可信测试输入；未宣称全依赖审计清零。
- 未启动服务、容器、性能负载或故障演练，未连接模型；浏览器视觉与真实数据库集成尚未验证。
- 清理本次 target、dist 及临时审查 diff；保留开发依赖缓存，不删除开发数据或无关资源。
