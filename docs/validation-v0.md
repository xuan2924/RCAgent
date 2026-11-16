# V0 交付验证记录

本记录区分实现者离线验证与用户真实验收。最终工作区实现 `7d1c935`，票22在其基础上整合部署/验收文档；各模块双轴审查见 `docs/reviews/`。以下数据来自本轮实际命令输出，非性能或真实环境结果。

## 已执行

| 范围 | 命令/方式 | 结果与边界 |
| --- | --- | --- |
| 后端 | `mvn -f backend/pom.xml -q test` | 326项、0失败/错误/跳过；含MVC、模型/SDK/DNS/存储替身、MyBatis映射和离线Mock生成帧→OTLP解码→查询→恢复判定，不启动业务服务 |
| 后端打包 | `mvn -f backend/pom.xml -q -DskipTests package` | 通过；票22重新打包最终代码 |
| Mock | Maven test及skipTests package | 21项通过、打包通过；纯生成器/控制状态/MockMvc等测试，未启动Mock源或切换运行中场景 |
| Java OTel示例 | `mvn -f examples/java-otel/pom.xml -q -DskipTests package` | 通过；未运行应用或附加Agent |
| 前端 | `npm run typecheck`、`npm test`、`npm run build` | 30文件102测试通过，类型检查及生产构建通过；与票22仅文档整合前的同一前端代码一致 |
| 工作区Python | `python -B -m unittest discover -s workspace -p 'test_*.py' -v` | 7通过、4项Linux/POSIX检查在Windows明确跳过；不是容器隔离证明 |
| Compose核心 | `docker compose --env-file .env.example config --quiet` | 通过，只解析占位配置，不连接daemon或启动资源 |
| Compose分组 | 同上分别加observability、mock profile | 均通过，无服务运行 |
| 完整组合 | 同上加compose.workspace.yml及observability/mock/workspace-build profile | 原组合解析通过；补充Socket权限后以合成GID4242重新静态展开通过，未构建镜像/启动资源，不证明宿主实际组权限 |
| Socket授权契约 | `python -B -m unittest discover -s checks/deployment -p '*_test.py' -v` | 3项通过：核心无Socket组、工作区缺GID拒绝、仅非root后端得到指定补充组与Socket；仅Compose解析，屏蔽继承秘密，不打印配置 |
| 性能脚本 | Node语法/4项纯函数测试、Bash语法、environment.test.sh | 通过；环境测试中的启动/删除文案来自Docker命令替身，**没有真实启动或清理任何容器** |
| 文档 | Git diff whitespace检查、交叉核对配置/迁移/API/状态 | 更新过时“未接线”说明，纠正证据上限至128、主子审批活动状态、动作与观测分离 |

既有Collector实际处理器内存测试、官方Collector配置validate及Prometheus规则校验的历史记录保留在对应checks目录/模块文档与审查文档；本轮未重新运行这些二进制验证，不将历史结果写成本轮实测。

## 集成契约核对

- Compose核心依赖健康检查；Mock profile包含所需观测服务，Alertmanager仅内部可达；workspace-build只作镜像构建入口，完整up不启用该profile；工作区需要用户在rootful Linux宿主取得Socket数值GID，显式授予非root后端补充组，禁止world-writable。
- PG Flyway V1–V16与CH三份独立初始化SQL分开说明；已有CH卷须操作者应用缺失SQL，禁止删卷代替迁移。
- HTTP/OTLP接受、Kafka确认、数据库可查、数据就绪、告警状态、诊断完成、模拟动作APPLIED、恢复校验结论是不同阶段，互不冒充。
- 任务窗口、运行证据、审批指纹/租约、子权限交集、安全查询采用、工作区副作用/资源意图、报告条件发布以及模拟动作唯一意图的生产者/消费者均有既有实现与测试；不是留给用户补写的接口。
- 维护中的副作用未知保留人工处理；资源清理不重放命令。新作业提交与未提交清理CAS互斥；网络清理先建立栅栏后读创建标记。
- HTTP旧Token兼容不等于Collector默认兼容旧Token；密码/秘密轮换不假定现有会话或数据库角色自动变化。

## 未执行，不得标注PASS

- 真正Docker镜像构建、容器启动、Linux能力撤销/文件逃逸/配额/网络绕过或真实动态资源清理。
- PostgreSQL真实迁移、锁等待、并发、故障恢复、pgvector扩展/查询；ClickHouse真实入库/TTL/FINAL/批量查询；Kafka消费重平衡/lag与Collector网络鉴权；Prometheus/Alertmanager真实抓取和交付。
- 真实Java Agent附加、跨机TLS接入、浏览器端到端展示或生产登录轮换。
- 真实DeepSeek/Embedding效果、成本、完整模拟动作及基于真实入库观测的闭环。
- 持续吞吐、P95/P99端到端延迟、资源占用、任何性能负载；性能脚本目标值不是已达吞吐。
- 真实故障注入、停止业务进程或真实环境任意命令执行。

用户验收按 [acceptance.md](acceptance.md) 独立记录。实现完成标准按规格13：代码已实现、约定检查通过、限制如实披露；不要求覆盖所有真实故障环境，也不能因单元测试通过就宣称真实环境可用。

## 本轮资源与清理

没有创建本轮专用真实容器、卷、网络或镜像，因此不存在可声称已删除的Docker资源。单元测试临时目录由测试生命周期释放；构建target/dist为忽略提交的可复现产物，不删除开发数据。临时审查diff/日志在审查结束后仅删除本轮列明文件；不执行全局prune、不清理用户既有资源、不改旧交接文件。
