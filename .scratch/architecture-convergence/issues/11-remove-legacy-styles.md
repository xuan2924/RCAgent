# 11: 删除旧全局样式体系并建立防回流检查

**What to build:** 前端最终只有一套主要样式机制，不再存在与Tailwind平行的通用布局、颜色和组件样式体系，后续变更可机械检查旧入口回流。

**Blocked by:** 08 — 观测查询页面迁移至统一样式体系；09 — 任务与诊断页面迁移至统一样式体系；10 — 告警、知识与配置页面迁移至统一样式体系。

**Status:** resolved

- [x] 全量核对消费者并删除临时兼容层、遗留通用类和重复Token，不留下另一套实现入口。
- [x] 全局CSS仅保留明确列出的基础设置、字体与必要例外；图表或第三方覆盖保持局部隔离。
- [x] 建立可执行检查，防止Token重复定义与已禁止旧入口回流，优先复用现有工具。
- [x] 完整前端构建、交互回归与必要视觉检查通过；同职责单一入口为验收标准，不以CSS行数代替。
- [x] 更新设计和维护说明，明确后续样式变更方式与例外边界。

## Decisions
- 删除整个旧组件/base控件CSS，仅保留文档默认、reset、减少动画偏好白名单。颜色/阴影/表格/图表尺寸集中在唯一Tailwind theme；新增同色语义用引用，不复制值。
- 统一DataTable的default/trace/alert variants；静态inline styles已迁入utilities，唯一动态例外是Trace深度有界缩进。图表只读取theme数值。
- check:styles成为build前置，禁止全局选择器回流、重复Token、Vue style块、旧类和硬编码色值。它实际检出漏迁UnavailableView后完成迁移。
## Answer
- 完整32文件107测试通过；build/typecheck/check:styles通过。额外使用Tailwind设计系统核对静态utilities，清理两处原本无样式的旧标记。
- 静态核对12列跨组件多根节点默认跨度与650/1100断点，保留局部表格固定列、截断和0/缺失行为。未开展浏览器像素/键盘全站手工验收，公共键盘测试有覆盖；不能将此票视为用户视觉最终验收。
- 无新增依赖；不启动服务/容器。资源清理在最终交付附录记录。

## Review round 1 — corrections
- 独立审查与自查发现机械迁移错误命中业务字符串workspace：角色工具选项、最低人工审批guard和Vue Query namespace。1c3d626恢复真实标识；新增角色选择→提交和workspace AUTO禁用回归。临时重新引入历史错误进行敏感性验证，两项均RED；恢复后六项GREEN。已扫描全部Vue script中的utilities字符串，除明确的CVA/UI variants外无残留。
- 将13处复制徽标统一为StatusBadge的tone/dot variants；静态统计徽标不增加圆点，保留原浅色身份。纠正原form.filter-row、button.stat-card限定被误应用于div的间距/鼠标态，并保留ol/ul记录的原边距。
- 样式检查仅证明入口约束，不证明业务字符串或像素正确；最终仍需父级独立复审及用户浏览器视觉验收。

## Final offline validation and resource ownership
- 最终集成状态（含02/06/12前端交接与审查修复）：`npm run typecheck`通过，`npm test`35文件135项通过，`npm run build`通过（强制check:styles及typecheck），`git diff --check 873f437 HEAD`通过。
- 06追加交接：requestId/version仅作为非秘密客户端意图保存在Pinia，跨登录路由保留；不复制服务端索引状态。NETWORK/503/BUSY/PROCESSING/401/403均保留原请求身份；收到确定结果或明确恢复才释放。15项HTTP边界回归覆盖CSRF和index接口认证拒绝、面板卸载重挂、配置版本变化和迟到旧响应。内存意图不跨完整页面重载持久化；未承诺提供方exactly-once。
- 本次没有创建/运行服务、容器、镜像、卷或业务故障。仅生成本工作树frontend/dist、node_modules测试缓存及7个临时迁移文件；已定向删除dist、.vite、.vite-temp及临时文件，无全局prune。
- npm ci安装的本工作树node_modules保留供独立复审；活跃worktree保留，由父级整合/审查后统一删除。不触碰开发数据或其他工作树。依赖安装报告4个moderate advisories；未擅自更新锁文件/依赖。
- 独立复审须基于最新修复提交，而非2393422之前的迁移中间态；浏览器像素/真实Redis、PG、SSE与模型验收均未执行。
