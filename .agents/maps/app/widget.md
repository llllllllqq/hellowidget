# app/widget Map

> 静态现状快照，不是决策历史。决策见 `.agents/decisions/app/widget.md`。
> Verified: 2026-12-05
> Maintained: 2026-12-11（未全量复核：ARGB 背景与字号分离，v8.8.0）

## 职责

- 把正文以**集合式小组件**（`ListView`）显示在桌面：整段内容作为单条列表项渲染，长内容在组件内上下滚动，无需常驻后台进程。
- 提供「点开应用」的两个入口：根容器（短内容时文字下方的空白）与列表项文字，都打开 `MainActivity`。
- 维护外观设置（小组件字号、文字色、背景 ARGB），由设置页写入 `hello_prefs`；小组件字号与编辑区字号相互独立。
- 应用更新后主动刷新，避免桌面停留在旧 `RemoteViews` 或布局 XML 的默认 14sp。

## 关键类型

- `TextWidgetProvider : AppWidgetProvider`：只重写 `onUpdate`；伴生对象提供 `updateWidgets(context, appWidgetIds: IntArray? = null)` 与 `@VisibleForTesting internal buildWidgetViews(context, appWidgetId)`，私有 `openAppPendingIntent(context, requestCode)`。
- 常量 `REQUEST_OPEN_APP_ROOT = 0` / `REQUEST_OPEN_APP_ITEM = 1`：根容器与列表项模板用不同 requestCode，避免 `PendingIntent` 互相复用。
- `TextWidgetService : RemoteViewsService`：`onGetViewFactory` 直接返回 `TextWidgetFactory(applicationContext)`，不读 widget id、不读 `OPTION_APPWIDGET_*`。
- `TextWidgetService.TextWidgetFactory`（`@VisibleForTesting internal`，实现 `RemoteViewsFactory`）：`onCreate` / `onDataSetChanged` → `reload()`；`getCount()` 恒为 1；`getViewAt` 组装单条 `widget_list_item`；`getViewTypeCount()` = 1、`hasStableIds()` = false、`getLoadingView()` = null。
- `WidgetSettings`（`object`）：键 `widget_font_size`（Float，sp，只服务小组件）、`widget_text_color`、`widget_bg_argb`（完整 ARGB）；默认 14f / 白 / 透明。旧 `widget_bg_color` + `widget_bg_alpha` 只在 `bgArgb()` 里迁移读取；`effectiveBgColor` 在 alpha=0 时返回 `Color.TRANSPARENT`，否则返回完整 ARGB。
- `WidgetUpdateReceiver : BroadcastReceiver`：只处理 `ACTION_MY_PACKAGE_REPLACED`，转调 `updateWidgets`。
- 布局：`widget_layout.xml`（`FrameLayout` id `widget_root` + `ListView` id `widget_list`）、`widget_list_item.xml`（`TextView` id `widget_item_text`）、`widget_preview.xml`（选择器预览）、`widget_info.xml`（尺寸契约）。

## 入口

- Manifest 注册（全部 `exported="false"`）：
  - `receiver TextWidgetProvider`：`APPWIDGET_UPDATE` intent-filter + `meta-data android.appwidget.provider=@xml/widget_info`；
  - `receiver WidgetUpdateReceiver`：`MY_PACKAGE_REPLACED` intent-filter；
  - `service TextWidgetService`：`android:permission="android.permission.BIND_REMOTEVIEWS"`。
- 系统回调：添加组件、桌面重启、显式刷新等时机由系统投递 `APPWIDGET_UPDATE` → `onUpdate` → `updateWidgets`。`updatePeriodMillis="0"`，没有周期刷新。
- 应用内刷新：`MainActivity.saveContent` 每次写盘结束后（成功或失败都刷）调 `updateWidgets`；`SettingsActivity.persist()`（滑杆松手、选色确认等交互结束）落 prefs 后调 `updateWidgets`；`WidgetUpdateReceiver` 在包更新后调。
- 列表数据源：`buildWidgetViews` 用 `setRemoteAdapter(widget_list, Intent(context, TextWidgetService).apply { data = Uri.parse("widget://<packageName>/<appWidgetId>") })` 绑定工厂。

