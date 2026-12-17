# app/widget Map

> 静态现状快照，不是决策历史。决策见 `.agents/decisions/app/widget.md`。
> Verified: 2026-12-05
> Maintained: 2026-12-17（未全量复核：保存/设置后 8 秒兜底刷新 + 内容指纹日志，v8.8.5）

## 职责

- 把正文以**集合式小组件**（`ListView`）显示在桌面：整段内容作为单条列表项渲染，长内容在组件内上下滚动，无需常驻后台进程。
- 提供「点开应用」的两个入口：根容器（短内容时文字下方的空白）与列表项文字，都打开 `MainActivity`。
- 维护外观设置（小组件字号、文字色、背景 ARGB），由设置页写入 `hello_prefs`；小组件字号与编辑区字号相互独立。
- 应用更新或重启解锁后主动刷新，避免桌面停留在旧 `RemoteViews`、透明初始布局或 XML 默认 14sp；解锁窗口内若桌面/系统尚未就绪，再用一次性延迟任务补刷。

## 关键类型

- `TextWidgetProvider : AppWidgetProvider`：重写 `onUpdate`，用 `goAsync()` 保活系统广播并等 `updateWidgetsAsync` 完成后 `finish()`；伴生对象提供 `suspend updateWidgets(context, appWidgetIds: IntArray? = null)`（IO + `Mutex`，`isUserUnlocked` 检查）、`updateWidgetsAsync(context, appWidgetIds: IntArray? = null): Job`（独立 IO 协程，异常内部记录；**只给仍活跃的调用方/广播/JobService，不能用于退出前刷新**）与 `@VisibleForTesting internal buildWidgetViews(context, appWidgetId, content: String?)`（API 31+ 要求 `content` 非 null），私有 `buildRemoteCollectionItems` / `openAppPendingIntent`。`刷新小组件` 日志带 `contentLen/contentHash`（不打印正文），刷新提交后记录 `小组件更新已提交`。
- 常量 `REQUEST_OPEN_APP_ROOT = 0` / `REQUEST_OPEN_APP_ITEM = 1`：根容器与列表项模板用不同 requestCode，避免 `PendingIntent` 互相复用。
- `TextWidgetService : RemoteViewsService`：`onGetViewFactory` 直接返回 `TextWidgetFactory(applicationContext)`，不读 widget id、不读 `OPTION_APPWIDGET_*`。
- `TextWidgetService.TextWidgetFactory`（`@VisibleForTesting internal`，实现 `RemoteViewsFactory`）：`onCreate` / `onDataSetChanged` → `reload()` → `runBlocking { loadWidgetDisplayText(context) }`（binder 线程上的同步回调，仅 API 24–30 路径）；`getCount()` 恒为 1；`getViewAt` 调用共享的 `buildWidgetItemViews`；`getViewTypeCount()` = 1、`hasStableIds()` = false、`getLoadingView()` = null。
- `loadWidgetDisplayText`（top-level internal `suspend`）/ `buildWidgetItemViews`：API 24–30 的 `RemoteViewsFactory` 与 API 31+ 的直接集合项共用同一套内容三态与 px 字号换算；两条路径不得各写一份。`loadWidgetDisplayText` 不自带线程切换或 `runBlocking`，由调用方决定执行线程。
- `WidgetSettings`（`object`）：键 `widget_font_size`（Float，sp，只服务小组件）、`widget_text_color`、`widget_bg_argb`（完整 ARGB）；默认 14f / 白 / 透明。旧 `widget_bg_color` + `widget_bg_alpha` 只在 `bgArgb()` 里迁移读取；`effectiveBgColor` 在 alpha=0 时返回 `Color.TRANSPARENT`，否则返回完整 ARGB。
- `WidgetUpdateReceiver : BroadcastReceiver`：处理 `ACTION_MY_PACKAGE_REPLACED` 与 `ACTION_BOOT_COMPLETED`；`onReceive` 用 `goAsync()` 保活广播，立即排一次延迟补刷并启动 `updateWidgetsAsync`，完成时 `finish()`。
- `WidgetRefreshJobService : JobService`（v8.8.2，v8.8.3 异步化，v8.8.5 扩展到保存/设置兜底）：固定 id（`JOB_ID`，`@VisibleForTesting internal`）的一次性 JobScheduler 任务，延迟 8 秒启动 `updateWidgetsAsync`；`onStartJob` 返回 `true`，任务完成且未被 `onStopJob` 停止时调用 `jobFinished`；`onStopJob` 取消协程并返回 `false`，之后不再调用 `jobFinished`。无网络/存储约束、不持久化、不常驻，无新权限。`updateWidgets` 在 `UserManager.isUserUnlocked == false` 时跳过 AppWidgetManager 并排期；`TextWidgetProvider.onUpdate`、接收器、`MainActivity.saveContent` 与 `SettingsActivity.persist` 都会排期。
- 布局：`widget_layout.xml`（`FrameLayout` id `widget_root` + `ListView` id `widget_list`）、`widget_list_item.xml`（`TextView` id `widget_item_text`）、`widget_preview.xml`（选择器预览）、`widget_info.xml`（尺寸契约）。

