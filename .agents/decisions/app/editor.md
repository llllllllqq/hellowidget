# app/editor Decisions

> 快照，真相源是 git 历史与 `CHANGELOG.md`。新决策追加，不改写历史。
> Last distilled: 2026-12-11 (HEAD = 83241ca, v8.8.0)

## 约束索引

- **D1** — 顶部导航栏固定 56dp，系统栏高度由独立 `status_bar_spacer` 承担，绝不把 inset 加进导航栏 padding（v7.7.1 / `0e900bb`）
- **D2** — 顶栏配色跟随当前编辑区，不再使用固定品牌紫（v8.3.0 / `ef8d52e`）
- **D3** — 撤回不设次数上限，记录紧凑化但行为不变（v7.7.0 / v8.4.0）
- **D4** — 不做自动保存；只在退出 / 返回 / 切后台 / 旋转 / 深色模式等生命周期点保存（v5.0）
- **D5** — 保存失败不关窗、不 `recreate()`，让用户能重试（v8.4.0 / `d74d2fb`）
- **D6** — 正文上限 10,000 字符；历史超长内容完整加载、只能删不能加（v8.4.0）
- **D7** — 读盘未完成且用户未输入时，拒绝任何保存（含「立即上传」）（v8.5.3 / `b22074f`）
- **D8** — 撤回监听器必须在系统恢复完成后再挂载，避免恢复文本被记成一次编辑（v8.5.2 / `8028604`）
- **D9** — 删除全部「已保存」toast，只有写盘失败才提示（v7.7.0 / `8057d10`）
- **D12** — 编辑器字号独立于小组件字号；新键缺失时回退旧共享值（v8.8.0）

## 详细

### D1: 顶部导航栏固定 56dp，系统栏由独立占位条承担

- **What**：`activity_main.xml` 用 `status_bar_spacer` 单独占系统栏高度，`top_bar_height` 固定 56dp；导航栏自身不再接收系统栏 inset 作为 `paddingTop`。
- **Why**：v7.7.0 把 `systemBars ∪ displayCutout` 的 top（真机约 53dp）当成导航栏 padding，导致 `56dp − 53dp` 只剩约 3dp，AppCompat `Toolbar.onLayout` 把标题贴底，标题被裁成约 7px 的缝、4 个按钮全部不可见。这是线上事故，必须用结构隔离而不是继续调 padding（v7.7.1）。
- **Alternatives**：继续用 `?attr/actionBarSize` + inset padding；把导航栏改成 `wrap_content`；隐藏系统栏。前两者仍让内容高度依赖 inset，第三种改变用户熟悉的系统 UI。
- **Chosen**：占位条 + 固定高度，两者互不影响。
- **Tradeoffs**：多一个 View；顶栏下方内容区高度不再随系统栏高度变化（这是刻意的）。
- **Watch out**：不要给 `about_toolbar` / `settings` 顶栏加 `paddingTop = systemBars.top`；`MainActivityTopBarTest` 与 E2E 的 Bitmap 像素断言盯着这件事。
- **Source**：v7.7.0 `8057d10`、v7.7.1 `0e900bb`、`docs/reports/V7.7.1_TOP_BAR_SQUEEZE_FIX.md`

### D2: 顶栏配色跟随编辑区

- **What**：顶栏背景 = 当前模式下编辑器背景色，标题/图标 = 编辑器文字色；浅色/深色各用各的一组，改配色立即生效。
- **Why**：用户要求「顶栏别再是紫色」；固定品牌色在自定义背景上会突兀，也让深浅色模式出现两套割裂的配色（v8.3.0）。
- **Alternatives**：保留品牌紫；用主题 `colorPrimary` 自动取色。前者被用户明确否掉，后者无法跟随用户自定义的编辑器颜色。
- **Chosen**：直接读取 `EditorSettings` 的当前背景/文字色，顶栏与编辑区同色。
- **Tradeoffs**：失去固定品牌识别色；顶栏与内容区边界更弱，需要靠间距/阴影区分。
- **Watch out**：顶栏与编辑区必须用**同一组**颜色来源，不要在 XML 里写死颜色再在代码里补一层。
- **Source**：v8.3.0 `ef8d52e`

