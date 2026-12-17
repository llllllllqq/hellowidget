# app/settings Map

> 静态现状快照，不是决策历史。决策见 `.agents/decisions/app/settings.md`。
> Maintained: 2026-12-17（未全量复核：persist 加 8 秒兜底刷新，v8.8.5）

## 职责

设置页与关于页的 UI，以及首次启动的通知权限说明：

- **小组件外观**：字号（10–34sp，点选列表）、字体颜色、背景颜色（完整 ARGB）；实时预览。
- **编辑器外观**：字号（10–34sp，点选列表）与浅色 / 深色两套编辑器背景色、文字色；与小组件字号、颜色互不影响。
- **颜色编辑**：所有颜色行点开后是 [ColorPickerDialog]：HSV 色盘 + 手动 A/R/G/B 输入；背景透明度已并入 A 通道，不再有百分比滑杆。
- **持久化时机**：字号在列表选中后立即落盘；颜色在取色器确认后落盘；两者都刷新预览与小组件。拖动色盘期间只改对话框内状态，不写 prefs。
- **恢复默认设置**：把 9 项外观值（两组字号 + 小组件文字/背景 + 编辑器两组背景/文字）写回默认，刷新预览与小组件；不动正文、WebDAV 配置与通知权限。
- **关于 / 帮助**：设置页最底部的 `helpButton` 打开 `AboutActivity`；关于页第一行固定显示仓库地址（v8.6.2），其下依次是 `PackageManager` 读出的版本、来源说明与构建期快照。
- **通知权限说明**：`NotificationPermissionPrompt` 只负责「是否问过 / 是否可请求 / 去系统设置」，展示时机由 `MainActivity` 在首次启动时决定。

## 关键类型

- **`SettingsActivity`**：外观设置页。字段是 9 个内存副本：`widgetFontSp`、`editorFontSp`、`textColor`、`bgArgb`、`editorLightBg`、`editorLightText`、`editorDarkBg`、`editorDarkText`；`loadSettings()` 从 `WidgetSettings` / `EditorSettings` 读，`persist()` 一次写 8 个键（两个字号 + 6 个颜色）并调 `TextWidgetProvider.updateWidgets`；`resetSettings()` 写默认值后走同一套渲染与持久化。
- **`ColorPickerDialog`**（internal object）：构建 `AlertDialog`；内容包含带棋盘格底的 ARGB 预览、`HsvColorPickerView`、A/R/G/B 四个 `EditText`。确认时返回完整 ARGB；输入非法时把错误挂到对应输入框。
- **`HsvColorPickerView`**（internal View）：Canvas 绘制「饱和度 × 明度方块 + 色相条」；只负责 RGB，alpha 由对话框输入框维护；`setColor` 不触发回调，避免输入框与色盘互相回写。
- **`EditorSettings`**（object）：`hello_prefs` 中编辑器字号 + 浅色/深色两套背景与文字色；`fontSp()` 在新键缺失时回退 `WidgetSettings.fontSp()`（旧版共享值的迁移）；`bg(context, night)` / `textColor(context, night)` 按当前模式取；`compositeOver()` 把半透明背景预合成到窗口底色上供顶栏使用。
- **`WidgetSettings`**（object）：小组件字号、文字色、背景 ARGB；`effectiveBgColor()` 在 alpha=0 时返回 `Color.TRANSPARENT`，否则返回完整 ARGB；旧 `widget_bg_color` + `widget_bg_alpha` 只在 `bgArgb()` 里迁移读取，不再写入。
- **`AboutActivity`**：非导出 Activity；顶栏 56dp（返回箭头 + 标题）；页面第一行是 `about_repo`，其下版本行来自 `PackageManager`；内容来自 `assets/readme.html`，加载失败改用 `assets/readme.md` 的等宽 `TextView`。
- **`NotificationPermissionPrompt`**（internal object）：`hasBeenAsked` / `markAsked`、`notificationsEnabled`、`canRequestRuntimePermission`、`isPermanentlyDenied`、`openNotificationSettings`。
- **布局**：`activity_settings.xml`（`preview_box` / `preview_text`、`font_size_row` / `editor_font_size_row`、六组 `*_color_row` / `*_swatch` / `*_value`、`btn_reset`、`helpButton`）、`activity_about.xml`（`about_root` / `about_toolbar` / `about_repo` / `about_version` / `about_source` / `about_content`）。
- **资源**：`ColorPickerDialog` 用 `values*/strings.xml` 的 `color_channel_*` / `a11y_color_picker` / `color_picker_invalid`；底部按钮用 `Widget.HelloWidget.Button.Tonal` / `Outlined`，行用 `Widget.HelloWidget.SettingRow`，均在 `themes.xml` 与 `values*/colors.xml` 中定义。

