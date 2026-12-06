# `.agents/` — 仓库知识层

> 这一层不参与编译、不打包进 APK，只服务“下一次会话的 AI”。
> 目标：把 AI 的记忆从会话搬到磁盘，并让每次会话**先读该读的、只读写必要的、把结论沉淀回仓库**。
>
> 结构思路借鉴自 [mthli/appine](https://github.com/mthli/appine)（AGPL-3.0，只借鉴工程范式，未复制其代码/文档）。
> 本项目自身仍是 MIT；本目录下的文字是 HelloWidget 维护者为本项目写的。

## 为什么需要它

`AGENTS.md` 是“宪法”（硬规则、禁止项、汇报格式），但它不适合承载**每个模块现在如何运作**和**为什么这样设计**：
那会让宪法越来越长，而且每次改动都去改宪法，规则和事实会混在一起。

所以拆成四类记录，各归其位：

| 记录 | 位置 | 回答的问题 | 谁维护 |
|---|---|---|---|
| 硬规则 | `AGENTS.md` | 什么能做 / 什么不能做 | 用户确认后改 |
| 模块索引 | `.agents/MODULES.md` | 这个改动属于哪个模块 | 改结构时 |
| 模块地图 | `.agents/maps/` | **现在**如何运作（静态快照） | 行为变化后 |
| 决策快照 | `.agents/decisions/` | **为什么**这样设计（取舍与风险） | 设计变化后 |
| 历史证据 | `CHANGELOG.md`、`docs/reports/` | 当时发生了什么（冻结，不改写） | 只追加 |

> 地图只写现状，不写历史；决策只写取舍，不写实现细节；历史报告不改写，只归档。

## 目录

```text
.agents/
├── README.md                 本文件：知识层的用法与维护规则
├── MODULES.md                模块注册表（所有 ID 的唯一来源）
├── maps/                     模块地图：每模块一份“现状快照”
│   ├── app/editor.md
│   ├── app/storage.md
│   ├── app/widget.md
│   ├── app/settings.md
│   ├── sync.md
│   ├── build.md
│   └── qa.md
├── decisions/                决策快照：每模块一份“为什么”
│   ├── app/editor.md
│   ├── app/storage.md
│   ├── app/widget.md
│   ├── app/settings.md
│   ├── sync.md
│   └── build.md
└── skills/                   维护这套记忆的操作手册
    ├── commit-context/       提交时写结构化决策
    ├── map-module/           生成 / 刷新模块地图
    └── distill-module/       从 git 历史蒸馏决策
```

## 读取顺序（改动代码前）

1. **定位模块**：查 `MODULES.md`，把要动的文件映射到一个或多个模块 ID。
2. **只读相关**：读对应 `maps/<id>.md` 与 `decisions/<id>.md`；**不要**加载无关模块（省 token，也避免旧信息干扰）。
3. **按需展开源码**：只有当某个具体问题（行为、边界、调用方、验证路径）在地图里答不出来时，才打开源码。
   问题答清楚就停，不要“顺便全读一遍”。
4. **看近期历史**：对要改的文件跑 `git log --oneline -10 -- <path>`；需要时看提交正文里的 `MODULE:` 决策块。

地图里的断言如果与代码冲突：**以代码为准**，并把这个冲突写进当轮的 map 刷新，不要沿用旧断言。

## 写入规则（完成任务后）

- **行为变了** → 刷新对应地图（`map-module` 技能）；影响范围小就定点刷新，跨模块就全量刷新。
- **设计取舍变了** → 追加决策快照（`distill-module` 技能），用 `SUPERSEDES` 指向被替代的旧决策，**不改写旧条目**。
- **只是修 bug / 补用例** → 至少更新地图的「已知问题 / 待验证」，把已修项移除。
- **地图过期但没时间刷新** → 在回复和提交里明确写「地图已过期」，不要假装它还是准的。
- **提交信息** → 非琐碎改动按 `commit-context` 技能写 `MODULE:` / `WHY` / `ALTERNATIVES` / `CHOSEN` / `TRADEOFFS` / `RISKS`。
- **自检** → `python3 tools/check_knowledge.py`；提交前 `python3 tools/check_commits.py <base> HEAD`。两者都在 CI 的 `quality` job 里。

## 体积与新鲜度

- 地图是“一次读取”的文件：单份控制在 **~40 KB / 500 行**以内；超了就拆分模块，而不是继续加长。
- 每份地图顶部写 `Verified: YYYY-MM-DD`。只做定点刷新时**保留旧 `Verified`**，另加 `Maintained: ...` 并注明“未全量复核”（两者可并存）。
- 决策快照超过 ~30 条活动条目时，把已稳定的条目压缩成一行索引，全文用 `git show <sha>:<path>` 指回历史，不做重复存档。

## 与 DSH / 其他 agent 工具的关系

- `AGENTS.md` 仍是唯一入口；本目录是它指向的知识层，不替代硬规则。
- `.agents/skills/` 是**工具无关**的操作手册（Markdown + YAML frontmatter）。已实测 DSH 会自动发现并注册
  这里的 skill（2026-12-05 写入后，会话的可用 skill 列表立刻多出 `commit-context` / `map-module` / `distill-module`）；
  换到其他支持 Skill 的工具时，这些文件也可直接复用。
- 没有引入 `fable-mind` 式的通用“思考纪律”文档：本仓库的纪律已经写在 `AGENTS.md` §2（铁律）与 §11（汇报格式），
  再复制一份只会产生两个互相漂移的版本。

## 边界

- 这一层**不记录**：用户私密内容、WebDAV 口令、证书指纹、任何 secret。
- 这一层**不替代**：CI 日志、CHANGELOG 的历史结论、真机验收记录。地图是索引，不是证据。
- 地图里的 `Verified` 只代表写作当时核对过代码，不代表 CI 跑过；涉及发版的结论仍以对应 CI run 为准。
