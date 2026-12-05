# Collector 固定样本单元检查

需要 Go 1.26+；依赖固定在 go.mod/go.sum。Go 仅用于验证已选 Collector 的原生组件，生产后端仍为 Java，没有 Go Worker 或测试服务器。CI 的 `gate` 工作流会执行 `go test -count=1 ./...`。

```sh
go test -count=1 ./...
```

测试使用实际 0.165.0 tail_sampling processor、官方内存 sink 和 no-op host，读取 `deploy/otel/tail-sampling.yml`，不启动 Collector 进程、监听器、网络 exporter、容器、真实业务或性能负载。通过 test cleanup 关闭内存处理器。

正常比例的 0/100 边界分别验证可配置的丢弃/保留；固定样本另覆盖 ERROR、慢调用、迟到决策继承、过大 Trace、缓存容量。通过这些测试不代表 Kafka/ClickHouse 或网络采集链路已通过集成验证。

测试隔离 `TAIL_*` 环境变量，默认参数断言针对仓库交付配置，结束后恢复测试进程环境。Go 模块及构建缓存属于依赖缓存，不作为一次性资源删除。