## 入口

- Manifest 注册（全部 `exported="false"`）：
  - `receiver TextWidgetProvider`：`APPWIDGET_UPDATE` intent-filter + `meta-data android.appwidget.provider=@xml/widget_info`；
  - `receiver WidgetUpdateReceiver`：`MY_PACKAGE_REPLACED` + `BOOT_COMPLETED` intent-filter；
  - `service TextWidgetService`：`android:permission="android.permission.BIND_REMOTEVIEWS"`（仅 API 24–30 使用）；
  - `service WidgetRefreshJobService`：`android:permission="android.permission.BIND_JOB_SERVICE"`、`exported=false`。
- 系统回调：添加组件、桌面重启、显式刷新等时机由系统投递 `APPWIDGET_UPDATE` → `onUpdate` → `updateWidgetsAsync`。`updatePeriodMillis="0"`，没有周期刷新。
- 应用内刷新：`MainActivity.saveContent` 被接受后先排一次 `WidgetRefreshJobService.schedule`（8 秒兜底），写盘结束后（成功或失败都刷）在 IO 续体里 **await `updateWidgets`**，刷新提交后才回主线程执行 `onDone` / `finish`；`SettingsActivity.persist()`（点选字号、取色器确认等交互结束）落 prefs 后调 `updateWidgetsAsync`（设置页仍在前台）并排一次 8 秒兜底；`WidgetUpdateReceiver` 在包更新与开机解锁后调；`WidgetRefreshJobService` 在解锁/桌面恢复窗口后调。
- 列表数据源：API 31+ 在 `buildWidgetViews` 里用 `setRemoteAdapter(widget_list, RemoteCollectionItems)` 直接携带单条列表项（不绑定服务）；API 24–30 仍用 `setRemoteAdapter(widget_list, Intent(context, TextWidgetService){ data = widget://... })`。

## 数据流 / 生命周期

