# 前端开发规则

适用于 `frontend/`，同时遵守根目录 `AGENTS.md`。

## 组件、样式与依赖

- 复用现有技术栈（Vue 3 + TypeScript + Tailwind v4 `@theme` + Reka UI + Vue Query + Pinia + ECharts），不重复实现已有基础交互，不引入第二套样式系统。
- 样式统一写在 `src/style.css` 的 `@theme` 与公共组件变体（`Button`、`StatusBadge`、`DataTable` 等），保持 `npm run check:styles` 通过。
- 状态不单靠颜色表达；长文本截断需保留可访问的全文查看方式；缺失值显示 `-` 或 `暂无`，有效 `0` 正常显示。

## 数据流与状态边界

- API 请求与错误处理收口在 `src/api/`；服务端数据由 Vue Query 管理，跨页面客户端状态用 Pinia，局部交互放组件内。
- 路由携带的 UTC 观测窗口在用户未修改时间控件时保持原值透传，避免本地时区转换偏移。
- SSE 订阅统一管理重连、去重与组件卸载释放；断线不表示任务结束，终态停止周期轮询。
- 变更交付前执行 `npm run typecheck && npm run check:styles && npm test && npm run check:api-types && npm run build`。
