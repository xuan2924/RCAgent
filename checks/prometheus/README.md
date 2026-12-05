# 官方告警规则检查

使用与部署相同的 Prometheus3.16.0 `promtool`、Alertmanager0.35.0 `amtool`；它们在此只执行规则/配置检查，不启动监听服务或发送告警。CI 的 `gate` 工作流会用 `prom/prometheus:v3.16.0` 容器执行 `promtool test rules`；下面的手动命令用于本地调试。

从仓库根目录执行（工具应在PATH，Windows可使用对应exe绝对路径）：

```sh
promtool check config --syntax-only deploy/prometheus/prometheus.yml
promtool check rules deploy/prometheus/alerts.yml
promtool test rules checks/prometheus/rules.test.yml
amtool check-config deploy/alertmanager/alertmanager.yml
```

4组时序样本覆盖持续时间、阈值、零增长/高累计值、缺失和实例计数重置。无告警不意味着业务健康；这些测试没有验证 Collector实际指标翻译、抓取、Alertmanager实际抑制/投递或ClickHouse可见性。配置检查不保证运行时秘密文件可读取。

本次使用官方GitHub发布资产并先核对SHA-256：

- `prometheus-3.16.0.windows-amd64.zip`：`89c03c2f24400fb58668440b6d7226f68564acda27d657e77acfbda42be32cb3`
- `alertmanager-0.35.0.windows-amd64.zip`：`cdf8cd664889bf3f27771881e10814f3d5916310aba90717b4424deb358b0fa3`

官方来源：`https://github.com/prometheus/prometheus/releases/tag/v3.16.0`、`https://github.com/prometheus/alertmanager/releases/tag/v0.35.0`。仅提取并运行检查工具，没有运行服务器二进制。临时下载与提取目录在本次验证完成后删除，不提交二进制或清理用户的依赖缓存。
