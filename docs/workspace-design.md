# 隔离工作区设计草案（票16，未实现）

本文件记录方案推演和核对来源，不表示能力已经交付，也不授权启动容器。已开始实现路径/操作契约、SDK请求约束与固定文件helper，当前部分进度及验证边界见`workspace/README.md`；生产接线仍缺失，最终以票16验收为准。

## 已核对的复用入口

- docker-java官方transport文档明确HttpClient5支持Unix Socket、Windows Npipe、stdin attachment，并列为长期支持方案。已加入docker-java-core与docker-java-transport-httpclient5 **3.7.1**；Maven Central元数据已确认该发布版本存在。理由：成熟Docker API与Socket传输，不自写宿主机命令或Docker HTTP协议。
- Docker官方文档确认CPU/内存默认无约束，必须显式配置；`network=none`仅保留loopback；根文件系统只读与只读材料挂载需要分别设置。
- Docker local volume支持`type=tmpfs,device=tmpfs,o=size=...`。可以为任务数据设置硬容量，而不是只限制模型文件工具、却允许Shell填满宿主机磁盘。tmpfs并非持久存储；停止/卸载后必须考虑数据丢失。
- 如支持按目标授权联网，应使用成熟代理ACL（如Squid）配合Docker internal网络，不把`HTTP_PROXY`环境变量本身当作隔离边界。

## 拟采用的边界（仍需实现与测试）

1. **控制面/数据面分离**：可信后端通过Docker SDK编排，Agent作业容器永不挂载Docker Socket、宿主机任意目录、SSH密钥或后端凭证；镜像/daemon地址由部署环境控制，不接受模型参数。禁用时不连接daemon，不自动拉取镜像。
2. **每操作短命容器**：共享仅属于父任务/运行的材料与产物容量受限卷；材料只读、产物可写。每操作结束/超时/输出超限后销毁容器，避免后台子进程跨越命令期限或继承下一次联网授权。可用只执行固定持有命令的可信anchor维持tmpfs卷挂载，结束时统一回收。
3. **候选资源值**：材料16MiB、产物64MiB；作业256MiB/0.5CPU/64PID，单次最长30秒、模型输出8KiB。必须另外约束并发、临时目录、上传/产物数量及数据库保存的材料体积；这些值已进入请求契约，尚未接入生产配置或真正创建资源。
4. **路径与工作目录**：模型只提交受限相对POSIX路径；读限材料/产物，写限产物。不可只做字符串前缀判断；固定只读文件helper需逐段dirfd + O_NOFOLLOW，拒绝symlink与穿越。Shell可读镜像自带文件，但不能访问宿主机或其他任务。
5. **超时不可由作业禁用**：外部Docker期限与容器内固定超时监督双层。考虑使用成熟coreutils `timeout` + `setpriv`，可信监督与低权限作业UID分离，作业去除全部有效/保留能力和新增权限；如监督需要有限SETUID/SETGID/KILL/SETPCAP能力，必须只属于固定监督层，不能让模型脚本继承。避免自写高权限通用进程服务器。
6. **网络**：默认none。若实现显式目标授权，按操作创建internal网络和无凭证代理，代理再接出网网络；作业只能到代理。代理只允许完整目标主机/端口，并拒绝内网、回环、链路本地、元数据与非公网地址；禁止跳转/隧道扩大目标。部署白名单与审批参数双重限制。CONNECT不保证应用层只读，须明确网络授权风险，不提供真实业务控制接口或SSH。若这部分未实现，不得通过审批假装已启用，票16也不能据此宣称完整完成。
7. **权限与审计**：新增工作区工具在已有策略上落实能力下限；Shell/写入不能被AUTO配置绕过确认，子角色继续取父权限交集。记录指纹/审批、命令、cwd、受限脱敏输出、退出/终止原因和资源身份；生成脚本不等于执行获批。
8. **副作用与恢复**：执行前持久化操作记录并标记不可盲重放。多个并行操作的安全标记必须由未完成/不确定操作集合决定，不能一个操作结束就清除另一个的风险。已知完成、超时终止和完成不确定须区分；票17负责安全检查点，不能以新建容器掩盖未知写入。
9. **生命周期**：导入材料与可保留产物应有MyBatis元数据及大小限制；临时卷不是唯一持久化。清理只根据完整所属标签、任务/运行ID和已登记资源ID执行，检查失败时闭合，禁止按模糊名字删除。清理失败进入可见待处理状态，提供只针对本应用资源的授权重试，不碰开发数据。

