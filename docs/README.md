# 文档索引

本仓库的文档分四层，各回答不同问题、各有不同的“新鲜度”承诺：

| 层 | 位置 | 回答什么 | 是否随代码更新 |
|---|---|---|---|
| 用户文档 | `README.md`、`PRIVACY.md` | 这个应用是什么、怎么用、隐私边界 | 每次发版 |
| 协作规则 | `AGENTS.md`、`docs/agent-environment.md` | agent 能做什么、不能做什么，以及本机工具环境 | 规则/环境变化时 |
| 历史证据 | `CHANGELOG.md`、`docs/reports/` | 当时发生了什么、为什么那样决定、哪里没做 | **冻结，只追加** |
| 知识层 | `.agents/` | 每个模块**现在**如何运作、**为什么**这样设计 | 行为/取舍变化时 |

> 历史报告里的结论是**当时**的结论，可能已被后续版本推翻。判断当前行为请看 `.agents/maps/` 与代码；
> 判断“当时为什么”再看报告与 `CHANGELOG.md`。

## 根目录文档

| 文件 | 作用 |
|---|---|
| [`README.md`](../README.md) | 面向用户：功能、使用、版本历史、已知边界 |
| [`CHANGELOG.md`](../CHANGELOG.md) | 每次发版的**起因 / 改动 / 证据 / 边界**（历史条目不改写） |
| [`AGENTS.md`](../AGENTS.md) | 面向 agent 的硬规则、CI 流程、发布清单、踩坑清单 |
| [`PRIVACY.md`](../PRIVACY.md) | 隐私声明：数据存哪、备份带什么、网络何时发生 |
| [`SECURITY.md`](../SECURITY.md) | 安全策略与漏洞报告方式 |
| [`CONTRIBUTING.md`](../CONTRIBUTING.md) | 贡献流程（以 CI 为唯一验证环境） |
| [`THIRD_PARTY_NOTICES.md`](../THIRD_PARTY_NOTICES.md) | 第三方依赖与许可证全文 |

开发环境（缓存、只读 HOME、`android docs`、`gh`）见 [`agent-environment.md`](agent-environment.md)；它是工具说明，不是产品规则。

结构/双语键/路径/提交自检：`python3 tools/check_knowledge.py`、`python3 tools/check_commits.py <base> HEAD`；CI 的 `quality` job 会跑。

## 历史报告（`docs/reports/`，冻结）

这些报告是各轮专项工作的证据归档。文件内的相对链接仍指向同目录报告；**不要改写正文**，
需要更正结论时在 `CHANGELOG.md` 新增条目说明，或写进 `.agents/decisions/`。

| 文件 | 主题 | 关联版本 |
|---|---|---|
| [`V7.1_RELEASE_REPORT.md`](reports/V7.1_RELEASE_REPORT.md) | 进入即输入、输入法 insets、CI 仪器化起步 | v7.1 |
| [`WEBDAV_SYNC_REPORT.md`](reports/WEBDAV_SYNC_REPORT.md) | WebDAV 同步第一版（当时仍是双向/冲突处理） | v7.2 |
| [`V7.3_EDGE_TO_EDGE_REPORT.md`](reports/V7.3_EDGE_TO_EDGE_REPORT.md) | Android 15 边到边与同步页键盘遮挡 | v7.3 |
| [`V7.4_NUTSTORE_409_REPORT.md`](reports/V7.4_NUTSTORE_409_REPORT.md) | 坚果云非标准 409 的三处兼容 | v7.4 |
| [`V7.5_ONE_WAY_UPLOAD_REPORT.md`](reports/V7.5_ONE_WAY_UPLOAD_REPORT.md) | 改成纯单向上传、删除云端比对 | v7.5 |
| [`V7.6_HISTORY_UPLOAD_REPORT.md`](reports/V7.6_HISTORY_UPLOAD_REPORT.md) | 每次上传写新文件、时间戳命名 | v7.6 |
| [`V7.7_TOP_BAR_UNDO_REPORT.md`](reports/V7.7_TOP_BAR_UNDO_REPORT.md) | 顶部导航栏、撤回、立即上传 | v7.7.0 |
| [`V7.7.1_TOP_BAR_SQUEEZE_FIX.md`](reports/V7.7.1_TOP_BAR_SQUEEZE_FIX.md) | 顶栏被系统栏挤成一条缝的事故与修复 | v7.7.1 |
| [`QA_REPORT.md`](reports/QA_REPORT.md) | 投产 QA 审计（修复前） | v7.x |
| [`QA_FIX_REPORT.md`](reports/QA_FIX_REPORT.md) | 对 QA 发现项的修复记录 | v7.x |
| [`DATA_PATH_AUDIT_V8.3.0.md`](reports/DATA_PATH_AUDIT_V8.3.0.md) | 数据通路审计（v8.4.0 的修复依据） | v8.3.0 |
| [`2026-12-06-peer-review.md`](reports/2026-12-06-peer-review.md) | 同行评审：14 项逻辑/结构发现（修复状态见 [`TODO.md`](TODO.md)） | v8.6.2 基线 |

## 计划（`docs/TODO.md`）

[`TODO.md`](TODO.md) 是唯一一份“计划”文档：只列**已确认、尚未修复**的事项，不冻结；完成后移除条目并在提交/`CHANGELOG` 留证据。它不是现状（看 `.agents/maps/`），也不是历史（看 `docs/reports/`）。

## 知识层（`.agents/`）

- [`MODULES.md`](../.agents/MODULES.md)：模块注册表，所有模块 ID 的唯一来源。
- [`maps/`](../.agents/maps/)：每个模块“现在如何运作”的静态快照。
- [`decisions/`](../.agents/decisions/)：每个模块“为什么这样设计”的决策快照。
- [`README.md`](../.agents/README.md)：知识层的读取顺序、维护规则、体积预算。
- `skills/`：`commit-context` / `map-module` / `distill-module` 三个操作手册（DSH 可自动发现）。

## 新增文档的规则

1. **用户能看懂的** → 根目录或 `README.md`；**agent 要遵守的** → `AGENTS.md`；**某轮的证据** → `docs/reports/`；
   **某模块的现状/取舍** → `.agents/`；**已确认但未修的计划** → `docs/TODO.md`。不要一份文档同时承担这些角色。
2. 历史报告一旦归档就**冻结**；新结论写进新报告或 CHANGELOG，不要回头改旧报告。
3. 移动/重命名文档时，同步更新所有相对链接，并在提交里写明“只改路径，不改内容”。
4. 新增第三方资源/依赖时，同时更新 `THIRD_PARTY_NOTICES.md`。
