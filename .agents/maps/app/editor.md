# app/editor Map

> 静态现状快照，不是决策历史。决策见 `.agents/decisions/app/editor.md`。
> Verified: 2026-12-05
> Maintained: 2026-12-17（未全量复核：保存后加 8 秒兜底刷新，v8.8.5）

## 职责

编辑页（应用唯一 launcher 界面）的 UI 与生命周期编排：单页 `EditText` + 固定顶栏；进入后先把光标放到第一行行首、主动请求弹出输入法；正文由 `ContentStore` 异步读入后才解禁编辑。它不做「编辑时自动保存」，保存绑定在**离开时机**上（返回键、失焦、Home/多任务、onStop、旋转、深色模式切换）：写盘 → 排系统重试 → 起同步 → 刷新小组件 → 按结果决定是否关窗。顶栏四个常驻入口（设置 / WebDAV 同步 / 立即上传 / 撤回）也在这里路由。

- 负责：编辑页布局与顶栏；系统栏/IME insets 消费；读盘后的填充与降级；保存编排与防重入；撤回历史及其菜单可用状态；编辑区配色与字号应用；首次启动通知权限说明。
- 不负责：正文序列化 / CRC / 损坏备份（`ContentStore`，见 `app/storage`）；上传协议、单飞合并、重试任务（`sync/`）；小组件渲染（`app/widget`）；设置页与关于页 UI（`app/settings`）；字符串 / 主题 / 尺寸资源定义（`app/shell`）。编辑页只**读**这些模块的状态，不反向被它们调用。

## 关键类型

- **`MainActivity`**（`app/src/main/java/moe/hellowidget/MainActivity.kt`）：编辑页全部编排。关键状态：`loadCompleted`、`contentLoaded`、`loadFailed`、`editorTouched`、`postCreateDone`、`undoListenerAttached`、`freshEntry`、`savedOnLeave`、`exitingByBack`、`openingSettings`、`notificationPromptActive`、`awaitingNotificationPermission`、`nightSwitchSaving`、`lastNightMode`、`imeRequestCount`（测试可见）。关键方法：`onContentLoaded`、`onContentLoadFailed`、`installLoadedContent`、`saveContent`、`shouldPersist`、`shouldSaveOnLeave`、`installBackHandler`、`handleNightModeSwitch`、`applyEditorAppearance`、`applyTopBarColors`、`applySystemBarInsets`、`requestImeShow`、`undoLastEdit`、`uploadToCloudNow`。`SaveReason` 枚举（BACK / LEAVE_FOCUS / LEAVE_HINT / STOP / SETTINGS / NIGHT_MODE / MANUAL / OTHER）只用于日志与诊断。
- **`EditorSettings`**（object）：`hello_prefs` 中浅色 / 深色两套编辑器背景与文字色（`KEY_LIGHT_BG` / `KEY_LIGHT_TEXT` / `KEY_DARK_BG` / `KEY_DARK_TEXT`，默认白底黑字 / 黑底白字），`bg(context, nightMode)` 与 `textColor(context, nightMode)` 按当前模式取一组；`Color.TRANSPARENT` 表示「无背景」（跟随窗口底色）。与小组件颜色相互独立。
- **`UndoHistory`**（internal class，实现 `TextWatcher`）：逐次文本变更的**差分**历史，不存整份快照。`starts` / `insertedLengths` 两个 `IntArray`（×2 扩容，初始 128）+ `removedTexts`（`ArrayList<String>`，插入类编辑共享空串）；`depth` 即可撤回步数。`canUndo`、`size`、`undo(editable): Int?`（返回撤回落点，无历史返回 null）。`applying` 排除撤回自身产生的变更；`beforeTextChanged` 缓存 `pendingRemoved`，`onTextChanged` 入栈并跳过 `before == 0 && count == 0`。
- **`UndoHistoryViewModel`**（ViewModel）：唯一职责是让 `UndoHistory` 活过配置变更（旋转 / 深色模式重建 / 字体缩放），`history` 是唯一成员。只在主线程使用，历史不落盘。
- **`ActivityMainBinding` / `activity_main.xml`**：根 `LinearLayout` 恰好三个子视图——`status_bar_spacer`（`View`，高度由 insets 设置）、`toolbar`（`Toolbar`，高度固定）、`editor_scroll`（`ScrollView`，`layout_weight=1`，内含 `editor`）。`editor` 是 `EditText`：多行、`background=@null`、`padding=16dp`、`gravity=start|top`、`importantForAutofill=no`、`isScrollContainer=false`；底部不再有任何按钮。

