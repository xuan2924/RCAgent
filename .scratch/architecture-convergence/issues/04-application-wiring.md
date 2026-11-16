# 04: 实际应用装配与配置绑定回归

**What to build:** 配置类、过滤链和关键环境配置的接线错误能在离线验证中暴露，而不是等管理员首次启动才发现。

**Blocked by:** None (can start immediately).

**Status:** resolved

- [x] 覆盖实际组件扫描、配置后处理、重复Bean名称及关键依赖选择，禁止通过允许覆盖掩盖冲突。
- [x] 沿配置实际输入链验证消费者得到预期非秘密哨兵值，不要求无关变量机械出现在全部文件中。
- [x] 测试禁止意外外部连接、后台任务和付费调用；替身边界不得遮蔽本票要验证的扫描与绑定行为。
- [x] 使用故意冲突或错误绑定反例证明测试能够检出回归，不以某种测试注解存在作为验收。
- [x] 接入现有离线检查入口，并明确真实服务启动仍由第16票验证。

## Decisions

- 2026-02-23: worker认领；测试边界经supervisor确认。实际Spring扫描/绑定上下文，替换外部连接并禁止后台启动；不证明真实服务启动。

- 使用完整RcAgentApplication + ConfigDataApplicationContextInitializer，禁止Bean覆盖。测试包移到生产扫描范围外；既有AlertSecurityTest探针增加专用profile，避免污染实际扫描。
- 仅边界抑制：DataSource只允许元数据、KafkaAdmin禁自动创建、所有listener factory禁自动启动、移除测试上下文定时注解处理器、禁session清理。保留生产配置类/组件/安全链/绑定后处理器。

## Answer

- 实际组件扫描与安全过滤链选择、环境占位符→配置绑定→管理员用户消费者、关键实现唯一性通过；冲突Bean名和非法整数绑定反例分别断言对应失败原因。
- 初始上下文RED暴露测试探针污染以及未隔离的session元数据读取；修正测试隔离后 `mvn -f backend/pom.xml -Dtest=ApplicationWiringTest,AlertSecurityTest test` 8项通过。普通 `mvn test` 自动包含此测试，无新增服务入口。
- 无服务启动、模型调用或数据库语句；真实基础设施连接和启动仍留16。
