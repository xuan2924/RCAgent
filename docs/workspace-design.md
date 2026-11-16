# 隔离工作区设计与实现边界

原草案已落实为控制面适配器、MyBatis操作/会话/联网资源账本、固定数据面helper、最低人工确认的Agent工具及管理员UI。运行/配置细节见 `workspace-runtime.md`；基础和离线接线分别有 `reviews/workspace-foundation.md`、`reviews/workspace-adapter.md`、`reviews/workspace-offline-runtime.md`。联网及完整票16已在 `reviews/workspace-final.md` 双轴PASS；实现交付不代表真实Linux隔离已验收。

## 技术复用与边界

1. **控制面/数据面**：可信后端使用docker-java core/httpclient5 3.7.1，支持本地Unix Socket/Npipe；不用宿主Shell、远程TCP Docker或SSH。模型不选择镜像、daemon、挂载、capabilities或任意网络。容器绝不得到Docker Socket、宿主任意目录及后端环境变量。
2. **短命操作与运行卷**：材料16MiB只读、产物64MiB可写的local tmpfs卷由可信非root holder保持挂载。命名、卷标签及实际driver/options复检；nocopy防默认镜像目录复制覆盖所有权。每操作容器独立，后台子进程不跨操作或继承下一次联网授权。
3. **文件与监督**：固定Python helper以dirfd/O_NOFOLLOW限制文件工具路径；Shell仍可读镜像文件，不能突破容器挂载。coreutils timeout + util-linux setpriv分离固定监督与无能力65532子进程。固定镜像ID、只读root、无新增权限、CPU/内存/PID/输出/临时目录配额都进入请求和实际inspect核验。
4. **SDK预算**：每适配器最多2调用线程、SynchronousQueue不排队、每调用至多2秒；底层取消未退出时继续占槽，不无限补线程。离线作业准备10秒，联网准备20秒，操作1–30秒（默认10），输出drain1秒未完成明确OUTPUT_INCOMPLETE。生产transport连接2秒、响应35秒、每客户端4连接；清理和close有独立短预算。阻塞DNS复用同样有界槽。
5. **权限与恢复**：workspace默认DENY，AUTO升CONFIRM；完整参数、任务和租约绑定授权，子权限与父权限取交集。V12先持久化unsafe操作再分配资源，只有已知结果+全部清理+无其他不确定操作才能清除replay护栏。最终任务写入再检查replay_safe，根失败/子失败被吸收均不能发布未知副作用报告。
6. **持久化与生命周期**：V13保存受限脱敏材料、冻结点及会话，V14持久化清理尝试时间避免饥饿，V15保存每操作目标、固定IPv4、网络/代理创建意图、精确身份和清理状态；V16独立标记作业提交并以CAS协调清理。创建前登记、响应后绑定，迟到发现先持久化身份再删除。未知创建的暂时缺席不是不存在证明。清理不解除UNCERTAIN，不触碰无关数据。
7. **网络**：默认none；精确小写host:443同时受部署白名单和参数审批限制。Linux Docker28+的internal+isolated桥不配置宿主桥地址；只有限权Squid代理双网连接，作业只有内网连接和loopback DNS。控制面验证并固定公网IPv4；Squid静态hosts与禁用外部DNS防止解析重绑定和任意DNS查询。ACL使用dstdomain -n，先拒绝未批准域名/端口/方法，再做非公网检查；CONNECT不是应用层只读保证。
8. **材料与产物**：管理员确认导入，服务端脱敏及限制64份/256KiB。首次分配冻结。临时卷不是永久文件存储；显式READ可持久化4096字节脱敏UTF-8快照，截断多字节尾部单独标明；二进制不发布为文本。UI提供记录、快照下载、联网状态和终态清理确认。
9. **真实执行接口边界**：`WorkspaceExecutor`是明确的隔离执行接口，当前只有Docker工作区实现，不实现真实环境SSH或任意业务控制。模拟修复必须走预定义操作/独立管理员确认，生成脚本不授权执行。

## 验证边界

采用SDK、解析器及存储边界替身，测试安全配置、完整审批参数、持久化条件、资源归属、未知/迟到资源、清理轮转、受限输出和主/子运行终态；不构建镜像或创建实际资源。Windows不支持的POSIX单元检查跳过并明确记录。用户另行验证Linux能力撤销、文件逃逸、真实配额、网络/代理绕过、真实PG迁移与并发；不能将替身结果宣传为容器安全认证。

## 一手资料

- https://github.com/docker-java/docker-java/blob/main/docs/transports.md
- https://repo.maven.apache.org/maven2/com/github/docker-java/docker-java-core/maven-metadata.xml
- https://docs.docker.com/engine/containers/resource_constraints/
- https://docs.docker.com/engine/network/drivers/none/
- https://docs.docker.com/engine/network/ （--dns指容器网络空间）
- https://docs.docker.com/engine/network/port-publishing/#gateway-modes （isolated桥无宿主地址）
- https://docs.docker.com/reference/cli/docker/container/run/
- https://docs.docker.com/reference/cli/docker/volume/create/
- https://docs.docker.com/engine/storage/tmpfs/
- https://www.squid-cache.org/Doc/config/acl/ （dstdomain -n禁止IP反查）
- https://www.squid-cache.org/Doc/config/http_access/
- https://raw.githubusercontent.com/squid-cache/squid/v6/src/ipcache.cc （静态hosts条目锁定；仍同时禁用外部DNS以失败闭合）
- https://man7.org/linux/man-pages/man1/setpriv.1.html