## 入口

- **Activity 启动**：`MainActivity` 为 launcher（`exported="true"` + MAIN/LAUNCHER intent-filter），Manifest 声明 `configChanges="uiMode"` 与 `windowSoftInputMode="adjustResize"`。
- **`onCreate`**：`freshEntry = savedInstanceState == null`；`enableEdgeToEdge()`；记 `lastNightMode`；inflate `ActivityMainBinding`；`applySystemBarInsets(binding.root)`；`setSupportActionBar(binding.toolbar)`；编辑器 `isEnabled = false` 并装 `maxLengthFilter`；挂「标记输入 + 刷新撤回状态」的 `TextWatcher`；`lifecycleScope.launch { ContentStore.readResult() }` → `onContentLoaded` / `onContentLoadFailed`；`installBackHandler()`。
- **`onPostCreate`**：置 `postCreateDone`，尝试挂撤回监听器（`attachUndoListenerIfReady`）。
- **菜单**：`onCreateOptionsMenu` inflate `R.menu.main_menu`，缓存 `undoMenuItem`，`refreshUndoAction()` + `applyTopBarColors()`。4 个 item（`action_appearance` / `action_webdav` / `action_upload` / `action_undo`）都是 `showAsAction="always"`，矢量图标统一填白、运行时按编辑器文字色 tint。`onOptionsItemSelected` 路由：`SettingsActivity`、`SyncActivity.intent()`、`uploadToCloudNow()`、`undoLastEdit()`。
- **生命周期 / 系统回调**：`onWindowFocusChanged`（获焦复位 `savedOnLeave`；失焦按 `shouldSaveOnLeave` 保存）、`onUserLeaveHint`、`onStop`（兜底保存）、`onResume`（复位 `openingSettings` / `savedOnLeave`，按需清 `notificationPromptActive`，`applyEditorAppearance`）、`onConfigurationChanged`（深色模式）。
- **返回键**：`installBackHandler` 注册的 `OnBackPressedCallback`，`exitingByBack` 防重入。
- **insets 回调**：根布局上的 `ViewCompat.setOnApplyWindowInsetsListener`。
- **权限回调**：`registerForActivityResult(RequestPermission())` 的 lambda（`notificationPermission`），配合 `maybeAskNotificationPermission` / `showNotificationSettingsDialog` / `restoreEditorAfterPermissionPrompt`。

## 数据流 / 生命周期

