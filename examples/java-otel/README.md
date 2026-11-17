# Java OTel 接入示例

这是单次正常操作示例，不是故障演练、Mock 诊断结论或性能脚本。须由操作者决定何时运行；本次交付只编译，未执行。

## 接入已有 Java 应用

1. 从 [官方 v2.33.1 发布](https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/tag/v2.33.1) 下载 `opentelemetry-javaagent.jar`，校验官方校验信息，放在仓库外。不要使用漂移的 latest URL。
2. 将本目录的 `otel-javaagent.properties` 作为配置基础。为每个应用设全局唯一 service.name，每个进程设独立 service.instance.id；不要并发复用示例身份。
3. 通过环境变量提供 `OTEL_EXPORTER_OTLP_HEADERS` 的 `Authorization=Bearer <token>`。真实 Token 不进配置文件、代码、日志或 Java `-D` 参数（进程命令参数可能成为遥测资源属性）。不要开启 shell `set -x`。
4. 启动应用时添加 `-javaagent:/absolute/path/opentelemetry-javaagent.jar` 和 `-Dotel.javaagent.configuration-file=/absolute/path/otel-javaagent.properties`。不要同时在应用创建另一套 SDK；应用只依赖稳定 API。

`http/protobuf` 是标准 OTLP 到 Collector 4318，不是 `/api/ingest/*`。需要 gRPC 时改 protocol 为 grpc、endpoint 为 4317；外部主机必须使用 TLS。环境变量可覆盖配置文件中的 endpoint、service 与 resource attributes。

Logback Appender instrumentation 将日志发往 OTLP；MDC instrumentation 仅为控制台日志注入 `trace_id/span_id/trace_flags`，不能把打印这些字段误称为已经导出日志。`logback.xml` 展示关联格式。只有实际激活的 Span 上下文才有可关联的标识，不为无上下文日志编造 ID。需要区分同纳秒同内容的日志时，源须显式提供 `rcagent.event_id` UUID 属性；默认内容去重不是请求总量统计。

默认配置显式指定 cumulative、explicit bucket histogram、15 秒指标导出和 always_on head sampling，供后续 Collector 尾部采样使用。Agent 提供 JVM/已支持库的自动采集；`JavaOtelExample.java` 演示稳定 API Counter 和 Histogram，自定义时长由实际 `System.nanoTime()` 差值计算，不预置测量结果。

## 编译与用户运行

```sh
mvn -f examples/java-otel/pom.xml -DskipTests package
```

示例复用后端 Spring Boot 3.5.16 BOM 的 API/Logback 依赖（当前 API 1.49.0、Logback 1.5.34）；Java Agent 自带 SDK，不把 Agent 的 SDK 依赖再打包进应用。Spring Boot 打包器仅生成可执行 jar，这个 CLI 不启动 HTTP 服务。

以下 Bash 示例由用户自行执行。先在安全环境中设置现有 `INGESTION_TOKEN` 和外部 `OTEL_AGENT_JAR` 路径；不在命令历史写真实 Token：

```sh
: "${INGESTION_TOKEN:?load token from your secret environment}"
: "${OTEL_AGENT_JAR:?set the external agent jar path}"
export OTEL_EXPORTER_OTLP_HEADERS="Authorization=Bearer ${INGESTION_TOKEN}"
export OTEL_SERVICE_NAME=java-otel-demo
export OTEL_RESOURCE_ATTRIBUTES=service.instance.id=java-otel-demo-1
java "-javaagent:${OTEL_AGENT_JAR}" \
  -Dotel.javaagent.configuration-file=examples/java-otel/otel-javaagent.properties \
  -jar examples/java-otel/target/java-otel-example-0.0.1-SNAPSHOT.jar
unset OTEL_EXPORTER_OTLP_HEADERS
```

程序只记录一次正常示例操作，等待 20 秒供周期采集，然后自然返回；这个等待不保证下游成功。应用退出后，按实际时间窗在日志、指标、Trace 页面查询 `java-otel-demo`。默认尾部采样可能丢弃这条正常 Trace，而日志/指标仍存在；需要全保留示例时由操作者将 `TAIL_NORMAL_PERCENT=100` 应用于 Collector，详见 [采样边界](../../docs/adr/0008-bounded-tail-sampling.md)。指标名包括 `demo.requests`、`demo.request.duration.count/sum/bucket`；内部 scope/type 标签是身份的一部分。

Prometheus 可查询 `demo_requests{service_name="java-otel-demo"}`、`demo_request_duration_count{service_name="java-otel-demo"}`；两套时间及标签不完全相同，详见 [观测数据面走读](../../docs/reading/01-telemetry-and-alerts.md)。没有数据时检查 SDK 导出、Collector 拒绝/队列、隔离 Topic、后台入库状态。
