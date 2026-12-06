# app/settings Map

> 静态现状快照，不是决策历史。决策见 `.agents/decisions/app/settings.md`。
> Verified: 2026-12-05
> Maintained: 2026-12-06（仅更新 prefs 入口，未全量复核）

## 职责

设置页与关于页的 UI，以及首次启动的通知权限说明：

- **外观设置**：字号（10–34sp）、字体颜色、背景颜色、背景透明度（0–100%）、浅色/深色两套编辑器背景与文字色；实时预览。
- **持久化时机**：滑杆拖动只更新预览，松手（`onStopTrackingTouch`）才写 `hello_prefs` 并刷新小组件；选色在确认时写。
- **恢复默认设置**：把 8 项外观值写回默认，刷新预览与小组件；不动正文、WebDAV 配置与通知权限。
- **关于 / 帮助**：设置页最底部的 `helpButton` 打开 `AboutActivity`；关于页第一行固定显示仓库地址（v8.6.2），其下依次是 `PackageManager` 读出的版本、来源说明与构建期快照（README + LICENSE + THIRD_PARTY_NOTICES + PRIVACY）。
- **通知权限说明**：`NotificationPermissionPrompt` 只负责「是否问过 / 是否可请求 / 去系统设置」，展示时机由 `MainActivity` 在首次启动时决定。

## 关键类型

- **`SettingsActivity`**：外观设置页。状态字段是 8 个内存副本（`fontSp`、`textColor`、`bgColor`、`bgAlpha`、`editorLightBg`、`editorLightText`、`editorDarkBg`、`editorDarkText`）；`loadSettings()` 从 `WidgetSettings` / `EditorSettings` 读，`persist()` 一次写 8 个键并调 `TextWidgetProvider.updateWidgets`；`resetSettings()` 写默认值后走同一套渲染与持久化。
- **`EditorSettings`**（object）：`hello_prefs` 中浅色/深色两套编辑器背景与文字色，`bg(context, night)` / `textColor(context, night)` 按当前模式取；`Color.TRANSPARENT` 表示无背景。编辑页与设置页共用。
- **`WidgetSettings`**（object）：小组件字号（Float，sp）、文字色、背景色、透明度；`effectiveBgColor()` 把颜色与百分比透明度合成为 ARGB。编辑页的字体大小也读同一个 `fontSp`。
- **`AboutActivity`**：非导出 Activity；顶栏 56dp（返回箭头 + 标题）；页面第一行是 `about_repo`（固定仓库 URL，点击走 `setupRepoLink()` → `openExternal()`）；其下版本行 `about_version` 来自 `PackageManager.getPackageInfo` + `PackageInfoCompat.getLongVersionCode`；内容来自 `assets/readme.html`，加载失败或 WebView 初始化失败时改用 `assets/readme.md` 的等宽 `TextView`。`AboutClient.handleUrl` 的 http(s)/mailto 分支也复用 `openExternal()`，保证页内链接与固定链接同一套放行/兜底。
- **`NotificationPermissionPrompt`**（internal object）：`hasBeenAsked` / `markAsked`（`hello_prefs` 的 `notification_permission_asked`）、`notificationsEnabled`、`canRequestRuntimePermission`、`isPermanentlyDenied`、`openNotificationSettings`。
- **布局**：`activity_settings.xml`（`preview_box` / `preview_text`、`font_size_seek`、`text_color_swatches`、`bg_color_swatches`、`bg_alpha_seek`、`editor_light_*` / `editor_dark_*`、`btn_reset`、`helpButton`）、`activity_about.xml`（`about_root` / `about_toolbar` / `about_repo` / `about_version` / `about_source` / `about_content`）。

## 入口

- **设置页**：`MainActivity` 顶栏的 `action_appearance` → `Intent(SettingsActivity)`；页面没有独立的导出入口。
- **关于页**：设置页最底部 `helpButton` → `AboutActivity`；`AboutActivity` 不导出、无 intent-filter，外部无法直接启动。
- **通知权限**：`MainActivity.onContentLoaded` 收尾时调 `maybeAskNotificationPermission`，仅 `freshEntry` 且从未标记过时走一次。
- **关于页内链接**：页内锚点留在 WebView；http(s)/mailto 交给系统浏览器；其它 scheme 拦截。第一行的固定仓库链接走同一个 `openExternal()`，不另写一套。

## 数据流 / 生命周期