1. 启动：`onCreate` 先禁用编辑器（防止「用户已输入但磁盘旧内容未读入」），在 `Dispatchers.IO` 异步调 `ContentStore.readResult()`。
2. 读成功（`ContentRead.Success`）：`onContentLoaded` 置 `loadCompleted = true`、`loadFailed = false`；若 `editorTouched` 为 false 则 `installLoadedContent(savedText)`——临时摘掉 InputFilter 后 `setText`，`finally` 装回，保证超限历史内容一字不丢。
3. 置 `contentLoaded = true` → `attachUndoListenerIfReady()`（需 `postCreateDone && contentLoaded`，每个 Activity 只挂一次）→ `editor.isEnabled = true` → `requestFocus()` → 仅 `freshEntry` 时 `setSelection(0)`（必须在聚焦之后，否则被框架的「获焦移光标到文末」覆盖）→ `requestImeShow()`。
4. 收尾副作用：`ContentStore.takeCorruptionNotice()` 有值时提示一次（带备份文件名）；记 `SyncDiagnostics.logSnapshot` 与 `SyncSettings.launchNote` 日志；`maybeAskNotificationPermission()`。**此处不发任何同步请求。**
5. 读失败（`ContentRead.Failed`）：`onContentLoadFailed` 置 `loadFailed = true`、`loadCompleted = false`，编辑器保持禁用并 `setText("")`，提示 `editor_load_failed`。
6. 编辑：`maxLengthFilter` 实时约束（净增长超过 `MAX_CONTENT_CHARS = 10_000` 时截断并 `notifyTooLong()`，2 秒限流；纯删除永远放行且不提示）；第二个 `TextWatcher.onTextChanged` 置 `editorTouched = true`，`afterTextChanged` 调 `refreshUndoAction()`；`UndoHistory` 作为 watcher 记录每一步差分。
7. 保存触发点统一进 `saveContent(notifyFailure, syncTrigger, reason, onDone)`：返回键（BACK）、失焦（LEAVE_FOCUS）、`onUserLeaveHint`（LEAVE_HINT）、`onStop`（STOP）、打开设置/同步页（SETTINGS）、深色模式（NIGHT_MODE）、立即上传（MANUAL）。
8. `saveContent` 两道闸门：`loadFailed` → 拒绝；`!loadCompleted && !editorTouched` → 拒绝（「立即上传」不过 `shouldPersist`，靠这里兜住）。通过后取 `binding.editor.text.toString()`，在**主线程**调 `ContentStore.nextSaveSequence()` 取号。
9. `ContentStore.saveScope`（应用级 IO 作用域，不随 Activity 销毁）里：`ContentStore.write(text, sequence)` → 成功且有 trigger 时先 `SyncRetry.schedule(appContext)`，**再**立刻 `SyncLauncher.request(appContext, trigger)`（留在 IO 续体内，不跨主线程，以免花掉「可见 → 后台」启动前台服务的豁免窗口）→ 打一行 `保存完成` 日志（含 reason / 写盘 / trigger / 是否已启动同步）。
10. 刷小组件：`saveContent` 通过前置闸门后先排 `WidgetRefreshJobService.schedule(appContext)`（8 秒后一次性兜底，系统持有；立即刷新成功时只是再提交一次相同内容）；在 IO 续体里 **`await TextWidgetProvider.updateWidgets(appContext)`**（suspend，读盘与更新在 IO；捕获异常但不阻塞写入结果）；刷新提交后才回主线程：写失败则 `savedOnLeave = false`（允许后续离开时机重试）；`notifyFailure && !ok` 且 Activity 仍为 STARTED 时 Toast `save_failed`（保存期间按 Home 后不往后台补弹）；最后 `onDone(ok)`。**不要改回 fire-and-forget**：返回键 `finish()` 若早于刷新提交，进程进入 cached 后可能被冻结/回收，桌面刷新会丢到下次退出（v8.8.4）。保存日志追加 `seq / len / hash`，用与刷新日志的 `contentHash` 对齐（v8.8.5）。
11. 上传语义：除 MANUAL 外所有保存都传 `SyncTrigger.CLOSE_EDITOR`（含跳设置页、旋转这类静默保存）；MANUAL 只给「立即上传」。是否真的发请求由同步层按内容哈希决定。
12. 「立即上传」：`SyncLauncher.isReady` 为 false 时 Toast `sync_upload_not_ready` 并直接返回（一次请求都不发）；为 true 时走 `saveContent(notifyFailure = true, syncTrigger = MANUAL, reason = MANUAL)`，因此同样受第 8 步两道闸门约束。
13. 首次启动的通知权限（`maybeAskNotificationPermission`）：只在 `freshEntry` 且从未标记过时走一次，先 `markAsked`；通知已可用则直接返回；否则显示说明框 →「开启通知」在 API 33+ 未授权时 `launch(POST_NOTIFICATIONS)`，否则 `openNotificationSettings`；被永久拒绝时再给一个「去设置」框并保持抑制到 `onResume`。说明框显示期间抑制「失焦即保存」。
14. 结束：返回键 `onDone(true)` → `finish()`；`false` 则留在编辑页并复位 `exitingByBack`。`shouldPersist()` 为 false（尚未读到内容且没输入过）时返回键直接 `finish()`，不保存也不触发上传。
15. 撤回：`undoLastEdit` 在编辑器禁用时直接返回；否则 `undoHistory.undo(text)` 反套最近一步差分，`setSelection(caret)` 并 `refreshUndoAction()`。撤回本身不写盘，落盘发生在下一次保存。
16. 配置变更（旋转）：`configChanges` 只含 `uiMode`，旋转走系统重建；文本由框架在 `restoreInstanceState` 恢复；`onStop` 因 `isChangingConfigurations` 走静默保存（`notifyFailure = false`）但仍触发 `CLOSE_EDITOR` 上传；重建后 `freshEntry = false` 不重置光标，`UndoHistoryViewModel` 保留历史。
17. 深色模式：`onConfigurationChanged` 与 `lastNightMode` 比较 → 先 `applyEditorAppearance()`（避免「切一半」的一帧）→ `handleNightModeSwitch()`：置 `nightSwitchSaving`、`savedOnLeave = true` 防止重建期 `onStop` 重复保存，`saveContent(NIGHT_MODE)` 成功才 `recreate()`，失败留在当前界面；`shouldPersist()` 为 false 时直接 `recreate()`。
18. 进程恢复 / 被杀：历史随 `UndoHistoryViewModel` 消失；新进程从磁盘读到的就是最后一次保存的内容，撤回下界随之变成该内容。

