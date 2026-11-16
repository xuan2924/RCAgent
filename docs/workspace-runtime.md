# 隔离工作区运行接线（票16进行中）

当前新增离线生产接线，**尚未完成显式目标联网资源创建，票16仍未完成**。此前基础切片PASS不覆盖此文件对应的session/material/UI接线；后续需独立复审。

## 离线执行链

管理员在任务详情导入文本材料（首次分配前），设置工具策略workspace=CONFIRM并在部署端显式启用后，Agent可选择workspace工具，kind=READ/WRITE/LIST/SHELL，path只限materials/artifacts相对路径。WRITE/SHELL仅在artifacts；seconds默认10、范围1–30。工具最低人工确认，AUTO被服务端提升CONFIRM；默认DENY。审批继续绑定完整参数、任务及当前租约，子角色须显式配置该工具且与父权限取交集。

确认后先持久化操作及replay_safe=false，再分配本运行卷并通过固定seed.py写入材料；材料总计256KiB、64份、每份64KiB/16000输入字符，入库前脱敏，首次分配后冻结。可信65532用户的mount-holder只执行固定seed helper并保持tmpfs挂载，不执行材料。材料卷16MiB、产物卷64MiB，holder和作业均启用nocopy，镜像挂载点与卷根均归65532，避免Docker默认copy-up覆盖所有权；所有作业材料ro/产物rw；holder存续620秒并受625秒timeout监督，数据库expires_at负责到期清理。

每次操作使用短命容器，固定镜像ID、只读root、none网络、no-new-privileges、限定能力监督+低权限子进程、256MiB/0.5CPU/64PID、16MiB临时目录和双流8192字节输出上限。脚本/后台进程随容器强制移除终止，产物卷在同一运行操作间保留。SDK控制调用有独立有界调用槽、期限和客户端transport预算，详见workspace-design.md；不启动宿主机Shell、不自动拉镜像。

结束或异常时仅清理已登记container/anchor/volume确切身份，核对完整归属标签，检查失败闭合；定期专用调度器每30秒处理一个过期/失效租约会话，按持久化最近尝试时间轮转，单个失败资源不阻塞其他会话。清理失败保留pending，管理员仅可在任务非活动状态显式重试。资源清理不重放命令，也不解除UNCERTAIN操作的人工处理状态。未知副作用导致任务进入NEEDS_ATTENTION：不论根运行抛错还是子角色失败被主运行吸收，最终条件更新均检查replay_safe，禁止把未解决副作用的报告发布为COMPLETED。当前不提供强制续跑按钮。创建回执不确定且尚无绑定ID时，暂时查不到精确资源名称不证明未创建，仍保留pending供人工核对，避免迟到创建逃过清理登记。

## 材料、产物与审计

- `/api/tasks/{task}/workspace`返回独立DTO：启用状态、材料元数据、最近50条操作、最近10个运行会话。不回显Docker地址或凭证。
- `POST .../workspace/materials`须confirmed=true和管理员会话/CSRF，真实actor来自Principal；路径与内容在服务端校验，拒绝真实宿主路径。
- `POST .../workspace/sessions/{run}/cleanup`须明确确认且任务终止；审计保存真实确认人。只按该task/run持久化资源清理。
- 卷是临时分析空间。要保留产物，Agent须在结束前READ具体artifacts文件，最多4096字节UTF-8文本快照随操作记录持久化（解码后脱敏、再编码；二进制不发布为文本，截断时只裁掉末尾不完整UTF-8字符）；截断显式标记，下载名加.partial。大文件或未读取文件不保证保留；不是通用持久文件存储。下载不执行脚本。
- 工作区结果标为WORKSPACE，不冒充当前遥测查询，不能代替必须进行的真实观测查询。操作请求、退出/终止类型、受限输出与清理状态可审计；审批申请及实际管理员另在现有审批记录显示。

## 用户启用步骤（仅说明，不授权实现者运行）

可信后端需要本地Docker控制权限，数据面容器绝不持有Socket。默认配置关闭、不连接daemon；镜像须由用户先构建。Compose叠加文件显式授予可信后端socket权限：

```sh
docker compose -f compose.yml -f compose.workspace.yml --profile workspace-build build workspace-image
docker compose -f compose.yml -f compose.workspace.yml up -d --build
```

不必启动workspace-image服务；它仅作为构建入口。独立后端可设置WORKSPACE_ENABLED=true、WORKSPACE_DAEMON为本地unix/npipe、WORKSPACE_IMAGE为已构建可信镜像。不得将不可信镜像当作隔离监督层，不支持TCP Docker地址或远程SSH。

## 尚未完成

精确目标联网目前只有WorkspaceNetworkPolicy/Squid ACL/internal+isolated网络策略契约；尚无实际代理/网络生命周期或参数授权接线，因此当前执行器拒绝任何网络字段并固定none，**不能声称已交付规格的按目标联网授权**。必须继续实现并复审后才能关闭票16。

## 验证

当前后端全量test/package、前端typecheck/test（30文件101测试）/build通过；Python11项中7通过4项Linux/POSIX条件检查在Windows跳过。所有Docker、持久化和时间行为为SDK/存储替身；没有创建真实容器/卷/网络、构建镜像、连接真实数据库或关闭业务进程。真实Linux降权、quota、网络/文件隔离及PG迁移并发均未验收。
