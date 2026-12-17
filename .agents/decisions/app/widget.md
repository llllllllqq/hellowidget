# app/widget Decisions

> 快照，真相源是 git 历史与 `CHANGELOG.md`。新决策追加，不改写历史。
> Last distilled: 2026-12-17 (v8.8.5)

## 约束索引

- **D1** — 根容器 `widget_root` 承接点击，`ListView` 用 `wrap_content`；绝不把列表项撑到宿主高度（v8.5.0）
- **D2** — 尺寸契约：默认 4×3、可缩放到 2×1，`minWidth/minHeight` 与 `targetCell*` 同时给（v8.5.1）
- **D3** — 字号先在应用进程按 SP 算成 px，再以 `COMPLEX_UNIT_PX` 下发（v8.6.1）
- **D4** — 监听 `MY_PACKAGE_REPLACED`，应用更新后主动刷新 RemoteViews（v8.6.1）
- **D5** — 读盘失败显示「内容读取失败」，不显示空白（v8.4.0）
- **D6** — 整段内容作为单条列表项渲染，靠 `ListView` 原生滚动（v3.0）
- **D7** — 背景存完整 ARGB；小组件字号与编辑器字号独立（v8.8.0）
- **D8** — API 31+ 用 `RemoteCollectionItems` 直接携带列表项；增加 `BOOT_COMPLETED` 补刷（v8.8.1）
- **D9** — 解锁/桌面恢复窗口后用一次性延迟 Job 再补刷；未解锁时不调用 AppWidgetManager（v8.8.2）
- **D10** — 刷新全面移出主线程：`updateWidgets` 改挂起 + IO/Mutex，广播 `goAsync`，JobService 异步 `jobFinished`（v8.8.3；替代 D8/D9 中保留同步读盘与不异步的部分）
- **D11** — 退出路径必须等待刷新提交后再 finish；`MainActivity.saveContent` 改回 await `updateWidgets`，不再 fire-and-forget（v8.8.4；替代 D10 中 `MainActivity` 异步启动的部分）
- **D12** — 保存/设置变更后排一次固定 id 的 8 秒延迟兜底刷新；日志记录内容长度与 hashCode（v8.8.5）

## 详细

### D1: 点击交给根容器，列表项按内容高度

- **What**：`widget_layout.xml` 根是 `FrameLayout`（`widget_root`），`ListView` 为 `wrap_content`；根容器 `setOnClickPendingIntent` 打开应用，列表项通过 `setPendingIntentTemplate` + `setOnClickFillInIntent` 承接点击。
- **Why**：旧方案把唯一列表项撑到「宿主报告高度 − 防误触余量」，item 高度变成估算值的函数；估算值大于可视高度时短内容多出 1px 滚动余量，出现 v5.8「短内容误滚动半行」。改成根容器接点击后，空白区域天然可点，估算、余量、`onAppWidgetOptionsChanged` 重算全部删除（v8.5.0）。
- **Alternatives**：继续调余量参数；把 ListView `match_parent` 并让列表自己处理空白点击；在列表项里加一个透明 footer。前者是误差补偿，第二种会让根容器收不到空白区域点击，第三种仍依赖高度计算。
- **Chosen**：根容器点击 + `wrap_content` 列表。
- **Tradeoffs**：列表不再铺满小组件，视觉上依赖背景色/根容器；点击语义分成两个 PendingIntent（root 与 item 的 requestCode 不同）。
- **Watch out**：**绝不能对 `ListView` 调 `setOnClickPendingIntent`** —— 部分桌面（含 MIUI）会因此让整个小组件加载失败；`ListView` 不能改成 `match_parent`。
- **Source**：v8.5.0 `b2c2780`、`widget_layout.xml` 顶部注释

### D2: 尺寸契约 4×3 / 2×1

