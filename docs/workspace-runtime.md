# 隔离工作区运行接线

离线生产接线已完成双轴审查，见 `reviews/workspace-offline-runtime.md`。按目标联网生产接线及完整票16已通过双轴审查，见 `reviews/workspace-final.md`；实现测试与真实Linux容器验收分别记录。

## 离线执行链

管理员在任务详情导入文本材料（首次分配前），设置工具策略workspace=CONFIRM并在部署端显式启用后，Agent可选择workspace工具，kind=READ/WRITE/LIST/SHELL，path只限materials/artifacts相对路径。WRITE/SHELL仅在artifacts；seconds默认10、范围1–30。工具最低人工确认，AUTO被服务端提升CONFIRM；默认DENY。审批继续绑定完整参数、任务及当前租约，子角色须显式配置该工具且与父权限取交集。兄弟角色等待审批时，已获批子角色仍可执行；workspace的unsafe/safe条件更新均接受RUNNING/WAITING_APPROVAL，并保留租约与未解决操作集合检查。

确认后先持久化操作及replay_safe=false，再分配本运行卷并通过固定seed.py写入材料；材料总计256KiB、64份、每份64KiB/16000输入字符，入库前脱敏，首次分配后冻结。可信65532用户的mount-holder只执行固定seed helper并保持tmpfs挂载，不执行材料。材料卷16MiB、产物卷64MiB，holder和作业均启用nocopy，镜像挂载点与卷根均归65532，避免Docker默认copy-up覆盖所有权；所有作业材料ro/产物rw；holder存续620秒并受625秒timeout监督，数据库expires_at负责到期清理。

每次操作使用短命容器，固定镜像ID、只读root、默认none网络、no-new-privileges、限定能力监督+低权限子进程、256MiB/0.5CPU/64PID、16MiB临时目录和双流8192字节输出上限。脚本/后台进程随容器强制移除终止，产物卷在同一运行操作间保留。SDK控制调用有独立有界调用槽、期限和客户端transport预算，详见workspace-design.md；不启动宿主机Shell、不自动拉镜像。

结束或异常时仅清理已登记container/anchor/volume确切身份，核对完整归属标签，检查失败闭合；定期专用调度器每30秒处理一个过期/失效租约会话，按持久化最近尝试时间轮转，单个失败资源不阻塞其他会话。清理失败保留pending，管理员仅可在任务非活动状态显式重试。资源清理不重放命令，也不解除UNCERTAIN操作的人工处理状态。未知副作用导致任务进入NEEDS_ATTENTION：不论根运行抛错还是子角色失败被主运行吸收，最终条件更新均检查replay_safe，禁止把未解决副作用的报告发布为COMPLETED。当前不提供强制续跑按钮。创建回执不确定且尚无绑定ID时，暂时查不到精确资源名称不证明未创建，仍保留pending供人工核对，避免迟到创建逃过清理登记。

## 材料、产物与审计

- `/api/tasks/{task}/workspace`返回独立DTO：启用状态、材料元数据、最近50条操作、最近10个运行会话、部署目标白名单及最近50条联网资源登记（目标、固定公网IPv4、网络/代理精确名称与ID、状态）。不回显Docker daemon地址或凭证。
- `POST .../workspace/materials`须confirmed=true和管理员会话/CSRF，真实actor来自Principal；路径与内容在服务端校验，拒绝真实宿主路径。
- `POST .../workspace/sessions/{run}/cleanup`须明确确认且任务终止；审计保存真实确认人。只按该task/run持久化资源清理。
- 卷是临时分析空间。要保留产物，Agent须在结束前READ具体artifacts文件，最多4096字节UTF-8文本快照随操作记录持久化（解码后脱敏、再编码；二进制不发布为文本，截断时只裁掉末尾不完整UTF-8字符）；截断显式标记，下载名加.partial。大文件或未读取文件不保证保留；不是通用持久文件存储。下载不执行脚本。
- 工作区结果标为WORKSPACE，不冒充当前遥测查询，不能代替必须进行的真实观测查询。操作请求、退出/终止类型、受限输出与清理状态可审计；审批申请及实际管理员另在现有审批记录显示。

## 用户启用步骤（仅说明，不授权实现者运行）

可信后端需要本地Docker控制权限，数据面容器绝不持有Socket。叠加配置通过必填WORKSPACE_DOCKER_GID仅给后端增加Socket补充组，支持rootful Linux标准Socket路径；禁止chmod666或切换root来绕过权限。rootless/其他Socket路径需单独适配。默认配置关闭、不连接daemon；镜像须由用户先构建。Compose叠加文件显式授予可信后端socket权限：

```sh
# 用户在rootful Linux Docker宿主机取得实际Socket组ID；后端仍为非root UID10001
export WORKSPACE_DOCKER_GID="$(stat -c '%g' /var/run/docker.sock)"
docker compose -f compose.yml -f compose.workspace.yml --profile workspace-build build workspace-image workspace-proxy-image
docker compose -f compose.yml -f compose.workspace.yml up -d --build
```