### D3: 撤回不设次数上限，记录紧凑化

- **What**：每次文本变更记录「起点 + 长度 + 被删文本」；`UndoHistory` 存在 ViewModel 里，旋转/深色模式重建后仍可用；撤回后光标落在改动处。
- **Why**：用户明确要求「不设次数上限，直到精确回到刚打开时的内容」；旧实现每条记录一个 `Edit` 对象加两个 String，长会话内存偏高（v7.7.0、v8.4.0）。
- **Alternatives**：只保留最近 N 步；按时间窗口丢弃；持久化到磁盘。前两者违背用户要求，第三者引入新的存储与恢复语义。
- **Chosen**：无上限 + 紧凑结构（`IntArray` 存起点/长度，`ArrayList<String>` 存被删文本；插入类编辑的 removed 用 interned 空串）。
- **Tradeoffs**：内存仍随编辑量增长，只是常数从约 150 B/键降到约 16–24 B/键；极端长会话仍可能占用可观内存。
- **Watch out**：监听器挂载时机（见 D8）；`UndoHistoryTest` 锁的是行为不是内部结构；不要把 `inserted` 文本重新存回来。
- **Source**：v7.7.0 `8057d10`、v8.4.0 `d74d2fb`

### D4: 不做自动保存

- **What**：保存只发生在退出、返回、切后台、旋转、深色模式切换等生命周期点；编辑过程中不写盘。
- **Why**：用户明确不需要定期自动保存；本应用以小组件展示为主，编辑是短时行为，频繁写盘会增加 IO 与内存峰值（v8.4.0 再次确认）。
- **Alternatives**：防抖自动保存；每次按键写盘；WorkManager 周期保存。都被用户否掉或会明显增加功耗/写放大。
- **Chosen**：生命周期驱动保存；保存成功后立即触发上传（同步层自己做哈希短路）。
- **Tradeoffs**：进程被系统杀死时，未触发保存的编辑会丢失；没有「草稿恢复」。
- **Watch out**：不要以「更安全」为由偷偷加 autosave；新增保存路径必须走 `saveContent` 的同一套闸门。
- **Source**：v5.0（DataStore 引入时定下）、v8.4.0

### D5: 保存失败不关窗

- **What**：`saveContent` 的收尾回调是 `onDone(ok)`；失败时提示并留在编辑页，光标与内容都在，可再次按返回重试。深色模式切换时保存失败则不 `recreate()`。
- **Why**：旧实现先关窗/先重建，再异步写盘；写盘失败时用户已经离开，内容只留在内存里，等于静默丢失（v8.4.0 审计）。
- **Alternatives**：失败也关窗，仅 Toast；失败后弹对话框让用户选择「放弃/重试」。前者丢内容，后者打断返回手势。
- **Chosen**：失败留在原地，下一次返回/切后台自然重试。
- **Tradeoffs**：用户可能反复按返回都退不出去（如果磁盘持续不可写），但没有更好的不丢数据方案。
- **Watch out**：`onConfigurationChanged(uiMode)` 只有在保存成功后才 `recreate()`；`MainActivityWriteFailureTest` 覆盖这条。
- **Source**：v8.4.0 `d74d2fb`

### D6: 正文上限 10,000 字符，历史超长内容只删不加