## 数据流 / 生命周期

- **刷新链**：`updateWidgets` 解析 id（`onUpdate` 传入的数组，或 `AppWidgetManager.getAppWidgetIds(ComponentName(...))`）→ 逐个 `updateAppWidget(id, buildWidgetViews(...))` → 若 ids 非空再 `notifyAppWidgetViewDataChanged(ids, R.id.widget_list)`，框架随后回调工厂的 `onDataSetChanged`。
- **`buildWidgetViews` 只做四件事**：设置根容器背景色（`WidgetSettings.effectiveBgColor`）、`setRemoteAdapter`、根容器 `setOnClickPendingIntent`、列表 `setPendingIntentTemplate`。
- **列表项**：`setTextViewText(widget_item_text, content)`、`setTextViewTextSize(widget_item_text, COMPLEX_UNIT_PX, fontPx)`、`setInt(widget_item_text, "setTextColor", ...)`、`setOnClickFillInIntent(widget_item_text, Intent())`（空 Intent 由模板补全，官方唯一受支持的集合项点击做法）。
- **内容三态**（`reload`）：`ContentRead.Success` 且非空白 → 原文；`Success` 且空白 → `widget_empty_hint`（「点此编辑」）；`ContentRead.Failed` → `widget_read_failed`（「内容读取失败，点此查看」）。待下次数据变化再重试。
- **字号换算**：`WidgetSettings.fontSp`（默认 14sp）→ `TypedValue.applyDimension(COMPLEX_UNIT_SP, fontSp, context.resources.displayMetrics)` 得到 px → 以 `COMPLEX_UNIT_PX` 下发。绝不把 sp 交给桌面进程解释。
- **服务生命周期**：`RemoteViewsService` 是绑定式服务，桌面渲染时系统临时绑定，渲染/滑动结束即停止；`onDestroy` 清空 `content`，没有定时任务与后台常驻。
- **点击语义**：根容器承接列表之外的空白区域；列表项承接文字区域。两者都构造 `Intent(MainActivity)`（`FLAG_ACTIVITY_NEW_TASK or FLAG_ACTIVITY_CLEAR_TOP`）+ `FLAG_UPDATE_CURRENT or FLAG_IMMUTABLE` 的 `PendingIntent`。

## 依赖

- 存储：`ContentStore.readResult()` 与 `ContentRead`（小组件唯一的数据来源）；工厂运行在本应用进程，直接读同一份 DataStore 文件。
- 设置：`AppPreferences`（`hello_prefs`）与 `WidgetSettings`；编辑页不再读这里的 `fontSp`（v8.8.0 起读 `EditorSettings.fontSp`）。
- 平台：`AppWidgetManager`、`RemoteViews`、`RemoteViewsService` / `RemoteViewsFactory`、`PendingIntent`、`AppWidgetProvider`、`BroadcastReceiver`。
- 资源：`R.layout.widget_layout` / `widget_list_item` / `widget_preview`、`R.id.widget_root` / `widget_list` / `widget_item_text`、`R.string.widget_empty_hint` / `widget_read_failed` / `widget_preview_sample` / `widget_description`。

## 不变量与坑