- **What**：`widget_info.xml` 同时声明 `minWidth=250dp` / `minHeight=180dp`（旧系统折算 4×3）、`targetCellWidth=4` / `targetCellHeight=3`（API 31+）、`minResizeWidth=110dp` / `minResizeHeight=40dp`（下限 2×1）、`resizeMode=horizontal|vertical`。
- **Why**：API 31+ 只读 `targetCell*`，API ≤30 只认 `minWidth/minHeight`；旧值还是 v2.0 单行 TextView 时代的 180dp/100dp（约 3×2），导致新旧系统默认尺寸不一致。v8.5.1 按官方折算表（n 格 ≈ 70n − 30dp）对齐到 4×3，并把可缩放下限放开到 2×1。
- **Alternatives**：只写 `targetCell*`（旧系统回到 3×2）；只写 `minWidth/minHeight`（新系统默认不确定）；把默认改成 3×2（与当时的 4×3 现状不符）。
- **Chosen**：两组属性都写，`tools:ignore="UnusedAttribute"` 说明旧平台会忽略未知属性。
- **Tradeoffs**：`minResize*` 若不声明，下限会默认等于 `minWidth/minHeight`，旧系统再也缩不小；实际像素尺寸仍由桌面格子大小决定，不同设备有出入。
- **Watch out**：这些值只影响「默认多大 / 能拖多小」，不影响渲染正确性；launcher 行为无法在 CI 验证，改完必须在桌面拖一下验收。
- **Source**：v8.5.1 `f60cc23`、`widget_info.xml` 顶部注释

### D3: 字号按 px 下发

- **What**：`TextWidgetService` 用 `TypedValue.applyDimension(COMPLEX_UNIT_SP, WidgetSettings.fontSp(context), context.resources.displayMetrics)` 算成 px，再 `setTextViewTextSize(..., COMPLEX_UNIT_PX, fontPx)`。
- **Why**：`RemoteViews.setFloat("setTextSize", 17f)` 会在**桌面进程**按桌面的 `scaledDensity/density` 解释，桌面与应用的字体缩放/密度不一致时，同一个 17sp 会显示成不同大小（HyperOS 等自有桌面常见）。用户反馈升级后设置仍是 17sp、小组件却变小，`font_scale=1.0` 排除了系统字体缩放，但排除不了进程间 density 差异（v8.6.1）。
- **Alternatives**：继续传 SP；在设置页把 17sp 映射成 19sp（治标且随设备漂移）；把字号写死成 dp（失去无障碍字体缩放）。
- **Chosen**：应用进程算 px，RemoteViews 只收物理像素。
- **Tradeoffs**：系统字体缩放变化后，RemoteViews 不会自动重算 px；需要一次刷新（保存内容/改设置/包更新）才生效。
- **Watch out**：不要改回 `setFloat("setTextSize")`；`WidgetBehaviourTest.factory_appliesConfiguredFontSizeAsExactPixels` 是回归锚点。
- **Source**：v8.6.1 `3e1a178`、`fb91ff3`

### D4: 应用更新后主动刷新

- **What**：`WidgetUpdateReceiver` 监听 `ACTION_MY_PACKAGE_REPLACED`，收到后调用 `TextWidgetProvider.updateWidgets(applicationContext)`。
- **Why**：包被替换后，部分桌面会保留旧 RemoteViews（或按 XML 默认 14sp 重新 inflate），直到下一次显式更新/缩放才重新读设置；用户会看到「设置里还是 17sp，小组件却变小」，把设置改成另一个值才恢复（v8.6.1）。
- **Alternatives**：靠 `updatePeriodMillis` 轮询（费电且最小 30 分钟）；靠用户改设置触发；在 `BOOT_COMPLETED` 刷新（更新后不一定重启）。
- **Chosen**：系统发出的包替换广播，零权限、只刷新一次。
- **Tradeoffs**：只覆盖「应用更新」这一种场景；系统字体缩放/桌面重启仍可能显示旧值，直到下一次刷新。
- **Watch out**：不需要新权限；receiver `exported=false`，`MY_PACKAGE_REPLACED` 仍由系统投递。
- **Source**：v8.6.1 `3e1a178`、`WidgetUpdateReceiver.kt` KDoc

### D5: 读盘失败显示明确提示

- **What**：`TextWidgetFactory.reload()` 在 `ContentRead.Failed` 时把内容设为 `widget_read_failed` 文案；成功但空白时显示 `widget_empty_hint`。
- **Why**：旧实现把读失败当空内容，小组件显示空白，用户会以为内容丢了，随后可能在编辑页覆盖磁盘上的唯一副本（v8.4.0）。
- **Alternatives**：显示空白；显示上次缓存内容（要维护第二份状态，且可能过期）；显示错误对话框（小组件里没有对话框）。
- **Chosen**：一条明确的失败文案，等下次 `notifyAppWidgetViewDataChanged` 再重试。
- **Tradeoffs**：失败期间看不到内容；没有主动重试按钮。
- **Watch out**：`ContentStore.read()`（失败返回 `""`）不能用在小组件路径；必须用 `readResult()`。
- **Source**：v8.4.0 `d74d2fb`