## 入口

- **设置页**：`MainActivity` 顶栏的 `action_appearance` → `Intent(SettingsActivity)`；页面没有独立的导出入口。
- **关于页**：设置页最底部 `helpButton` → `AboutActivity`；`AboutActivity` 不导出、无 intent-filter，外部无法直接启动。
- **字号列表**：点 `font_size_row` / `editor_font_size_row` → `AlertDialog.setSingleChoiceItems`，列出 10..34sp 的每个整数；选中即回调。
- **取色器**：点任意颜色行 → `ColorPickerDialog.show()`；确认后回调完整 ARGB。
- **通知权限**：`MainActivity.onContentLoaded` 收尾时调 `maybeAskNotificationPermission`，仅 `freshEntry` 且从未标记过时走一次。
- **关于页内链接**：页内锚点留在 WebView；http(s)/mailto 交给系统浏览器；其它 scheme 拦截。第一行的固定仓库链接走同一个 `openExternal()`。

## 数据流 / 生命周期

1. `SettingsActivity.onCreate`：`enableEdgeToEdge()` → inflate → 消费系统栏 insets → 设标题 → `loadSettings()` → 初始化预览背景 → `setupFontSizeRows()` / `setupColorRows()` → `renderAll()` → `updatePreview()`。
2. 字号：点行 → 单选列表；`onPicked` 写入字段 → `renderFontSizeRows()` / `updatePreview()` → `persist()`（写两组字号与颜色 + 刷新小组件）。
3. 颜色：点行 → `ColorPickerDialog.show()`；确认后 `set(picked)` → 重绘该行 swatch / `#AARRGGBB` → `persist()`；小组件文字/背景还会同步 `updatePreview()`。
4. `persist()`：一次性 `prefs.edit()` 写 `WidgetSettings.KEY_FONT_SIZE`、`EditorSettings.KEY_FONT_SIZE`、`WidgetSettings.KEY_TEXT_COLOR`、`WidgetSettings.KEY_BG_ARGB` 与四个 `EditorSettings.KEY_*`，然后 `TextWidgetProvider.updateWidgetsAsync(this)`（v8.8.3，读盘在 IO 协程，不占设置页主线程）并排一次 `WidgetRefreshJobService.schedule(this)`（v8.8.5，8 秒后兜底；固定 job id 只保留一个）；编辑页与小组件下一次读取时看到新值。
5. `resetSettings()`：9 个字段回到各自默认值，`persist()` 后 `renderAll()` + `updatePreview()`。
6. 关于页：`onCreate` → 消费 insets → 设置 56dp 顶栏 → `setupRepoLink()` → `showVersion()` → `showContent()`：读 `assets/readme.html`，成功则构造加固 WebView；失败则 `readMarkdownFallback()` → 等宽 `TextView`。深浅色切换时 Activity 重建。
7. 通知权限：首次启动 → 未标记则 `markAsked` → 通知已启用则返回 → 否则应用内说明框「开启通知」→ API 33+ 未授权时 `launch(POST_NOTIFICATIONS)`，否则 `openNotificationSettings()`；永久拒绝时再给一次「去设置」并保持抑制到 `onResume`。

## 依赖

- `WidgetSettings` / `EditorSettings`：外观读写的唯一入口，都落在 `hello_prefs`（`AppPreferences` / `Context.prefs`）。
- `TextWidgetProvider.updateWidgets`：设置持久化后刷新桌面小组件。
- `ColorPickerDialog` / `HsvColorPickerView`：只依赖系统 Canvas / Dialog / TextView；不引入 material 或第三方取色库。
- `PackageManager` / `PackageInfoCompat`：关于页版本号（不用 `BuildConfig`）。
- `WebView` + `WebViewClient`：关于页渲染；`androidx.core` 的 `DrawableCompat` / `ViewCompat` / `PackageInfoCompat`。
- 资源：`activity_settings.xml` / `activity_about.xml`、`values*/strings.xml`（`settings_*` / `about_*` / `color_*` / `notification_*`）、`values*` 的 `settings_*` 颜色、`themes.xml` 的按钮 / 行样式、`drawable/bg_*` 与 `ic_restore` / `ic_info` / `ic_chevron_right`。