- **根容器必须是普通 `ViewGroup`**（当前是 `FrameLayout`）：`ListView` 本身绝不能 `setOnClickPendingIntent`，部分桌面（含 MIUI）会因此整块加载失败。
- **`ListView` 高度必须是 `wrap_content`**：写成 `match_parent` 会把文字下方空白圈进列表，根容器收不到那片区域的点击。列表项高度只由文字 + 8dp 内边距决定，不做任何尺寸估算，也不再重写 `onAppWidgetOptionsChanged`。
- **点击只用官方两条通道**：根容器 `setOnClickPendingIntent`、集合项 `setPendingIntentTemplate` + `setOnClickFillInIntent`；两种点击的 requestCode 必须不同。
- **字号必须应用侧算 px**：`RemoteViews.setFloat("setTextSize")` 会在桌面进程按桌面 density/scaledDensity 解释，同一「17sp」在 HyperOS 等桌面会显示成不同大小；且 XML 默认 14sp 会在包更新后被部分桌面重新 inflate 出来。
- **包更新后必须主动刷新**：靠 `WidgetUpdateReceiver` 监听 `MY_PACKAGE_REPLACED`（系统广播，无需新权限），否则桌面可能继续显示旧 `RemoteViews`。
- **读失败不能显示成空白**：空白会被用户理解为「内容没了」，必须显示 `widget_read_failed`；纯空白内容同样按空处理（`ifBlank`）。
- **`widget_info.xml` 尺寸契约**：API 31+ 只读 `targetCellWidth=4` / `targetCellHeight=3`（默认 4×3）；API ≤30 按 70n−30 折算，`minWidth=250dp` / `minHeight=180dp`；`minResizeWidth=110dp` / `minResizeHeight=40dp`（下限 2×1，不声明 `minResize*` 时下限会等于 min 值）。这些声明值由 `WidgetSizingTest.declaredSizing_matchesTheAgreedContract` 用 DOM 解析钉住。
- **预览与真实布局同参**：`widget_preview.xml` 也是 8dp 内边距、14sp、白字，文字来自 `widget_preview_sample`；`previewLayout` 仅 API 31+ 读取，旧平台忽略未知属性。
- **背景只有一个来源**：整块背景画在根容器，列表与列表项背景透明；`effectiveBgColor` 为 `Color.TRANSPARENT` 时不铺底色（透出桌面壁纸），点击不受影响。
- **列表无分隔与过滚动**：divider 透明且高度 0、`overScrollMode="never"`，避免滚动到边缘出现视觉噪音。

## 已知问题 / 待验证

**已知问题（代码注释或测试里明确记录的）：**

- **launcher 行为无法在 CI 验证**：`WidgetBehaviourTest` 注释写明 `AppWidgetHost.allocateAppWidgetId` 需要系统签名权限，CI 只能钉「布局几何 + `RemoteViews` 组装结果 + 工厂输出」；真实点击投递、缩放、拖拽需真机验收，`widget_info.xml` 注释也要求改完在桌面拖一下。
- **没有仪器化用例**：`app/src/androidTest` 下没有 widget 相关测试类（glob 可复核），桌面侧行为完全没有自动化覆盖。

**待验证（要验什么 / 怎么验）：**

- **默认尺寸与缩放下限**：真机添加组件确认默认 4×3，能拖到 2×1 且内容仍可读、可滚动（CI 只能钉 `widget_info.xml` 的声明值）。
- **整块可点**：短内容时点文字下方空白、长内容时点文字，都应打开应用；在 MIUI / HyperOS 桌面上另验组件不会加载失败。
- **小组件字号 px 稳定性**：设置 10sp 与 34sp 各一次，确认桌面实际大小等于应用进程算出的 px（不要求与编辑区一致，v8.8.0 起两者独立）；重点覆盖系统字体缩放/桌面 density 变化。
- **半透明背景**：选择 A=128 的背景，确认桌面合成出的颜色符合预期（launcher 对 RemoteViews 背景 alpha 的处理只能在真机看）。
- **包更新刷新**：覆盖安装新版本后立即观察小组件字号/配色是否仍是用户设置值（`MY_PACKAGE_REPLACED` 在真机上的到达时机 CI 无法覆盖）。
- **`onDataSetChanged` 线程**：加日志或 StrictMode 观察回调线程，确认 `runBlocking` 读盘不会卡住桌面渲染（代码注释假设框架在后台线程回调）。
