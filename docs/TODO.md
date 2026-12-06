# TODO — 已确认、尚未修复

> 这是**计划**，不是现状，也不是历史。
> 现状看 `.agents/maps/`；历史看 `CHANGELOG.md` 与 `docs/reports/`。
> 来源：2026-12-06 同行评审，原文归档在 [`2026-12-06-peer-review.md`](reports/2026-12-06-peer-review.md)。
> 规则：只列“有证据、尚未修”的项；完成后在提交 / `CHANGELOG` 留证据，并从本表移除。

本批已修（不在下表）：C-01（上传基线绑定“目标身份 + 内容哈希”；切换目标清基线，旧目标在途上传写回也不会污染新目标）、K-01（`Maintained` 自检）、K-02（双语键集合自检与文档计数）、K-03 的 4 处具体漂移、C-06 的文档口径、CI-01（Release 只附 release APK）、CI-03（矩阵产物按 API 命名）。

| ID | 来源 | 优先级 | 类型 | 证据（符号，不写行号） | 验收 | 状态 |
|---|---|---|---|---|---|---|
| BL-001 | C-02 | P1 | 代码 | `MainActivity.onOptionsItemSelected` 先 `startActivity`；`onStop` 对 `openingSettings` 用 `notifyFailure=false`；`saveContent` 只在 `notifyFailure` 时提示 | 打开设置/同步页前先保存；写失败时留在编辑页并提示；补 `openingSettings` 写失败用例 | 待修 |
| BL-002 | C-03 | P2 | 代码 | `SyncActivity` 的“立即同步”只调 `SyncLauncher.request(MANUAL)`；`SyncLauncher.request` 不排 `SyncRetry` | 手动同步入口与保存入口一样有系统兜底；补首次配置后手动同步失败仍会排重试的用例 | 待修 |
| BL-003 | C-04 | P2 | 代码 | `SyncRetryJobService` 捕获 `Throwable` 后直接 `again=true`；`SyncRetry.runOnce` 只对已分类失败递增预算 | 未预期异常与 `onStopJob` 重排都计入 5 次预算；补异常注入用例 | 待修 |
| BL-004 | C-05 | P2 | 代码 | `SyncRetry.schedule` 写一次 `nextRetryAt`；`runOnce` 退避重排不更新它 | 每次重排更新预计时间，或状态页不再显示无法准确计算的绝对时刻 | 待修 |
| BL-005 | C-06 | P3 | 决策 | `SyncSettings.recordFailure` 只存错误枚举名；状态区只映射枚举。文档已改为“状态区只保留错误类别，详细原因只在当次提示/日志” | 决定是否持久化 sanitize 后的 detail；若不做，保持当前文档口径并补一条测试/注释 | 待决策 |
| BL-006 | CI-02 | P2 | CI | release job 只 `apksigner verify --print-certs`，没有与上一版证书 SHA-256 比对 | 发布前固定证书 SHA-256 或与上一版比对；不一致时禁止创建 Release | 待修 |
| BL-007 | A-01 | P3 | 结构 | `ContentStore`、`SyncSettings`、`WidgetSettings`、`EditorSettings` 等 import `MainActivity.Companion.prefs` | 抽出 `AppPreferences`/`HelloPreferences`；低层模块不再依赖 Activity | 待修 |
| BL-008 | A-02 | P3 | 结构 | `check_knowledge.py` 不校验源码路径覆盖；`app/shell` 无独立地图 | 新增未覆盖源文件时报警；为 shell 补权限/导出组件/备份域/资源契约的轻量地图 | 待修 |
| BL-009 | K-03 | P3 | 文档/规则 | `AGENTS.md`、`.agents/README.md`、三个 skill 重复定义读取顺序/地图预算/提交字段；本轮只修了具体漂移 | 确定唯一规范源，其余只留链接与操作步骤；改规则时不再产生多处漂移 | 待修 |

## 建议顺序

1. BL-001（数据丢失路径，优先）。
2. BL-002 / BL-003 / BL-004（重试与诊断一致性）。
3. BL-006（发布门禁）。
4. BL-007 / BL-008（结构债）。
5. BL-005 / BL-009（决策与规范治理）。

## 边界

- 本表不是 issue tracker 的替代品；每条完成后必须留下可复核证据（CI run、测试名、提交或 `CHANGELOG` 条目）。
- 本表不记录已在 `CHANGELOG`「边界」或代码注释里明确存在的平台限制；那些仍以原出处为准。
- 修改行为前先看对应 `.agents/maps/<module>.md` 与 `decisions/`；若地图过期，先刷新或在提交里明确写“地图已过期”。