- **What**：`InputFilter` 只拒绝「净增长」，纯删除永远放行；加载时临时摘掉 filter 完整 `setText`，再装回；超限只提示一次。
- **Why**：用户决定从 100,000 降到 10,000（小组件只显示几百字，小上限换内存安全）；但老版本可能已写入超长内容，不能截断（v8.4.0）。
- **Alternatives**：加载时截断到 10k；拒绝加载超长文件；弹窗强制二选一。都会造成数据丢失或把用户堵死。
- **Chosen**：完整加载 + 只能删不能加 + 一次明确提示。
- **Tradeoffs**：超长内容在删到 10k 以下之前无法继续输入；`setText` 临时摘 filter 依赖调用顺序，需要测试盯着。
- **Watch out**：不要依赖 `TextView.setText` 是否套用 `InputFilter` 的框架实现细节；`MainActivityOversizeContentTest` 是回归锚点。
- **Source**：v8.4.0 `d74d2fb`

### D7: 读盘未完成禁止保存

- **What**：`saveContent` 在「读盘未完成且用户没输入过」时直接拒绝并提示「内容还在加载，请稍候再试」。
- **Why**：v8.5.3 发现「立即上传」不经过 `shouldPersist()`，在异步读盘返回前的窗口里会把空编辑器写盘并触发一次空上传，可能覆盖本地内容。这是既有缺口，不是 v8.5.2 引入。
- **Alternatives**：只给「立即上传」加判断；在读盘完成前禁用按钮。前者漏掉其他保存路径，后者仍可能被代码路径绕过。
- **Chosen**：闸门放在 `saveContent` 最前面，覆盖所有保存入口。
- **Tradeoffs**：读盘很慢时用户点立即上传会被拒绝一次，需要再点。
- **Watch out**：读盘失败与读盘未完成是两种状态，不能合并；`MainActivitySaveGateTest` 与 v8.5.3 新增用例覆盖。
- **Source**：v8.5.3 `b22074f`

### D8: 撤回监听器在系统恢复完成后再挂载

- **What**：`UndoHistory` 的 TextWatcher 不在异步读盘收尾时立即挂，而是等系统 `restoreInstanceState` 完成后再挂。
- **Why**：系统重建时框架会 `setText` 恢复文本，这同样触发 TextWatcher；旧实现偶尔读盘先完成，恢复文本被记成一次用户编辑，`undoDepth` 期望 1 实际 2（v8.5.2）。该用例在 v7.9 日志里就偶发失败过。
- **Alternatives**：用标志位忽略第一次 `setText`（易与真实首次输入混淆）；在 `onRestoreInstanceState` 后清空历史（会丢用户真实撤回记录）。
- **Chosen**：监听器挂载时机后移，不靠猜「哪次 setText 是恢复」。
- **Tradeoffs**：读盘完成到恢复完成之间，用户输入不会被记录（窗口极短，且编辑器尚未就绪）。
- **Watch out**：`MainActivityUndoTest.undoHistory_survivesSystemRecreation` 曾间歇性红；修复要保证确定性，不能只加 `Thread.sleep`。
- **Source**：v8.5.2 `8028604`、`f3f8a4a`

### D9: 删除「已保存」toast

- **What**：保存成功不弹任何提示；只有写盘失败才提示「保存失败」，旧内容不受影响。
- **Why**：用户要求删除全部「已保存」toast（编辑器 2 处 + WebDAV 设置页 1 处）；每次退出都弹一次属于噪音（v7.7.0）。
- **Alternatives**：保留但缩短；改用 Snackbar。用户明确不要成功提示。
- **Chosen**：成功静默，失败可见。
- **Tradeoffs**：用户无法从 UI 确认「刚刚那次保存成功了」，只能通过小组件内容间接确认。
- **Watch out**：不要以「给用户反馈」为由把成功 toast 加回来；`SaveToastTest` 盯着。
- **Source**：v7.7.0 `8057d10`

### D10: 打开设置/同步页前先保存，失败留在编辑页

