# RCAgent 开发规则

- 提交信息使用 `<type>: <中文描述>`（`feat`、`fix`、`docs`、`refactor`、`test`、`chore`）。
- 提交前运行 `scripts/guard.sh`；完整门栏用 `scripts/verify.sh`；用 `git config core.hooksPath .githooks` 启用钩子。
- `guard.sh` 需要 GNU awk（gawk）；`verify.sh` 还需要 JDK 21、Maven、Node 22.17、Python 3 和运行中的 Docker（集成测试走 Testcontainers）。
- 启动核心栈：`cp .env.example .env` 并填入真实值后 `docker compose up -d --build`；低资源用 `-f compose.yml -f compose.low-resource.yml`；观测/Mock 分别加 `--profile observability` / `--profile mock`。