### D6: 单条列表项 + 原生滚动

- **What**：`TextWidgetService.TextWidgetFactory.getCount()` 恒为 1；整段文本放进一个 `TextView`，`ListView` 负责上下滚动。
- **Why**：v3.0 把小组件改成可滚动列表；整段文本作为一项可以保留原始换行、软换行与行高，不需要自己分行或分页。
- **Alternatives**：按行拆成多条 item（行高/换行处理复杂，且滚动位置语义改变）；固定高度 + 手动分页（要处理字号/宽度变化）。
- **Chosen**：单条 + 原生滚动。
- **Tradeoffs**：内容很长时单个 item 很高，列表的滚动惯性/定位由框架决定；没有「跳到顶部」等交互。
- **Watch out**：`getViewTypeCount()` 必须与实际类型一致；`hasStableIds=false` 是该实现的现状，不要为了「优化」随意改。
- **Source**：v3.0、`TextWidgetService.kt` KDoc


### D7: 背景 ARGB 与字号独立

- **What**：`WidgetSettings` 新增 `KEY_BG_ARGB`（完整 ARGB），`effectiveBgColor()` 在 alpha=0 时返回 `Color.TRANSPARENT`，否则返回完整 ARGB；旧 `KEY_BG_COLOR` + `KEY_BG_ALPHA` 只在 `bgArgb()` 中迁移读取。小组件字号仍读 `KEY_FONT_SIZE`，但编辑器改读 `EditorSettings.KEY_FONT_SIZE`，两者不再共享。
- **Why**：设置页要支持手动输入 RGBA；若背景继续存「RGB + 101 档百分比」，A 通道 128 会在重新打开时变成 127/128，输入值无法原样保存。字号分离是用户明确要求；小组件侧仍必须保持 v8.6.1 的 px 下发修复。
- **Alternatives**：背景继续存百分比（丢精度）；把旧键直接解释成 ARGB（旧值 alpha 恒为 FF，会吞掉旧透明度）；编辑器继续共用 `widget_font_size`（违背分开设置）。
- **Chosen**：新键存完整 ARGB，旧键只迁移不双写；编辑器新键缺失时回退旧共享值，设置页保存后独立。
- **Tradeoffs**：旧背景透明度只能迁移成近似 ARGB（50% → 127/255）；降级回旧版本时旧键不会跟随新值（刻意不双写）；两组字号需要分别设置。
- **Watch out**：`TextWidgetService` 的 px 换算路径不变；`WidgetBehaviourTest.factory_appliesConfiguredFontSizeAsExactPixels` 仍是 v8.6.1 的回归锚点；`effectiveBgColor` 的 alpha=0 判定不要改成 RGB 相等比较。
- **Source**：v8.8.0 `83241ca`、`WidgetSettings.kt`、`TextWidgetService.kt`


### D8: API 31+ 直接集合项 + 开机解锁补刷