1. `SettingsActivity.onCreate`：`enableEdgeToEdge()` → inflate → 消费系统栏 insets → 设标题 → `loadSettings()`（读 prefs）→ 初始化预览背景 → 两个 `SeekBar` 监听 → 渲染三组色板 → `updatePreview()`。
2. 拖动字号/透明度：`onProgressChanged` 只更新内存值与预览；`onStopTrackingTouch` 调 `persist()`（写 prefs + 刷新小组件）。
3. 选颜色：点击色板 → `showColorDialog` → 确认后更新对应内存值、重渲染色板与预览、`persist()`。
4. `persist()`：一次性 `prefs.edit()` 写 8 个键（`apply()`），然后 `TextWidgetProvider.updateWidgets(this)`；编辑页与小组件都在下一次读取时看到新值。
5. `resetSettings()`：8 个字段回到 `WidgetSettings.DEFAULT_*` / `EditorSettings.DEFAULT_*`，重渲染预览与色板并 `persist()`。
6. 关于页：`onCreate` → 消费 insets → 设置 56dp 顶栏（返回箭头 + 标题）→ `setupRepoLink()` → `showVersion()` → `showContent()`：读 `assets/readme.html`，成功则构造 WebView、加固设置、`loadDataWithBaseURL(null, themedHtml(html), ...)`；失败则 `readMarkdownFallback()` → `showFallback()` 等宽 TextView。深浅色切换时 Activity 重建（不写 `configChanges`），WebView 按新主题重新着色。
7. 通知权限：首次启动 → 未标记则 `markAsked` → 通知已启用则返回 → 否则应用内说明框「开启通知」→ API 33+ 未授权时 `launch(POST_NOTIFICATIONS)`，否则 `openNotificationSettings()`；永久拒绝时再给一次「去设置」并保持抑制到 `onResume`。

## 依赖

- `WidgetSettings` / `EditorSettings`：外观读写的唯一入口，都落在 `hello_prefs`（`AppPreferences` / `Context.prefs`）。
- `TextWidgetProvider.updateWidgets`：设置持久化后刷新桌面小组件。
- `PackageManager` / `PackageInfoCompat`：关于页版本号（不用 `BuildConfig`）。
- `WebView` + `WebViewClient`：关于页渲染；`androidx.core` 的 `DrawableCompat` / `ViewCompat` / `PackageInfoCompat`。
- 资源：`activity_settings.xml` / `activity_about.xml`、`values*/strings.xml`（`settings_*` / `about_*` / `notification_*`，含 `about_repo_url`）、`colors.xml` / `values-night/colors.xml` 的 `settings_*` / `about_link`。
- 构建期：`assets/readme.html` / `readme.md` 由 `GenerateAboutAssets` 生成；设置页不依赖它们，只有关于页依赖。

## 不变量与坑

- **设置页只写外观**：`persist()` 的 8 个键之外不碰正文、同步配置、通知权限；「恢复默认设置」同样只重置外观。
- **拖动只预览、松手才落盘**：不要在 `onProgressChanged` 里写 prefs，否则每帧一次 IO + 小组件刷新。
- **字号同时决定编辑器**：编辑页 `applyEditorAppearance` 读 `WidgetSettings.fontSp` 以 SP 设置字号，与小组件共用同一个值；改设置页的取值范围（10–34）要同步校验两端。
- **关于页必须离线**：`AboutActivity` 关闭 JS/文件/Content/DOM Storage、`blockNetworkLoads=true`、`loadsImagesAutomatically=false`；HTML 里的图片已在构建期删除；只放行页内锚点与 http(s)/mailto。
- **关于页不导出**：`exported=false`、无 intent-filter；E2E 只能从主界面 → 设置 → 滚到底 → `helpButton` 进入。
- **仓库链接固定在版本行之上**：`about_repo` 必须是页面第一行，文本就是 `about_repo_url` 的 URL 本身（不翻译、不拼「GitHub」）；改仓库地址只改中英两份 strings。
- **版本号来自 PackageManager**：不要用 `BuildConfig`（工程默认关闭 buildConfig）；`about_version` 的文案格式由 `R.string.about_version` 决定。
- **两个底部按钮统一样式**：`btn_reset` 与 `helpButton` 都是 `match_parent`、`minHeight=48dp` 的长方形文字按钮；不要单独改回图标按钮。
- **insets 只消费一次**：设置页与关于页的根布局监听器都返回 `WindowInsetsCompat.CONSUMED`；新控件需要 insets 必须在这里一并处理。
- **通知权限只问一次**：`markAsked` 在展示说明 UI 之前调用；用户点「暂不」或返回也算问过；永久拒绝只能引导去设置。
- **说明框期间的失焦保存被抑制**：`notificationPromptActive` / `awaitingNotificationPermission` 由 `MainActivity` 维护，避免「打开即写盘 + 上传」。

## 已知问题 / 待验证

- **关于页内容会过期**：只在下一次构建时更新；README/PRIVACY/THIRD_PARTY 改动后不重新发版，关于页仍是旧内容（v8.6.0 的已知边界）。
- **关于页只含中文文档**：`readme.html` 由中文 README 等生成，英文用户看到的是中文内容；这是当前范围，未做双语关于页。
- **WebView 兜底排版差**：`showFallback` 是 12sp 等宽 TextView，表格/长链接不可读；只在 WebView 不可用或主框架加载失败时出现。
- **`TextView` 兜底无主题色**：fallback 用 `settings_text` 颜色，背景是窗口底色；深浅色切换后随 Activity 重建。
- **通知权限的边界**：API ≤32 没有运行时权限，只能在系统设置里关；永久拒绝后 `launch()` 不再弹系统窗；只检查应用级开关，不逐个检查渠道。
- **待真机验收**：关于页 WebView 在真机上的排版、外链跳转、深浅色切换；第一行仓库链接点击后真的拉起浏览器（仪器化刻意不点，只断言位置/文本/可点击）；通知权限说明框的观感与「只问一次」；设置页色板在窄屏/大字体下是否仍可点。CI 只能覆盖 Activity 路由、版本行、56dp 顶栏、仓库链接位置与 assets 完整性。
