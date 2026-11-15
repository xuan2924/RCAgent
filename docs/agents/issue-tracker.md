# Issue tracker: Local Markdown

任务和功能规格存放在 `.scratch/`。

## 文件约定

- 每个功能一个目录：`.scratch/<feature-slug>/`。
- 功能规格：`spec.md`；不替代仓库的 `docs/spec-v0.md`。
- 每个任务独立存放：`issues/<NN>-<slug>.md`，从 `01` 编号。
- 在任务文件顶部附近用 `Status:` 记录 triage 状态，取值见
  `triage-labels.md`。
- 评论和讨论追加到文件底部的 `## Comments`。

## 技能操作

- “发布到 issue tracker”：按上述约定创建文件及必要目录。
- “获取相关 ticket”：读取指定路径；仅提供编号时，在对应功能目录查找。
  无法唯一定位时询问用户。

## Wayfinding

- 地图：`.scratch/<effort>/map.md`，包含 Notes、Decisions-so-far、Fog。
- 子任务：`.scratch/<effort>/issues/NN-<slug>.md`，正文记录问题。
- `Type:` 为 research、prototype、grilling 或 task。
- Wayfinding 使用独立的执行状态：待处理任务未认领，
  认领后 `Status: claimed`，解决后 `Status: resolved`。
- `Blocked by: NN, NN` 记录依赖；依赖全部 resolved 才能开始。
- Frontier：按编号选择未解决、未认领且无阻塞的任务。
- 开始工作前先保存 claimed 状态。
- 完成后将答案追加到 `## Answer`，设为 resolved，
  并在地图的 Decisions-so-far 中追加摘要和链接。