## 依赖

- `MainActivity` → `ContentStore`（`readResult` / `write` / `nextSaveSequence` / `saveScope` / `takeCorruptionNotice`）：单向，编辑页不接触 DataStore、CRC 细节。
- `MainActivity` → `sync.SyncLauncher.isReady` / `request`、`sync.SyncTrigger`、`sync.SyncRetry.schedule`、`sync.SyncSettings.launchNote`、`sync.SyncDiagnostics`：只负责「发起一次」与「记一行诊断」，决策在同步层。
- `MainActivity` → `EditorSettings`（读配色与字号）、`NotificationPermissionPrompt`、`TextWidgetProvider.updateWidgets`。
- `UndoHistory` 是纯文本差分模型，只依赖 `android.text`（`Editable` / `TextWatcher`）；`UndoHistoryViewModel` 只依赖 `ViewModel`。
- 反向：`EditorSettings` 被设置页写入、编辑页读取（同进程 `hello_prefs`）；`WidgetSettings` 的字号只服务小组件，编辑页不再读取。
- 资源：`activity_main.xml`、`res/menu/main_menu.xml`、`@dimen/top_bar_height`（56dp）、`@color/top_bar_default`（浅色白 / 深色黑，仅首帧兜底）、`values*/strings.xml` 的 `editor_*`（hint / 上限 / 读失败等）/ `save_failed` / `content_corrupted_rebuilt` / `sync_upload_not_ready` 等；布局里的 `textSize="16sp"` 也只是首帧兜底。

## 不变量与坑

