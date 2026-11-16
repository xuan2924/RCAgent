# 隔离工作区数据面基础（票16进行中）

当前只有路径/操作契约、Docker SDK请求约束、固定文件helper及镜像定义；**尚未连接到生产运行时，也没有可用的工作区API或Agent工具**。不能据此宣称已有完整隔离执行、联网审批、生命周期或产物保留能力。

## 已写入的约束

- `WorkspacePath`采用受限相对POSIX路径，不解析成后端宿主机路径。只识别materials/artifacts；写和Shell工作目录仅在artifacts。路径240字符、每段128字符，段内仅ASCII字母、数字、点、横线和下划线，拒绝空段、`.`、`..`、反斜杠和控制字符。
- `files.py`在Linux容器内逐段使用dirfd/O_NOFOLLOW；读写只接受普通文件，特殊文件/符号链接不作为内容打开。材料不写入。默认读4096字节（base64保真并标记截断）；列表最多100项/1000次检查、深度8，并限制序列化大小。
- 数据面镜像使用`python:3.13-slim-bookworm`，固定文件helper不可写。成熟coreutils timeout与util-linux setpriv执行降权；不以命令黑名单替代容器隔离。
- Docker请求策略：只读根文件系统，禁用网络，材料只读/产物可写的两个本运行命名卷，256MiB内存及同值memory-swap、0.5CPU、64PID、16MiB受限临时目录，日志驱动none，no-new-privileges，禁止privileged和自动端口发布。
- 可信timeout/setpriv监督层需要KILL、SETUID、SETGID、SETPCAP四项能力；SETPCAP用于撤销bounding set。真正的helper/Shell子进程为65532:65532，清除附加组、inheritable/ambient/bounding能力后exec，不能继承监督权限。尚未在真实容器验证该过程。
- 材料/产物卷请求为local tmpfs，大小16/64MiB，uid/gid65532，nosuid/nodev。只定义请求选项，尚未创建卷。使用/清理前需要完整所属标签验证；后续适配器还必须绑定已登记资源ID并在启动前复检实际挂载与容量，不能依赖名字或仅一次预检查。

## 验证

不构建镜像、不运行容器的检查：

```bash
mvn -f backend/pom.xml -q -Dtest=WorkspaceBoundaryTest test
python -B -m unittest discover -s workspace -p 'test_*.py' -v
```

当前Windows主机：Java SDK/路径/操作契约5项通过；Python路径/拒绝契约5项通过，Linux dirfd/符号链接/特殊文件检查3项明确跳过。跳过不等于通过；Linux单元测试只使用TemporaryDirectory，不访问业务目录。真实镜像构建、降权、资源限额和容器集成仍待单独授权。

## 后续接线

- 持久化工作区/操作及资源身份；副作用前标记不可盲重放，记录授权、cwd、命令、结果和受限输出。
- 有界Docker客户端/并发、取消、超时及归属验证后的清理，材料导入与产物保留；不能让命名卷在竞态中被自动重建为无配额卷。
- 主/子权限及最低人工确认要求；当前未注册任何workspace工具，不存在通过AUTO策略直接执行Shell的路径。
- 显式目标联网：需完整代理与内部网络边界，尚未实现，不接受任何网络目标授权。
- 管理员界面与审计。详见`docs/workspace-design.md`，票16仍不能关闭。

基础切片双轴审查记录：`docs/reviews/workspace-foundation.md`。后续新增`WorkspaceOutput`提供stdout/stderr共享的硬字节预算、分帧UTF-8解码和溢出标记，5项回归通过；只是内部原始输出收集器，必须在后续执行器接线时落实溢出终止及发布前脱敏，不能将此视为已经实现Shell输出管理。