- **刷新链**：`updateWidgets` 是挂起函数，在 `Dispatchers.IO` + `refreshMutex` 中执行；先查 `UserManager.isUserUnlocked`（未解锁则排延迟任务并返回）→ 解析 id（`onUpdate` 传入的数组，或 `AppWidgetManager.getAppWidgetIds(ComponentName(...))`）；API 31+ 先 `loadWidgetDisplayText` 读一次内容，再逐个 `updateAppWidget(id, buildWidgetViews(..., content))`；API 24–30 逐个更新后调 `notifyAppWidgetViewDataChanged`，由框架回调工厂的 `onDataSetChanged`。`Mutex` 串行化整段读取 + 更新，避免快速保存时旧内容最后写入。
- **线程模型（v8.8.3，v8.8.4 修正退出顺序，v8.8.5 加兜底）**：`updateWidgetsAsync` 在独立 `CoroutineScope(Dispatchers.IO)` 启动并返回 `Job`，异常在内部捕获记录；`onUpdate` / `WidgetUpdateReceiver` 用 `goAsync()` 把广播保活到 `Job` 完成，主线程不读盘；`SettingsActivity` 用异步入口。**`MainActivity.saveContent` 必须 await `updateWidgets`，不能用 fire-and-forget**：Activity finish / 跳设置页后进程进入 cached，系统可随时冻结/回收，刷新协程可能来不及提交（官方《Processes and app lifecycle》）。已经提交的刷新在 finish 前完成，之后进程状态不影响桌面。`goAsync()` 不延长广播约 10 秒的 ANR 时限，只允许把 IO 移出主线程。
- **提交 ≠ 桌面已显示（v8.8.5）**：用户日志显示 8.8.4 的立即刷新已到 `AppWidgetServiceImpl`（4 个 id），但刚更新应用 / 宿主重建或退出时桌面可能未应用这次 RemoteViews，下一次更新才显示。保存 / 设置变更后额外排一次 8 秒后的一次性 Job 兜底（系统持有，进程被冻结/回收仍会运行）；重复排期替换同一 job id。
- **解锁窗口补刷**：`TextWidgetProvider.onUpdate` / `WidgetUpdateReceiver` 在启动异步刷新时立即排期 `WidgetRefreshJobService.schedule`（固定 id，重复排期会替换，8 秒后执行一次）；日志实测解锁前后系统可能出现 `User 0 must be unlocked for widgets to be available` 与 `Widget id N already bound`，立即刷新可能落在宿主要么未解锁、要么尚未恢复的窗口里。
- **`buildWidgetViews` 只做四件事**：设置根容器背景色（`WidgetSettings.effectiveBgColor`）、按 API 级别设置 `setRemoteAdapter`（直接集合项或服务 Intent）、根容器 `setOnClickPendingIntent`、列表 `setPendingIntentTemplate`。
- **列表项**：`setTextViewText(widget_item_text, content)`、`setTextViewTextSize(widget_item_text, COMPLEX_UNIT_PX, fontPx)`、`setInt(widget_item_text, "setTextColor", ...)`、`setOnClickFillInIntent(widget_item_text, Intent())`（空 Intent 由模板补全，官方唯一受支持的集合项点击做法）。
- **内容三态**（`loadWidgetDisplayText`）：`ContentRead.Success` 且非空白 → 原文；`Success` 且空白 → `widget_empty_hint`（「点此编辑」）；`ContentRead.Failed` → `widget_read_failed`（「内容读取失败，点此查看」）。待下次数据变化再重试。
- **字号换算**：`WidgetSettings.fontSp`（默认 14sp）→ `TypedValue.applyDimension(COMPLEX_UNIT_SP, fontSp, context.resources.displayMetrics)` 得到 px → 以 `COMPLEX_UNIT_PX` 下发。绝不把 sp 交给桌面进程解释。
- **服务生命周期**：API 24–30 仍由 `RemoteViewsService` 绑定式服务提供数据，渲染/滑动结束即停止；API 31+ 不再绑定这个服务。两条路径都没有定时任务与后台常驻。
- **点击语义**：根容器承接列表之外的空白区域；列表项承接文字区域。两者都构造 `Intent(MainActivity)`（`FLAG_ACTIVITY_NEW_TASK or FLAG_ACTIVITY_CLEAR_TOP`）+ `FLAG_UPDATE_CURRENT or FLAG_IMMUTABLE` 的 `PendingIntent`。

## 依赖

- 存储：`ContentStore.readResult()` 与 `ContentRead`（小组件唯一的数据来源）；工厂与 API 31+ 的直接集合项都直接读同一份 DataStore 文件。
- 设置：`AppPreferences`（`hello_prefs`）与 `WidgetSettings`；编辑页不再读这里的 `fontSp`（v8.8.0 起读 `EditorSettings.fontSp`）。
- 平台：`AppWidgetManager`、`RemoteViews` / `RemoteCollectionItems`（API 31+）、`RemoteViewsService` / `RemoteViewsFactory`（API 24–30）、`PendingIntent`、`AppWidgetProvider`、`BroadcastReceiver`。
- 资源：`R.layout.widget_layout` / `widget_list_item` / `widget_preview`、`R.id.widget_root` / `widget_list` / `widget_item_text`、`R.string.widget_empty_hint` / `widget_read_failed` / `widget_preview_sample` / `widget_description`。

## 不变量与坑