- **读盘失败一律不保存**：`shouldPersist()` 与 `saveContent()` 双重拦截，编辑器保持禁用——宁可本次不能编辑，也不用空内容覆盖磁盘上唯一那份内容。
- **加载未完成且用户没输入过，一律不保存**；用户已输入（`editorTouched`）则一定保存，因为「加载完成前禁用编辑器」保证此时文本完整。
- **超限只删不加**：`MAX_CONTENT_CHARS = 10_000` 是输入层约束（`InputFilter`）；磁盘上的历史超限内容完整加载，用户只能删到上限以下。
- **编辑器只装一个 InputFilter**：创建时 `filters = arrayOf(maxLengthFilter)`；载入超限内容时临时清空、`finally` 装回，测试断言 `editor.filters.single()`。
- **撤回次数无上限**，终点精确等于「刚打开（或系统重建恢复）时的内容」；撤回自身不得进历史（`applying`）。
- **`refreshUndoAction` 是撤回项可用性的唯一写点**：菜单装载、`afterTextChanged`、撤回之后各调一次，判据是 `undoHistory.canUndo`。
- **保存序号在主线程取**：`ContentStore.write` 的 `writeMutex + lastAppliedSeq` 保证磁盘上只留序号最大的快照；内容没变时跳过写盘，但仍触发同步请求。
- **写盘不绑 Activity 生命周期**：`saveContent` 只在 `ContentStore.saveScope`（应用级 IO 作用域）里写盘；不要改到 `lifecycleScope`，否则退出瞬间 Activity 被销毁会丢写盘。
- **顶栏高度恒定**：`@dimen/top_bar_height`（56dp），顶部 `systemBars() ∪ displayCutout()` 的 top 只加高 `status_bar_spacer`，绝不进 Toolbar 的 padding——否则 AppCompat 的 `onLayout` 会把标题贴底裁成一条缝。
- **占位条高度幂等**：`applyStatusBarStrip` 只在高度变化时写 `layoutParams`；键盘/旋转会反复分发 insets，逐次写会白掉一帧。
- **顶栏与编辑区同色**：底色取当前模式的 `EditorSettings.bg`，透明时改取 `android.R.attr.colorBackground`；标题色与 4 个图标 tint 取 `EditorSettings.textColor`；状态栏图标明暗由底色亮度决定（`isAppearanceLightStatusBars`），不跟主题走——「无背景 + 自定义深色配色」时二者可能不一致。
- **标题不在布局里**：Toolbar 标题由 AppCompat 的 `setWindowTitle` 从 Activity 的 `android:label` 写入，`activity_main.xml` 里没有标题文本。
- **字号与配色每次回前台重设**：`applyEditorAppearance` 用 `EditorSettings.fontSp` 以 sp 设字号（跟随系统字体缩放），同时设文字色、`editor_scroll` 背景（alpha=0 时透出窗口底色；半透明时直接铺 ARGB）、hint 色（文字色 + alpha 128）。
- **编辑器字号与小组件字号独立（v8.8.0）**：编辑器新键缺失时会回退到旧共享值，保证升级平滑；不要改回直接读 `WidgetSettings.fontSp`。
- **insets 只消费一次**：根布局监听器最后返回 `WindowInsetsCompat.CONSUMED`，子 View 不再收到 insets；新控件需要 insets 必须在这里一并处理。
- **IME**：根布局底部 padding 取 `max(bars.bottom, ime.bottom)`；键盘可见且编辑器已启用但无焦点时，`keepEditorFocusedWhileImeVisible` 把焦点拉回；`requestImeShow` 用 `WindowInsetsControllerCompat.show(ime())` 而非 `showSoftInput`，且只在「解禁 + 聚焦」之后调用。
- **保存失败不关窗、不重建、不进设置页**：返回键失败留在编辑页并复位 `exitingByBack`；深色模式保存失败取消 `recreate()`；打开设置/同步页先 `saveContent`，失败时复位 `savedOnLeave` / `openingSettings` 并留在编辑页。
- **保存成功没有提示**：只有写失败（`save_failed`）、读失败、超限、损坏这几类才弹 Toast；写失败提示只在 Activity 仍 STARTED 时弹，避免后台补弹。
- **打开应用只读盘**：`onContentLoaded` 里没有同步 / 哈希检测调用。
- **重入与去重**：`exitingByBack` 防返回键重入；`savedOnLeave` 让失焦与 `onStop` 只保存一次；`openingSettings` / `isChangingConfigurations` 区分应用内跳转与配置变更；权限弹窗期间（`notificationPromptActive` / `awaitingNotificationPermission`）抑制失焦保存，避免「打开即写盘 + 上传」。
- **`SyncRetry.schedule` 必须排在 `SyncLauncher.request` 之前**：先让系统记住「还欠一次上传」，再尝试启动。

## 已知问题 / 待验证

- 注释已修正：`MainActivityUndoRecreateRaceTest` 的 KDoc 现指向 `attachUndoListenerIfReady` 与 `postCreateDone` / `contentLoaded`；`editorTouched` 的 KDoc 现写明「文本发生过变更」，不再声称只代表用户手动输入。
- 待验证：设置页的编辑器字号选中 10sp / 34sp 后回到编辑页，实际字号是否与选择一致（JVM 已锁 `setTextSize`，像素观感仍需真机）。
- 待验证：输入法是否真的在屏幕上展开。验法：`MainActivityEntryInstrumentedTest` 在模拟器上读 `WindowInsetsCompat.Type.ime()` 可见性；JVM 侧只有 `imeRequestCount`（请求次数与时序）。真机效果仍需用户验收。
- 待验证：顶栏标题与 4 个图标是否真的画进像素。验法：同一仪器化用例把 Toolbar 画进 Bitmap 数对比像素；`MainActivityTopBarTest` 只覆盖颜色来源与菜单路由。
- 边界（KDoc 明写）：撤回历史不持久化，进程被回收后撤回下界变成磁盘上的当前内容。
