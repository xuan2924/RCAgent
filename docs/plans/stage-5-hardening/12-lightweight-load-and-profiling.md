# 12: 低资源轻量开环压测与 JFR/PG 瓶颈实证（可选收尾｜轻量 3B）

**What to build:** 在低资源固定容器限额下，用轻量化的开环压测与实测 Profiling 讲清楚“哪一层先满、满了谁被拒、多久排空、实测瓶颈怎么定位与验证”，避免把 `202` 当入库、避免把替身延迟当云模型延迟。

**Blocked by:** 06: 一步切换 PostgreSQL 任务队列与有界准入（2A）, 09: 真库双 Worker 故障与并发对抗矩阵（3A｜王牌演示①）

**Status:** done

- [x] 升级隔离压测环境启动脚手架：支持叠加低资源内存/CPU 限额配置、完整净化外部模型与 Embedding 环境变量、支持在不覆盖内存上限的前提下挂载 JFR 录制
- [x] 补齐双链开环压测与对账能力：遥测链记录 `scheduled/skipped/attempted`、`202`/`429`/不确定请求、Kafka lag、`.invalid` 计数及排空后 ClickHouse `FINAL` 唯一行数与可见延迟；诊断链通过仅测试环境可用的固定耗时替身模型记录 `offered/admitted/claimed/published/expired`、最老队龄及排队/服务延迟分位（保留样本数与直方图桶上界标识）
- [x] 在低于、接近、高于饱和点三个档位以轻量时长（每档 120s，覆盖批量刷新与 GC 稳态）采集 JFR（CPU/分配/锁阻塞）、PostgreSQL 锁等待与 `EXPLAIN (ANALYZE, BUFFERS)`、ClickHouse 扫描行数与字节数
- [x] 针对至少 1 个实测定位的瓶颈实施同输入前后对比（PG 领取轮询间隔 `350ms -> 100ms`）；如实记录尾延迟恶化与无整体改善的实验结果并保留生产默认值不动；脱敏原始结果、清理记录与校验和已归档至版本可控文档目录