- **What**：顶栏「设置」「WebDAV 同步」不再先 `startActivity()` 再由 `onStop()` 静默保存；改为 `openSettingsAfterSaving()`：先 `saveContent(notifyFailure=true, reason=SETTINGS)`，成功后才打开目标页，失败则复位 `openingSettings` / `savedOnLeave` 并留在编辑页。
- **Why**：2026-12-06 审计 C-02：旧路径在 `openingSettings=true` 时让 `onStop()` 用 `notifyFailure=false` 保存，写盘失败没有任何提示，编辑页已被设置页覆盖；进程若随后被回收，未落盘内容就丢了。这与 D5「保存失败不关窗」的语义不一致。
- **Alternatives**：保持先跳转、失败后显示持久错误状态；只在设置页返回时提示；禁止在保存完成前跳转但允许 `loadFailed` 时跳转。前两者仍会让用户离开编辑页，第三者会在读失败时把用户困住。
- **Chosen**：保存成功才跳转；`shouldPersist()` 为 false（尚未读到内容且没输入过）时直接跳转，不写盘；失败时留在编辑页并复用 `save_failed` Toast。
- **Tradeoffs**：打开设置页会多等一次原子写盘（通常几十毫秒）；保存期间用户按 Home 时失败 Toast 可能在后台出现，但内容仍在编辑器里。
- **Watch out**：不要在保存回调前 `startActivity()`；失败必须复位 `openingSettings`/`savedOnLeave`，否则后续保存入口会被抑制；`SaveReason.SETTINGS` 只用于日志。
- **Source**：2026-12-06 审计 C-02、`MainActivity.openSettingsAfterSaving`、`MainActivityWriteFailureTest.settingsEntryWriteFailure_staysOnTheEditorAndShowsTheFailure`


### D11: 写盘失败提示只在页面仍 STARTED 时弹

- **What**：`MainActivity.saveContent` 的失败 Toast 增加 `lifecycle.currentState.isAtLeast(STARTED)` 判断；保存期间用户按 Home（Activity STOPPED）时不再往后台补弹，内容仍留在编辑器里。
- **Why**：2026-12-06 审计 C-02 残余：打开设置页前先保存的流程修好后，保存仍是异步的；用户可能在写盘完成前按 Home，旧实现会在后台弹一条「保存失败」，用户看不到上下文。
- **Alternatives**：完全取消失败 Toast（前台失败也失去提示）；保存前阻塞 UI（不可接受）；后台失败改发通知（超出当前范围，且通知权限可能被拒）。
- **Chosen**：仅前台弹 Toast；后台失败不额外提示，下一次前台保存会重试。
- **Tradeoffs**：用户按 Home 后不会立即知道这次写盘失败；内容仍在内存/编辑器中，回到应用后可再次保存。
- **Watch out**：不要改成 `isFinishing` 判断（STOPPED 但未 finishing 仍会弹）；不要删掉前台失败提示。
- **Source**：2026-12-06 审计 C-02 残余、`MainActivity.saveContent`、`MainActivityWriteFailureTest.writeFailure_afterTheAppGoesToBackground_doesNotShowABackgroundToast`


### D12: 编辑器字号独立

- **What**：`EditorSettings` 新增 `KEY_FONT_SIZE`，`fontSp()` 优先读新键；新键缺失时回退 `WidgetSettings.fontSp()`。`MainActivity.applyEditorAppearance()` 改读 `EditorSettings.fontSp`。
- **Why**：用户要求小组件字号与编辑器文字大小分开设置；旧版本两者共用一个 `widget_font_size`，升级时若直接读新默认值，老用户的编辑器字号会突然回到 14sp。
- **Alternatives**：直接读新键默认值（升级丢设置）；继续共用（违背需求）；一次性写迁移 `commit()`（在 `fontSp()` 读路径里写盘，可能触发 IO 与竞态）。
- **Chosen**：读时回退，不写盘；设置页保存时把当前值写入新键，之后独立。
- **Tradeoffs**：升级后如果用户从未打开设置页，编辑器字号会跟随小组件字号变化（仍是旧版共享语义）；打开并保存设置后彻底独立。
- **Watch out**：不要改回 `WidgetSettings.fontSp`；新键缺失的回退只用于迁移，不能变成长期双读。
- **Source**：v8.8.0 `83241ca`、`EditorSettings.kt`、`MainActivity.applyEditorAppearance`
