# 贡献指南 / Contributing

## 开始之前

- 先读 [`AGENTS.md`](AGENTS.md)（硬规则）、[`.agents/MODULES.md`](.agents/MODULES.md)（模块索引）与 [`docs/README.md`](docs/README.md)（文档索引）；
- 本项目坚持「只做被要求的事」：不顺手加功能、换依赖或重排无关代码；
- WebDAV、TLS 固定、备份规则等安全关键改动，先开 Issue 讨论。

## 开发流程

1. `git fetch origin`，从 `origin/main` 切出 `qa/<主题>`（多机维护，本地 main 可能落后）；
2. **只在 GitHub Actions 构建与测试**；不要本地 `./gradlew`、`adb` 或模拟器（除非用户当轮明确要求）；
3. 修 bug 先补能复现的回归用例，再修到绿；
4. 更新 `CHANGELOG.md`、README 的当前版本、受影响的 `.agents/maps/` 与 `.agents/decisions/`、双语文案；
5. 用户确认后合并 `main`；`main` 的 push 会自动发版。

## 提交信息

发版用 `vX.Y.Z: 一句话主题`；纯文档用 `docs(...)`，修 bug 用 `fix(vX.Y.Z): ...`。
非琐碎改动按 [`.agents/skills/commit-context/SKILL.md`](.agents/skills/commit-context/SKILL.md) 写 `MODULE:` 决策块。
不提交构建产物、`.qa-tmp/`、`.android-user/` 或任何 secret。