不必启动workspace-image或workspace-proxy-image服务；它们仅作为构建入口。独立后端可设置WORKSPACE_ENABLED=true、WORKSPACE_DAEMON为本地unix/npipe、WORKSPACE_IMAGE为已构建可信镜像。不得将不可信镜像当作隔离监督层，不支持TCP Docker地址或远程SSH。

## 按目标联网

- 默认 `WORKSPACE_NETWORK_TARGETS` 为空，所有操作离线。启用需Linux Docker Engine 28或以上、本地已构建 `WORKSPACE_PROXY_IMAGE`（默认rcagent-workspace-proxy:v0）；使用Bookworm维护的Squid代理，不另写通用代理或防火墙服务。部署配置例如 `WORKSPACE_NETWORK_TARGETS=docs.example.org:443`，这里只是格式示例，不代表真实服务或准许实际连接。
- 仅SHELL接受可选 `networkTarget`，必须精确匹配部署白名单中的小写完整域名:443；不接受IP、通配符、URL或内网授权。命令、cwd、seconds和networkTarget一起进入既有完整参数审批指纹；任何变化、子角色或新租约不继承旧授权。AUTO仍升为CONFIRM。
- 批准后可信控制面在2秒调用槽内解析该域名；拒绝包含非公网IPv4的结果，忽略IPv6，必须至少一个公网IPv4。选中IPv4随V15意图持久化，在单操作Squid静态hosts文件固定；代理和作业DNS均指向自身127.0.0.1，代理禁用外部DNS，避免重绑定和通过任意域名查询泄漏材料。静态地址不可用则操作失败，不切换未固定地址。
- 每操作创建 `internal` + IPv4/IPv6 `isolated` 的独立bridge网络，实际inspect检查驱动、内部标记、IPv6关闭及gateway选项。**仅internal不足以隔离宿主桥地址**。普通作业不连接出网bridge、不发布端口；代理独占双网连接，禁用IP转发、capabilities、新增权限，非root、只读根、128MiB/.25CPU/32PID/16MiB tmpfs及60秒硬超时。后端检查代理健康、资源约束和精确网络身份后，才允许启动作业。
- Squid先以 `dstdomain -n` 拒绝未授权主机，再限制443与CONNECT，然后拒绝非公网/IPv6；不做IP反查授权，也不先为任意请求做DNS。作业使用代理环境变量方便兼容，但**隔离边界是实际网络拓扑、DNS限制和代理ACL，不是环境变量**。跳转到其他主机必须新CONNECT，会被拒绝。
- CONNECT只限制目标，不保证HTTPS应用层只读或内容安全；隧道内的请求、命令和数据传输仍须管理员审查。不提供真实业务控制接口/凭证或SSH工具，不得利用允许的目标绕过模拟修复审批。
- V15在变更前保存确定名称及网络/代理创建开始标记；V16为作业增加独立的提交开始标记，联网/DNS准备失败且尚未提交作业时可跳过不存在的作业，而旧数据保守迁移为已开始。跳过未提交作业使用同一条件UPDATE原子检查未开始/无ID/待清理，与beginCreate互斥；联网清理先建立CLEANUP_PENDING栅栏再读取创建标记，避免使用旧快照跳过迟到创建。资源创建回执后绑定ID；失败进入待清理状态。从未开始创建的资源可跳过，已开始但回执未知且名称暂时不存在的仍待核对。迟到资源先验证归属并持久化ID再删除，删除代理在删除网络前。作业与网络均清理成功才可记录已清理；作业清理失败时仍尝试撤销网络权限。没有网络成功/清理成功证据，不解除副作用护栏。

一手依据：Docker [网络/DNS](https://docs.docker.com/engine/network/)明确 `--dns=127.0.0.1` 指容器自身；[gateway modes](https://docs.docker.com/engine/network/port-publishing/#gateway-modes)说明isolated桥无宿主地址；Squid [ACL](https://www.squid-cache.org/Doc/config/acl/)说明dstdomain的-n禁止反查。静态hosts与关闭代理DNS共同避免TTL重解析扩大目标，不能只依赖一次解析后又让代理自行解析。

## 验证

后端全量test（326项，复审修正后）及此前package、前端typecheck/test（30文件102测试）/build通过；Python11项中7通过4项Linux/POSIX条件检查在Windows跳过。新增测试覆盖拒绝未批准目标时不解析DNS、不触Docker；网络/代理创建顺序、固定IPv4与隔离inspect、未知创建清理、网络清理失败不标记作业clean、目标变更重新审批、空配置绑定。所有Docker、DNS、持久化和时间行为为SDK/存储替身；没有创建真实容器/卷/网络、构建镜像、连接真实数据库或关闭业务进程。真实Linux降权、quota、网络/文件隔离及PG迁移并发均未验收。
