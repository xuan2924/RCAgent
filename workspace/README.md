# 隔离工作区数据面

生产运行时、材料导入、每运行容量卷、主/子Agent审批、受限产物快照与清理已接线，工作区恒定严格离线（`network=none`）。启用步骤见 `../docs/running.md`。

## 文件与权限边界

- `WorkspacePath`只接受materials/artifacts下受限相对POSIX路径；写和Shell工作目录仅在artifacts。路径240字符，每段128字符，拒绝穿越、反斜杠、控制字符。
- `files.py`逐段dirfd/O_NOFOLLOW，仅打开普通文件；不跟随符号链接或特殊文件。READ最多4096字节，base64输出并标明截断；列表100项/1000次检查、深度8和序列化预算。
- `python:3.13-slim-bookworm`镜像中helper只读。成熟coreutils timeout + util-linux setpriv执行期限监督和降权；固定监督层持KILL/SETUID/SETGID/SETPCAP，实际helper/Shell为65532:65532且无附加组/inheritable/ambient/bounding能力。材料不作为启动脚本执行。
- 固定seed.py在可信非root mount-holder中导入材料并保持tmpfs挂载。材料/产物卷16/64MiB、uid/gid65532、nosuid/nodev；holder和作业均nocopy。实际卷driver/options、归属和挂载在启动前复检，不能依赖名字或仅预检查。
- 每操作短命容器只读根、恒定 `none` 网络、no-new-privileges，256MiB/.5CPU/64PID、16MiB tmpfs，双流8192字节预算；日志驱动none。结束/异常/取消只删除精确登记且归属匹配的资源。
- 无Docker Socket、宿主任意目录、SSH密钥或后端环境进入数据面。可信后端持本地Docker控制权限属于部署信任边界，不适合不信任的多租户宿主。

## 允许的离线检查

```sh
mvn -f backend/pom.xml -q test
python -B -m unittest discover -s workspace -p 'test_*.py' -v
```

Python11项中7通过、4项POSIX检查在Windows跳过；真实镜像、Linux能力撤销/符号链接/配额、网络绕过与Docker隔离须用户另行验收。普通单元测试不连接Docker或真实数据库。

## 构建与运行

用户启用与镜像构建步骤见 `../docs/running.md`。实现者未构建或运行镜像，未创建卷或网络；没有任何真实业务故障注入、业务进程停止或完整模拟修复执行。