- **What**：`TextWidgetProvider.buildWidgetViews` 在 API 31+ 用 `setRemoteAdapter(widget_list, RemoteCollectionItems)` 直接携带唯一一条列表项；API 24–30 仍用 `setRemoteAdapter(int, Intent)` + `TextWidgetService`。`updateWidgets` 在 API 31+ 只读一次内容、不再调用 `notifyAppWidgetViewDataChanged`；`WidgetUpdateReceiver` 新增 `BOOT_COMPLETED`，解锁后再刷新一次。
- **Why**：Android 17 的 `AppWidgetManager.tryAdapterConversion()` 会在 `remote_adapter_conversion` 开启时，把旧 Intent 适配器在 `updateAppWidget` 阶段转换成 `RemoteCollectionItems`；转换由应用进程自绑定 `RemoteViewsService`，连接/取数最多等 20 秒，超时与异常路径可能提交空集合且不回退旧 RemoteViews。重启解锁后的系统繁忙期容易命中，桌面就只剩透明初始布局；打开应用后重新保存/更新时系统已空闲，才恢复。官方 Collection widgets 文档也推荐小集合直接用 `RemoteCollectionItems`，并已弃用旧 Intent 适配器与 `notifyAppWidgetViewDataChanged`。
- **Alternatives**：只加 `BOOT_COMPLETED`（仍走旧适配器转换，可能再次超时）；只改 `initialLayout`（掩盖问题、仍无内容）；继续用 `notifyAppWidgetViewDataChanged`（API 35 已弃用，Android 17 转换路径同样依赖服务绑定）；改用 Glance / 新依赖（超范围）；加轮询（费电且不解决问题）。
- **Chosen**：API 31+ 直接把单条列表项放进 RemoteViews；保留旧服务路径兼容 API 24–30；`loadWidgetDisplayText` / `buildWidgetItemViews` 共用内容三态与 px 字号换算；`BOOT_COMPLETED` 作为 OEM 时序差异的补刷，不依赖系统 `handleUserUnlocked` 的更新广播。
- **Tradeoffs**：API 31+ 每次 `updateWidgets` 会同步读一次 DataStore（仅 10k 上限的正文，非轮询）；不再调用已弃用的 `notifyAppWidgetViewDataChanged`；旧系统仍依赖服务绑定；开机补刷的到达时机由系统决定，且部分 OEM 可能需要「自启动」权限（用户已授予）；无法在 CI 复现真实重启，只能钉组装结果与 Manifest。
- **Watch out**：`buildWidgetItemViews` 是 px 字号换算的唯一实现，不能只在 provider 或 factory 的一侧保留；API 31+ 分支不能重新调用 `setRemoteAdapter(int, Intent)`；`BOOT_COMPLETED` 必须在用户解锁后才会送达本应用（非 directBootAware），不要改成 `LOCKED_BOOT_COMPLETED`；不新增权限（`RECEIVE_BOOT_COMPLETED` 已在 v7.9 声明）。
- **Source**：v8.8.1 `5019fa0` / `c263410`、`TextWidgetProvider.kt`、`TextWidgetService.kt`、`WidgetUpdateReceiver.kt`、Android 17 `AppWidgetManager.tryAdapterConversion` 与 `AppWidgetServiceImpl.handleUserUnlocked` 源码


### D9: 解锁窗口延迟补刷与未解锁保护

- **What**：新增 `WidgetRefreshJobService`（固定 id 的一次性 JobScheduler 任务），`TextWidgetProvider.onUpdate` 与 `WidgetUpdateReceiver` 在立即刷新后都排期 8 秒再刷一次；`updateWidgets` 先检查 `UserManager.isUserUnlocked`，未解锁时直接排期返回，不构造 `AppWidgetManager`；相关路径加 `TextWidgetProvider` / `WidgetUpdateReceiver` / `WidgetRefreshJob` 日志。
- **Why**：8.8.1 加了解锁补刷与直接集合项，但用户升级后仍复现。新 logcat（08:19:08–11）反复出现 `User 0 must be unlocked for widgets to be available`（`AppWidgetServiceImpl.ensureGroupStateLoadedLocked`），08:19:17 又出现 `Widget id 36 already bound to ProviderId{...moe.hellowidget/TextWidgetProvider}`。这说明解锁/桌面恢复窗口内存在系统级时序：立即刷新可能落在用户未解锁或桌面宿主尚未恢复时。立即刷新失败后没有第二层重试，打开应用保存才再次触发。日志没有给出 PID 到本应用的映射，也没有应用侧日志（8.8.1 未打点），因此这是对 8.8.1 行为的直接补强，而不是把 8.8.1 的旧适配器分析当成全部。
- **Alternatives**：继续只靠 `BOOT_COMPLETED` 立即刷新（窗口仍可能未过完）；改成周期轮询（费电，违背无常驻）；给 receiver 加 `directBootAware` 并读 `LOCKED_BOOT_COMPLETED`（credential 数据不可读，且可能读到错误空态）；只加日志（不修复）。
- **Chosen**：一次性固定 id JobScheduler（约 8 秒），两个入口都排期、重复排期替换同一任务；`updateWidgets` 未解锁时跳过并排期；立即刷新异常捕获并打日志；保留 8.8.1 的直接集合项与 `BOOT_COMPLETED` 接收器。
- **Tradeoffs**：开机会多一次一次性 DataStore 读取与 RemoteViews 更新；JobScheduler 在部分 OEM 上可能延迟；没有把立即刷新改成异步协程，避免引入跨进程/协程生命周期问题。
- **Watch out**：`WidgetRefreshJobService` 不能带网络约束、不能设周期、不能 `setPersisted(true)`（否则引入开机持久化任务语义）；`updateWidgets` 必须在 `AppWidgetManager.getInstance` 之前检查 `isUserUnlocked`；日志不能打印正文或口令；新增文件要在 `MODULES.md` 的 `app/widget` 路径里。
- **Source**：v8.8.2 `2880f7c` / `6c51c86`、`WidgetRefreshJobService.kt`、`TextWidgetProvider.kt`、`WidgetUpdateReceiver.kt`、用户提供的 Android 17 / HyperOS 4 logcat