## 续作：执行适配器与持久化操作护栏（未接线）

新增DockerWorkspaceExecutor：已有配额卷的前/后检查、固定镜像ID与离线容器策略、8192字节双流预算、活跃检查/外部期限/容器内timeout、身份验证后的force-remove与脱敏结果；WorkspaceResourceJournal在Docker create前保留确切名称、返回ID后绑定，清理失败保持pending。MyBatisWorkspaceJournal/V12在操作前持久化replay_safe=false，只有已知结果、清理成功且没有其他未完成/不确定操作时才条件解除；取消或失效租约不能被late finish复活。

适配器复查修正：控制面使用独立最多2线程、无排队的有界调用槽；每次SDK调用至多等待2秒，创建准备总预算10秒，命令deadline从start调用前开始，清理和client/stream关闭各有独立预算。被取消但底层尚未返回的调用仍占原槽，不通过不断补线程逃逸并发上限。生产客户端工厂另设2秒连接、35秒响应、每客户端4连接；本地unix/npipe控制socket不进入作业。输出drain一秒未完成明确OUTPUT_INCOMPLETE/truncated，不当作完整结果或安全完成。

这些类尚未注册为可用Agent执行器：材料/产物持久化、卷/anchor创建与清理重试、授权入口与UI仍需完成。当前不创建任何真实Docker资源，不能把SDK替身测试当作Linux隔离验收。

网络策略新增独立契约：部署精确host:443白名单、每操作目标确认、Squid CONNECT限制及非公网/IPv6拒绝；**仍未启用网络能力**。核对Docker官方端口发布文档后发现仅internal网络仍可达宿主桥地址，应同时要求gateway_mode_ipv4/ipv6=isolated；作业DNS还须禁用/限定，代理双网连接不能扩大作业网络。此策略必须经实际资源创建后检查，不能仅靠HTTP_PROXY变量或ACL字符串宣称隔离完成。

补充一手资料：https://docs.docker.com/engine/network/port-publishing/#gateway-modes 明确isolated模式不给bridge分配地址；https://www.squid-cache.org/Doc/config/http_access/ 给出按顺序匹配ACL语义。

## 主要待落地项

Docker SDK适配、工作区操作及所有权记录、卷/容器/代理生命周期、固定文件helper及镜像、上传/产物UI、策略最低确认要求、父取消传播、操作结果审计和清理契约。需用SDK/存储边界替身验证；Windows主机不能伪称验证Linux dirfd、symlink或容器隔离。实际容器验收仍需用户另行授权。

## 一手资料

- https://github.com/docker-java/docker-java/blob/main/docs/transports.md
- https://repo.maven.apache.org/maven2/com/github/docker-java/docker-java-core/maven-metadata.xml
- https://docs.docker.com/engine/containers/resource_constraints/
- https://docs.docker.com/engine/network/drivers/none/
- https://docs.docker.com/reference/cli/docker/container/run/
- https://docs.docker.com/reference/cli/docker/volume/create/
- https://docs.docker.com/engine/storage/tmpfs/
- https://static.squid-cache.org/Doc/config/http_access/
- https://wiki.squid-cache.org/SquidFaq/SecurityPitfalls
- https://man7.org/linux/man-pages/man1/setpriv.1.html（能力集合、降权与失败时不执行程序的语义）
