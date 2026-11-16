# 07: 建立Tailwind唯一Token与公共组件基线

**What to build:** 应用外壳和公共基础组件使用统一Tailwind Token与组件variants，保留当前未提交视觉方向，为其余页面提供唯一的新样式入口。

**Blocked by:** None (can start immediately).

**Status:** resolved

- [x] 核对并保留当前工作区视觉成果，明确色彩、间距、字体、焦点、禁用及状态表达。
- [x] 同类设计Token有单一事实源，不保留独立的第二套Token；同步设计说明。
- [x] 应用外壳和公共基础组件实际迁入新基线，重复结构通过组件与variants复用，不新建平行通用CSS体系。
- [x] 旧页面仅保留列明用途的临时迁移兼容，标明由第11票删除，不继续扩展旧样式。
- [x] 完成构建及公共组件的交互、键盘焦点、禁用提示和必要视觉检查，记录未验证项。

## Decisions
- 保留873f437视觉身份与尺寸；不回滚为旧蓝色设计。Tailwind @theme为Token唯一源，阴影/缓动归入theme，同色语义Token引用已有Token。
- 公共状态使用CVA tone变体；外壳、帮助、时间选择器直接使用Tailwind utilities/响应式变体，继续复用Reka焦点与Tooltip。
- 临时兼容仅供尚未迁移的08观测、09诊断、10管理页面；11统一删除。已无消费者的外壳/公共类先删除。
## Answer
- build/typecheck通过；PendingButton.test.ts两项（真实焦点/禁用原因、文本状态）及router/ObservationWindow六项通过。JSDOM缺失ResizeObserver以浏览器边界替身补齐。
- 无浏览器截图条件，像素、窄屏实际渲染未验收；保留原尺寸、650/1100断点和浅色状态。
- 无服务/容器/卷/镜像；本worktree活跃待父级整合，dist及临时迁移脚本将在最终检查后定向清理。