### D10: 刷新移出主线程（IO + goAsync + 异步 JobService）

- **What**：`loadWidgetDisplayText` 改为 `suspend`；`TextWidgetProvider.updateWidgets` 改为 `suspend` 并在 `Dispatchers.IO` + `refreshMutex` 中读盘与更新；新增返回 `Job` 的 `updateWidgetsAsync`（独立 IO 协程、内部捕获异常）。`TextWidgetProvider.onUpdate` 与 `WidgetUpdateReceiver.onReceive` 用 `goAsync()` 保活广播，等异步刷新完成后 `finish()`；`WidgetRefreshJobService.onStartJob` 异步执行并返回 `true`，完成且未被停止时 `jobFinished`，`onStopJob` 取消协程并返回 `false`（不再调用 `jobFinished`）；`MainActivity.saveContent` 在 IO 续体里启动刷新，`SettingsActivity.persist` 使用异步入口。`buildWidgetViews` 在 API 31+ 要求调用方传入 `content`，删除同步读盘 fallback。新增 Robolectric 断言：读盘线程不是调用线程。
- **Why**：v8.8.1 把 API 31+ 改成直接集合项后，`updateWidgets` 在调用线程 `runBlocking { ContentStore.readResult() }`。调用点 `MainActivity.saveContent`（保存后的主线程）、`BroadcastReceiver.onReceive`（`WidgetUpdateReceiver`）与 `JobService.onStartJob`（`WidgetRefreshJobService`）全在主线程；正文上限 10k 字符通常只有几毫秒，但开机解锁的 IO 繁忙期（正是 v8.8.2 要修的场景）冷读可能变慢，广播还有约 10 秒时限。用户明确要求改用 `goAsync()` + 协程。官方文档也要求 `JobService` 的执行逻辑移出主线程；`goAsync()` 官方语义是允许把 IO 移出主线程、但约 10 秒广播时限不变（`kb://android/develop/background-work/background-tasks/broadcasts/index`、AOSP `BroadcastReceiver.java`、Android `JobService` 参考页）。
- **Alternatives**：只在 `MainActivity` 用 `lifecycleScope + withContext(IO)`（广播与 JobService 仍可能在主线程读盘，且页面销毁会取消刷新）；只把读盘搬到 IO 但保留同步等待（接收器仍需阻塞到读完，JobService 仍阻塞主线程）；只保留 `runBlocking(Dispatchers.IO)` 并把调用方包进线程（广播保活与 JobService 完成语义都没解决）。
- **Chosen**：全路径异步 + 广播 `goAsync()`；刷新用 `Mutex` 串行化；`updateWidgetsAsync` 内部捕获异常，调用方用返回的 `Job` 决定 `finish` / `jobFinished`；API 31+ 的 `buildWidgetViews` 不再自行读盘。
- **SUPERSEDES**：D8 / D9 中「API 31+ 同步读盘」「不要改成异步协程」的局部决策；直接集合项、延迟补刷与未解锁保护本身保持不变。
- **Tradeoffs**：异步刷新可能比同步晚几毫秒落到桌面，但保存/广播回调不再等待读盘；`goAsync()` 不延长广播约 10 秒上限（极端慢 IO 仍可能超时，延迟任务继续作为兜底）；每个异步入口创建独立 `CoroutineScope(Dispatchers.IO)`，无新依赖/权限；API 24–30 的 `RemoteViewsFactory` 仍在 binder 线程 `runBlocking` 读盘。
- **Watch out**：不能在 `onUpdate` / `onReceive` 里再次同步调用 `updateWidgets`；调用 `PendingResult.finish()` 必须恰好一次；`WidgetRefreshJobService.onStopJob` 被系统调用后不能再调用 `jobFinished`（官方语义）；`buildWidgetViews` 的 API 31+ 分支不得恢复 `content == null` 的同步读盘 fallback；不要去掉 `refreshMutex`，否则两次快速保存可能让旧内容后写。
- **Source**：v8.8.3 用户代码审查、`TextWidgetProvider.kt`、`TextWidgetService.kt`、`WidgetUpdateReceiver.kt`、`WidgetRefreshJobService.kt`、`MainActivity.kt`、`SettingsActivity.kt`、`WidgetBehaviourTest.kt`、`kb://android/develop/background-work/background-tasks/broadcasts/index`


