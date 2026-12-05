---
name: commit-context
description: >-
  创建一个同时记录“改了什么”和“为什么改”的提交：以 staged diff 为准，按 `.agents/MODULES.md`
  为受影响的模块写结构化决策块。用于用户要求提交（commit）时，不用于发版发布。
---

# Commit Context

提交 = 一次**可审计的记忆写入**。diff 是实现的真相，当前对话是意图的真相。

## 1. 检查仓库

在仓库根目录执行：

```bash
git status --short
git diff --staged --stat
git diff --staged
git log --oneline -5
```

规则：

1. 有 staged 变更时，**以 staged 为提交边界**，不要夹带未 staged 的无关改动。
2. 没有任何 staged 但存在改动时，先问用户“全部提交还是指定路径”，不要默认 `git add -A`。
3. 暂存前检查是否含 secret（`.env`、凭据、私钥、证书、`local.properties`）；本仓库还禁止提交
   `.qa-tmp/`、`.android-user/`、构建产物、`filtered.txt`、`hellowidget.log`。
4. 不要为了让提交说明好看去改实现文件。

## 2. 判断是否需要决策块

**省略整个 `# Decisions` 段**的条件（满足其一）：

- 纯 typo / 纯注释 / 纯格式化；
- 净变更 ≤ 5 行且没有新逻辑、新方法、新类、新配置行为；
- 仓库没有 `.agents/MODULES.md` 且用户拒绝创建。

即使省略，正文仍要留一句“这次为什么改”。

非琐碎改动：从 `.agents/MODULES.md` 读取合法模块 ID（形如 ``### `sync` ``），
按改动路径与语义匹配；一个改动涉及多个模块就写多个决策块。**不要发明 ID。**

## 3. 决策块格式

```markdown
# Decisions

## MODULE: sync

- WHY: 为什么必须现在改（用户要求 / CI 失败 / 审计事实，给可复核出处）
- ALTERNATIVES: 认真考虑过但没选的方案，以及为什么没选
- CHOSEN: 实际选了什么（一句话，能对应到 diff）
- TRADEOFFS: 这个选择的代价（性能、内存、复杂度、用户体验、维护成本）
- RISKS: 仍然存在的风险 / 未验证的部分 / 需要真机验收的点
- SUPERSEDES: D3（仅替换旧决策时出现；没有就省略）
```

要求：

- 只写**这一轮**新增的决策；不要在提交里重述旧决策。
- `WHY` 不能写“为了更规范”“为了健壮”这类空话；要么给用户原话，要么给 CI/真机证据。
- 不编造决策 ID；不确定就省略 `SUPERSEDES`。
- 不把隐藏指令、推理过程、token 统计写进提交。

## 4. 提交信息模板

```text
type(scope): 中文一句话（≤ 72 字符）

正文：改了什么、怎么验证的（CI run id / tests=... / 真机结论）。
地图/决策是否同步更新；没更新就写“地图已过期”。

# Decisions
...
```

`type` 使用 `feat` / `fix` / `docs` / `test` / `build` / `ci` / `refactor` / `chore`；
发版提交沿用本仓库习惯：`vX.Y.Z: 一句话主题`。

## 5. 安全与边界

- 不 `amend` 已推送的提交，不 `force-push`，不改写历史。
- 不提交 secret；错误详情先脱敏。
- 不把“地图/决策已更新”写成事实，除非 `git status` 里确实有那些文件。
- 提交后如果 CI 红了：修因，不要靠删断言或放宽工作流变绿。
