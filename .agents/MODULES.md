# 模块注册表

> 本文件是 `.agents/maps/`、`.agents/decisions/` 与提交里 `MODULE:` 决策块的**唯一索引**。
> ID 只使用小写字母、数字、连字符与 `/`；`/` 对应源码子目录。模块按**职责**划分，不按文件数量划分。
>
> 使用规则：
>
> - 改动前先在这里定位模块，只读相关模块的 map/decision，不加载无关模块；
> - 行为变化后刷新对应 map；设计取舍写进 decision 快照；
> - 新增、合并、拆分模块必须同步改本文件与 `AGENTS.md` §13；
> - 一个改动涉及多个模块时，提交里的 `MODULE:` 逐条列出，不要只写一个。

## 产品模块

### `app/shell`

- **路径**：`app/src/main/AndroidManifest.xml`、`app/src/main/java/moe/hellowidget/AppPreferences.kt`、`app/src/main/java/moe/hellowidget/HelloWidgetApp.kt`、`app/src/main/res/values*/`、`app/src/main/res/values-night/`、`app/src/main/res/drawable/`、`app/src/main/res/mipmap*/`、`app/src/main/res/menu/`
- **职责**：应用进程入口；Manifest 的权限、组件导出、备份策略；主题、颜色、尺寸、双语字符串等基础资源；`Application` 级初始化（DataStore 等）。
- **文档**：[map](maps/app/shell.md) · [decisions](decisions/app/shell.md)

### `app/editor`

- **路径**：`app/src/main/java/moe/hellowidget/MainActivity.kt`、`EditorSettings.kt`、`UndoHistory.kt`、`UndoHistoryViewModel.kt`、`app/src/main/res/layout/activity_main.xml`
- **职责**：编辑页 UI 与生命周期；顶部导航栏（设置 / 同步 / 立即上传 / 撤回）；IME 与 insets；保存编排（退出 / 返回 / 切后台 / 旋转 / 深色模式）；撤回历史；编辑器字号跟随外观设置。
- **文档**：[map](maps/app/editor.md) · [decisions](decisions/app/editor.md)

### `app/storage`

- **路径**：`app/src/main/java/moe/hellowidget/ContentStore.kt`、`app/src/main/res/xml/backup_rules.xml`、`app/src/main/res/xml/data_extraction_rules.xml`
- **职责**：正文持久化（DataStore + 原子写入 + CRC32）；读失败三态；损坏备份与告知标记；旧 SharedPreferences 内容迁移；系统备份/换机迁移的显式 include 清单。
- **文档**：[map](maps/app/storage.md) · [decisions](decisions/app/storage.md)

### `app/widget`

- **路径**：`app/src/main/java/moe/hellowidget/TextWidgetProvider.kt`、`TextWidgetService.kt`、`WidgetSettings.kt`、`WidgetUpdateReceiver.kt`、`WidgetRefreshJobService.kt`、`app/src/main/res/layout/widget_*.xml`、`app/src/main/res/xml/widget_info.xml`
- **职责**：桌面小组件的 AppWidgetProvider / RemoteViewsService / Factory；可滚动集合式列表；外观（字号 / 颜色 / 透明度）与尺寸契约；包更新后刷新；点击与读取失败降级。
- **文档**：[map](maps/app/widget.md) · [decisions](decisions/app/widget.md)

### `app/settings`

- **路径**：`app/src/main/java/moe/hellowidget/SettingsActivity.kt`、`ColorPickerDialog.kt`、`AboutActivity.kt`、`NotificationPermissionPrompt.kt`、`app/src/main/res/layout/activity_settings.xml`、`app/src/main/res/layout/activity_about.xml`
- **职责**：外观设置（字号 / 字体色 / 背景色 / 透明度 / 深色模式配色 / 实时预览）；恢复默认设置；关于 / 帮助入口；首次启动通知权限说明；离线关于页（只读构建期快照、固定仓库链接）。
- **文档**：[map](maps/app/settings.md) · [decisions](decisions/app/settings.md)

### `sync`

- **路径**：`app/src/main/java/moe/hellowidget/sync/`、`app/src/main/java/moe/hellowidget/SyncService.kt`、`SyncRetryJobService.kt`、`SyncActivity.kt`、`app/src/main/res/layout/activity_sync.xml`、`app/src/main/res/xml/network_security_config.xml`
- **职责**：WebDAV **单向上传**；新文件保留云端历史；单飞 + 合并；内容哈希决定是否发请求；前台服务与通知；失败的前台窗口快速重试 + JobScheduler 持久化兜底；TOFU 指纹固定；明文 http 的刻意支持；同步设置 / 状态 / 诊断页。
- **文档**：[map](maps/sync.md) · [decisions](decisions/sync.md)

## 工程模块

### `build`

- **路径**：`build.gradle.kts`、`app/build.gradle.kts`、`settings.gradle.kts`、`gradle.properties`、`gradle/`、`.github/workflows/build.yml`、`.github/scripts/`、`.github/dependabot.yml`、`tools/*.py`
- **职责**：工具链与依赖；版本号唯一来源（`gradle.properties`）；关于页构建期资产生成；CI 的 quality / build / instrumented / release-smoke / release 流水线；知识层/双语键/路径覆盖/提交自检（`check_knowledge.py` / `check_commits.py`）；APK 资产与 Manifest 门禁；release 签名与冒烟。
- **文档**：[map](maps/build.md) · [decisions](decisions/build.md)

### `qa`

- **路径**：`app/src/test/`、`app/src/androidTest/`
- **职责**：JVM/Robolectric 回归；API 36 仪器化；WebDAV 桩服务器端到端；TLS fixtures；关于页 4 条仪器化用例；测试支撑代码。
- **文档**：[map](maps/qa.md) · 测试策略的取舍见 [build decisions](decisions/build.md)

### `docs`

- **路径**：`README.md`、`CHANGELOG.md`、`AGENTS.md`、`PRIVACY.md`、`SECURITY.md`、`CONTRIBUTING.md`、`THIRD_PARTY_NOTICES.md`、`docs/`
- **职责**：面向用户（README）、面向历史（CHANGELOG / `docs/reports/`）、面向 agent（AGENTS）、合规与协作（PRIVACY / SECURITY / CONTRIBUTING / THIRD_PARTY_NOTICES）。
- **文档**：[docs/README.md](../docs/README.md)

### `agents`

- **路径**：`.agents/`
- **职责**：横向关注点。模块注册表、模块地图、决策快照、维护技能；与产品代码解耦，专门服务“让下一次 AI 会话先读该读的、只读写必要的、把结论沉淀回仓库”。
- **文档**：[.agents/README.md](README.md)

## 模块与路径的对应关系

- `app/` 下的模块边界**不要求**与源码目录一一对应（例如 `app/editor` 同时含 Activity、撤回模型与布局）；
- `sync` 是一个模块，内部按“编排 / 传输 / 服务 / 诊断”分层，但共享同一组不变量，故不拆成多个 ID；
- `build` 同时覆盖 Gradle 与 CI，因为二者共享“版本号唯一来源”“关于页资产”这两个契约；
- `.agents/` 自身不是产品模块，但它是所有模块的索引层，变更时同样要刷新本表。

---

*本文件随仓库结构演进；修改后先跑一遍 `.agents/skills/map-module/SKILL.md` 的自检清单。*