### D11: 退出前等待刷新提交

- **What**：`MainActivity.saveContent` 在 IO 续体 await `updateWidgets`，提交后才回主线程 `onDone`（返回键 `finish()`、跳设置页 `startActivity()`）；`SettingsActivity` 仍异步；`updateWidgetsAsync` KDoc 禁止用于退出前刷新；新增 `小组件更新已提交` 日志与 `backExit_waitsForWidgetRefresh_beforeFinish` 回归。
- **Why**：v8.8.3 fire-and-forget 先回主线程，`finish()` 可能早于刷新提交；cached 进程可被系统随时冻结/回收（官方《Processes and app lifecycle》），更新丢失后只能等下次退出；v8.8.2 在 `onDone` 前完成刷新，此前无此症状。
- **Alternatives**：继续 fire-and-forget；退出时 `runBlocking`；每次保存排延迟 Job（增加唤醒，且不能替代立即刷新）；前台服务。
- **Chosen**：退出路径 await，失败不阻塞；设置页保留异步。
- **SUPERSEDES**：D10 中 `MainActivity` 异步启动刷新的部分。
- **Tradeoffs**：退出多等一次刷新提交（通常几毫秒）；Home / 最近任务仍可能在提交前冻结（未加 Job 兜底）；设置页变更仍异步。
- **Watch out**：不要换回 `updateWidgetsAsync`；不要在 `withContext(Main)` 内 await；异常必须捕获后继续 `onDone`。
- **Source**：v8.8.4 用户反馈、`kb://android/guide/components/activities/process-lifecycle`、`MainActivity.kt`、`TextWidgetProvider.kt`、`WidgetBehaviourTest.kt`


### D12: 保存/设置后排 8 秒延迟兜底刷新

- **What**：`MainActivity.saveContent` 通过闸门后、写盘协程启动前排一次 `WidgetRefreshJobService.schedule`；`SettingsActivity.persist` 同样排一次。立即刷新仍保留（保存 await、设置异步），8 秒后系统再刷新一次；`JOB_ID` 改为 `@VisibleForTesting internal`；`WidgetBehaviourTest` 补断言退出后存在 pending job。`保存完成` 日志增加 `seq/len/hash`，`刷新小组件` 增加 `contentLen/contentHash`（不打印正文）。
- **Why**：用户 8.8.4 日志显示 18:49:23/27 刷新已提交，`AppWidgetServiceImpl` 记录 4 个 widget update，但桌面未显示；8.8.3 同样。8.8.4 的 await 只保证提交，不保证宿主应用；package-replaced 的 8 秒 Job 已在编辑前跑完。用户日志中 18:49:25.657 `WidgetRefreshJob` 证明该 OEM 会执行兜底 Job。
- **Alternatives**：只发一次立即刷新；改成主线程同步读盘；只加日志；周期轮询/常驻服务。
- **Chosen**：保存/设置后固定 id 一次性 8 秒 Job 兜底；重复排期替换；立即刷新不变。
- **Tradeoffs**：每次保存/设置变更多一次约 8 秒后的相同刷新；若 OEM 推迟 JobScheduler 则更晚；当前设备日志显示 Job 约 8.25 秒执行。
- **Watch out**：`WidgetRefreshJobService` 内部调用 `updateWidgets` 不能再排期（否则每 8 秒自循环）；保存路径不能因为排了 Job 就删掉 await；hash 只用于日志，不打印正文。
- **Source**：v8.8.5 用户日志（18:49:23/27 提交、`AppWidgetServiceImpl`、18:49:25.657 `WidgetRefreshJob`）、`MainActivity.kt`、`SettingsActivity.kt`、`WidgetRefreshJobService.kt`、`TextWidgetProvider.kt`、`WidgetBehaviourTest.kt`
