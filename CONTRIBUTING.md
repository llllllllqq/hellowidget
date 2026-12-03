# 贡献指南 / Contributing

## 开始之前

- 先读 [AGENTS.md](AGENTS.md)、[README.md](README.md) 与 [CHANGELOG.md](CHANGELOG.md)；
- 本项目坚持「只做被要求的事」：不要顺手加功能、换依赖或重排无关代码；
- 安全关键逻辑（WebDAV、TLS 固定、备份规则）改动前先开 Issue 讨论。

## 开发流程

1. 从 `main` 切出 `qa/<主题>` 分支；
2. 在 GitHub Actions 上跑质量门禁、构建与仪器化测试（本项目不在本地编译）；
3. 修 bug 先补能复现的回归用例，再修到绿；
4. 更新 CHANGELOG、README、双语文案与相关 KDoc；
5. 由维护者确认后合并到 `main` 并发版。

## 代码约定

- Kotlin，4 空格缩进；注释写「为什么 / 证据 / 边界」，不要复述代码；
- 用户可见文案同时维护 `values/strings.xml` 与 `values-en/strings.xml`；
- 不新增权限或依赖；确有必要时先说明证据与代价；
- 不提交构建产物、`.qa-tmp/`、`.android-user/` 或任何 secret。

## 提交信息

使用 `vX.Y.Z: 一句话主题`（纯文档可用 `docs(...)`，修 bug 可用 `fix(vX.Y.Z): ...`）。
改动较大时在正文列出 CI run id、测试数量与已知边界。