- **根容器必须是普通 `ViewGroup`**（当前是 `FrameLayout`）：`ListView` 本身绝不能 `setOnClickPendingIntent`，部分桌面（含 MIUI）会因此整块加载失败。
- **`ListView` 高度必须是 `wrap_content`**：写成 `match_parent` 会把文字下方空白圈进列表，根容器收不到那片区域的点击。列表项高度只由文字 + 8dp 内边距决定，不做任何尺寸估算，也不再重写 `onAppWidgetOptionsChanged`。
- **点击只用官方两条通道**：根容器 `setOnClickPendingIntent`、集合项 `setPendingIntentTemplate` + `setOnClickFillInIntent`；两种点击的 requestCode 必须不同。
- **字号必须应用侧算 px**：`RemoteViews.setFloat("setTextSize")` 会在桌面进程按桌面 density/scaledDensity 解释，同一「17sp」在 HyperOS 等桌面会显示成不同大小；且 XML 默认 14sp 会在包更新后被部分桌面重新 inflate 出来。
- **API 31+ 不要改回 `setRemoteAdapter(int, Intent)`**：Android 17 会把旧 Intent 适配器转换成 `RemoteCollectionItems`，转换过程在应用进程自绑定 `RemoteViewsService`，最多等 20 秒；解锁后的系统繁忙期若超时/失败，框架会提交空集合且不回退旧 RemoteViews，桌面只剩透明初始布局。直接集合项把内容随 RemoteViews 一起发出去，没有这条服务绑定链路。
- **开机/解锁补刷要分层**：第一层是系统 `APPWIDGET_UPDATE` 与 `BOOT_COMPLETED` 立即刷新；第二层是 `WidgetRefreshJobService` 的一次性 8 秒延迟刷新。`RECEIVE_BOOT_COMPLETED` 已在 v7.9 为 JobScheduler 声明，不新增权限。**不要在 `isUserUnlocked == false` 时调用 `AppWidgetManager`**（会抛 `User 0 must be unlocked...`），也不能仅靠立即刷新就认为解锁窗口已过。
- **主线程不得读盘（v8.8.3）**：`loadWidgetDisplayText` 是 `suspend`；API 31+ 只在 `updateWidgets` / `updateWidgetsAsync` 的 IO 协程里读 DataStore，`buildWidgetViews` 不再提供「`content == null` 时自行同步读盘」的 fallback（API 31+ 必须传非 null）。API 24–30 的 `RemoteViewsFactory` 仍由 binder 线程 `runBlocking` 读盘，这是旧路径的固有形态。**广播的 `goAsync()` 只移线程，不延长约 10 秒时限**。
- **退出路径先提交刷新再 finish（v8.8.4）**：`MainActivity.saveContent` 在 `ContentStore.saveScope` 的 IO 续体里 `await TextWidgetProvider.updateWidgets`，然后才 `withContext(Dispatchers.Main)` 调 `onDone`（返回键会 `finish()`、打开设置页会 `startActivity()`）。这是对 v8.8.3 fire-and-forget 的修正：`updateWidgetsAsync` 的独立协程不等于进程保活；cached 进程可被系统冻结/回收，未提交的刷新只能等下次退出重新触发。
- **保存后必须有延迟兜底（v8.8.5）**：`MainActivity.saveContent`（通过前置闸门后、写盘协程启动前）与 `SettingsActivity.persist` 都要排 `WidgetRefreshJobService`。只在 `TextWidgetProvider.onUpdate` / `WidgetUpdateReceiver` 排期不够：用户刚更新应用后第一次编辑退出，立即更新可能被宿主漏收，而 package-replaced 的 8 秒任务可能已经在编辑前跑完。固定 job id 保证只保留一个待执行任务。
- **日志标签**：`TextWidgetProvider` 记录刷新 id 数量/direct 路径/`contentLen`/`contentHash`/未解锁跳过；`MainActivity` 的 `保存完成` 记录 `seq`/`len`/`hash`；`WidgetUpdateReceiver` 记录收到的 action；`WidgetRefreshJob` 记录延迟任务执行。排查刷新问题时用 `adb logcat -b all -s MainActivity ContentStore TextWidgetProvider WidgetUpdateReceiver WidgetRefreshJob AppWidgetManager AppWidgetServiceImpl`；保存与刷新的 hash 不同=读到了旧内容，相同但桌面不显示=提交之后的问题。
- **包更新后必须主动刷新**：靠 `WidgetUpdateReceiver` 监听 `MY_PACKAGE_REPLACED`（系统广播，无需新权限），否则桌面可能继续显示旧 `RemoteViews`。
- **两套路径共用同一套内容与 px 换算**：`loadWidgetDisplayText` / `buildWidgetItemViews` 是唯一实现；新增文案或改字号换算时不能只改 service 或只改 provider。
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
- **重启解锁刷新（v8.8.2 核心验收）**：在 Android 17 / HyperOS 4 上重启 → 解锁进入桌面，不打开应用，观察小组件是否在几秒内显示正文（而不是透明占位）；再覆盖安装一次确认 `MY_PACKAGE_REPLACED` 仍正常。若仍失败，抓 `adb logcat -b all -s TextWidgetProvider WidgetUpdateReceiver WidgetRefreshJob AppWidgetManager AppWidgetServiceImpl`（v8.8.2 起有刷新/延迟任务日志）。CI 无法模拟该 OEM 桌面时序。
- **直接集合项的点击与滚动**：API 31+ 用 `RemoteCollectionItems` 后，点文字/空白是否仍打开应用、长文是否仍可滚动；自动化只钉内容与 px 字号，真实点击投递需真机验收。
- **API 24–30 的 `onDataSetChanged` 线程**：加日志或 StrictMode 观察回调线程，确认 `runBlocking` 读盘不会卡住桌面渲染（代码注释假设框架在后台线程回调）；API 31+ 已不再走这个回调。
