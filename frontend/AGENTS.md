# 前端开发规则

适用于 `frontend/`，同时遵守根目录 `AGENTS.md`。

## 数据流与状态边界

- API 请求与错误处理收口在 `src/api/`；服务端数据由 Vue Query 管理，跨页面客户端状态用 Pinia，局部交互放组件内。
- 路由携带的 UTC 观测窗口在用户未修改时间控件时保持原值透传，避免本地时区转换偏移。
- SSE 订阅统一管理重连、去重与组件卸载释放；断线不表示任务结束，终态停止周期轮询。
- 变更交付前执行 `npm run typecheck && npm run check:styles && npm test && npm run check:api-types && npm run build`。
