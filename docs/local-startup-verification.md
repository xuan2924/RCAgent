# 首次本地核心服务启动验证

用户在V0实现交接后明确授权“运行当前的前后端”。此次范围仅为核心应用及必需依赖，不启用Mock、模型、Embedding、工作区、故障注入或性能负载；不替代完整用户验收。此前validation-v0.md记录的是交付时的离线验证边界。

## 实际结果

- 使用Docker Compose构建前后端并启动PostgreSQL、Kafka、ClickHouse、backend、frontend，HTTP仅绑定127.0.0.1:8080。
- 在本次全新PostgreSQL卷成功应用V1–V16；ClickHouse初始化执行001–003脚本。该事实不代表存量升级、并发或故障恢复已验证。
- HTTP首页200、后端CSRF接口200、管理员登录204、认证后任务列表200。已打开本机浏览器；尚未声称浏览器交互/图表/完整诊断通过。
- Bean命名修正后后端327项测试通过，0失败/错误/跳过。

## 启动中发现的问题

1. Kafka首次创建的`rcagent_kafka-data`卷挂到镜像中不存在的`/tmp/kraft-combined-logs`目录，目录归root，UID1000无法写入。检查确认仅为本次新建空卷后，通过自动删除的一次性辅助容器将该卷根目录改为1000:1000，随后Kafka健康。未以root运行Kafka，未修改其他项目的卷。此次本地卷修复不是通用部署修复。后续第03票已加入一次性卷根目录初始化（见running.md）；该改动的真实空卷验证仍留第16票，本历史记录不作为验证证据。
2. AlertSecurity/IngestionSecurity由组件扫描注册时，配置Bean与过滤链工厂方法同名，导致BeanDefinitionOverrideException。将过滤链方法明确命名为alertSecurityFilterChain/ingestionSecurityFilterChain，不启用覆盖、不降低认证。新增真实组件扫描/配置后处理测试，先失败后通过；原切片导入测试未覆盖该扫描路径。

## 本地状态

本次随机秘密仅保存在忽略提交的.env；管理员登录信息在`.scratch/local/login.txt`，不写入文档或输出日志。核心容器和持久卷为用户查看保留运行，不作为一次性测试资源删除；辅助容器已自动删除。其他项目的进程和数据未改动。

没有观测样本或模型密钥，所以页面空状态是正常结果；本次没有生成预设报告或伪造诊断效果。