## 不变量与坑

- **设置页只写外观**：`persist()` 的 8 个键之外不碰正文、同步配置、通知权限；「恢复默认设置」同样只重置外观。
- **两组字号彻底分开**：编辑器读 `EditorSettings.KEY_FONT_SIZE`，小组件读 `WidgetSettings.KEY_FONT_SIZE`；只有编辑器新键**缺失**时才回退到旧共享值，设置页保存后新键存在，回退结束。不要把两者又合并回一个键。
- **不要动小组件 px 下发**：`TextWidgetService` 仍按应用进程 `applyDimension(SP → px)` 后以 `PX` 下发（v8.6.1 的修复）；设置页只改字号数值，不能把 px 换算移回桌面进程。
- **背景 alpha 存 ARGB**：新键是 `widget_bg_argb`；旧 `widget_bg_color` + `widget_bg_alpha` 仅迁移读取。不要在 `persist()` 里再写旧键，否则旧值会和新值长期不一致。
- **取色器只写确认结果**：`ColorPickerDialog` 内的拖动 / 输入只改对话框状态；点「确定」才回调并落盘。取消不能改任何设置。
- **不新增 material 依赖**：两个按钮是 `Button` + `ripple/shape` 手工复刻 Material 3 的 tonal / outlined，样式在 `themes.xml`；如果以后引入 material，必须整页回归并更新这条。
- **两个底部按钮的位置与 ID 不变**：`btn_reset` 在上、`helpButton` 在下，都是 `match_parent`、48dp 触摸目标；仪器化 `AboutInstrumentedTest` 依赖这个顺序与 ID。
- **关于页必须离线**：`AboutActivity` 关闭 JS/文件/Content/DOM Storage、`blockNetworkLoads=true`、`loadsImagesAutomatically=false`；只放行页内锚点与 http(s)/mailto。
- **关于页不导出**：`exported=false`、无 intent-filter；E2E 只能从主界面 → 设置 → 滚到底 → `helpButton` 进入。
- **仓库链接固定在版本行之上**：`about_repo` 必须是页面第一行，文本就是 `about_repo_url` 的 URL 本身；改仓库地址只改中英两份 strings。
- **版本号来自 PackageManager**：不要用 `BuildConfig`。
- **insets 只消费一次**：设置页与关于页的根布局监听器都返回 `WindowInsetsCompat.CONSUMED`。
- **通知权限只问一次**：`markAsked` 在展示说明 UI 之前调用；用户点「暂不」或返回也算问过；永久拒绝只能引导去设置。
- **半透明编辑区顶栏要预合成**：`EditorSettings.compositeOver()` 用窗口底色把 alpha 合成成不透明色，顶栏不能直接拿半透明背景色。

## 已知问题 / 待验证

- **关于页内容会过期**：只在下一次构建时更新；README/PRIVACY/THIRD_PARTY 改动后不重新发版，关于页仍是旧内容（v8.6.0 的已知边界）。
- **关于页只含中文文档**：`readme.html` 由中文 README 等生成，英文用户看到的是中文内容；这是当前范围，未做双语关于页。
- **WebView 兜底排版差**：`showFallback` 是 12sp 等宽 TextView，表格/长链接不可读；只在 WebView 不可用或主框架加载失败时出现。
- **通知权限的边界**：API ≤32 没有运行时权限，只能在系统设置里关；永久拒绝后 `launch()` 不再弹系统窗；只检查应用级开关，不逐个检查渠道。
- **取色器/按钮的像素观感需真机验收**：HSV 色盘在窄屏 / 大字体下是否好拖、A/R/G/B 输入框是否被键盘遮挡、Material 3 按钮在深色下的对比度，CI 只能覆盖对话框打开、字段、持久化与布局存在性。
- **半透明背景的桌面表现需真机验收**：`RemoteViews.setBackgroundColor` 对半透明颜色的合成由 launcher 决定；编辑页背景的 alpha 由窗口底色透出，真机上需比对顶栏/编辑区是否同色。
- **旧值迁移只覆盖一次**：用户从 v8.7.0 升级后首次读取会把旧 RGB+百分比合成成 ARGB；若之后又降级再升级，旧键不会跟随新值更新（刻意不双写）。
