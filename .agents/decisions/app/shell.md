# app/shell Decisions

> 快照，真相源是 git 历史与 CHANGELOG。新决策追加，不改写历史。
> Last distilled: 2026-12-06

### D1: 权限、导出面与配置入口最小化

- **What**：Manifest 只声明 WebDAV 与前台服务/重试所需的权限；组件默认 `exported="false"`；`hello_prefs` 的文件名与访问器收敛到 `AppPreferences`，低层模块不再 import `MainActivity`。
- **Why**：权限与导出面是应用最外层攻击面；配置入口放在 Activity 伴生对象会让存储、同步、设置模块反向依赖 UI（2026-12-06 审计 A-01），也让测试必须启动 Activity 才能读配置。
- **Alternatives**：继续把 `prefs` 扩展放在 `MainActivity`（少改文件，但耦合持续）；每个模块各自 `getSharedPreferences("hello_prefs")`（文件名会漂移）；把所有配置搬进 DataStore（迁移与性能代价大，超出本次范围）。
- **Chosen**：新增 `AppPreferences` 作为唯一入口；Manifest 权限/导出保持最小化；备份规则继续显式列出 `hello_prefs` 与正文文件。
- **Tradeoffs**：新增一个很小的文件；旧测试/调用点需要改 import；`AppPreferences.KEY_SAVED_TEXT` 仍保留旧迁移键，不删除历史数据。
- **Watch out**：不要把 `AppPreferences` 再指回任何 Activity；新增组件必须显式 `exported="false"`；改备份规则时三处（XML、UI、README/CHANGELOG）一起改。
- **Source**：2026-12-06 审计 A-01、`AppPreferences.kt`、`AndroidManifest.xml`、`res/xml/backup_rules.xml`
