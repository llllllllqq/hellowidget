---
name: distill-module
description: >-
  从 git 历史与 CHANGELOG 蒸馏 `.agents/decisions/` 下的模块决策快照：稳定编号、追加而不改写、
  用 SUPERSEDES 管理演进。用于决策快照缺失、过期，或需要把一轮长提交压成可读结论时。
---

# Distill Module

决策快照回答“**为什么这样设计**”，是 git 历史的一个**派生视图**，不是新的真相源。
真相源永远是：`git log --grep="MODULE: <id>"` + `CHANGELOG.md` + 当时的用户要求。

## 1. 挖历史

```bash
git log --all --grep="MODULE: <id>" --oneline
git log --oneline -- <path>          # 没有 MODULE 块时按路径找
git show <sha>                       # 读提交正文里的 Decisions
```

同时读 `CHANGELOG.md` 对应版本条目（起因 / 改动 / 证据 / 边界）。
报告类证据在 `docs/reports/`；不要把报告结论当成当前行为，它们可能已过时。

## 2. 编号与演进

- 用 `D1 / D2 …` 稳定编号，**永不重编号**；删掉的决策保留编号并标记 `Retired`。
- 新决策追加在末尾；替代旧决策时写 `SUPERSEDES: D<n>`，不要改写旧条目的内容。
- 决策 ID 与地图里的引用保持一致；地图只引用 ID，不复制全文。
- 冲突时以代码 + 最近一次有证据的提交为准，并在条目里写明“旧结论已被 X 取代”。

## 3. 决策模板

```markdown
### D<n>: 一句话标题

- **What**：选了什么（可对应到代码/配置）
- **Why**：为什么（用户要求 / 真机证据 / CI 失败 / 平台约束；给可复核出处）
- **Alternatives**：认真考虑过但没选的方案
- **Tradeoffs**：代价（性能、内存、复杂度、体验、维护成本）
- **Watch out**：后人最容易踩的坑 / 必须同时改的地方
- **Source**：`vX.Y.Z` / commit sha / CHANGELOG 条目 / 报告文件名
```

文件头：

```markdown
# <module-id> Decisions

> 快照，真相源是 git 历史与 CHANGELOG。新决策追加，不改写历史。
> Last distilled: YYYY-MM-DD (HEAD = <sha>)
```

## 4. 压缩

活动决策超过 ~30 条时：

- 把已稳定的条目压成一行「约束索引」，格式：
  `- **D<n>** — 一句话约束（来源）`
- 完整全文不重复存档，用 `git show <sha>:<path>` 指回历史版本；
- 近期/细微/仍有争议的条目保留全文，放在 `Active` 段；
- 人工批注受保护：合并时保留人工注释，冲突则告警而不是覆盖。

## 5. 红线

- 不 `amend` / `rebase` / 删除历史提交来“修正”决策。
- 不编造决策 ID、来源、CI run id。
- 不把“当时可能想过”写成 Alternatives；只写提交/对话/文档里确实出现过的方案。
- 不把秘密（口令、证书指纹、用户内容）写进快照。
