# app/storage Map

> 静态现状快照，不是决策历史。决策见 `.agents/decisions/app/storage.md`。
> Verified: 2026-12-05
> Maintained: 2026-12-06（仅更新 prefs 入口，未全量复核）

## 职责

- **正文唯一真源**：`ContentStore` 用 Jetpack DataStore 原子写盘，文件是 `filesDir/user_content.dat`，格式为 `[UTF-8 正文][4 字节大端 CRC32]`。
- **读取状态显式化**：`ContentRead` 把「读到内容（空便签也算）」与「读失败」分开，禁止把失败降级成空串。
- **写入顺序与省写**：`writeMutex` + 单调保存序号保证旧快照不会覆盖新快照；内容未变时跳过落盘。
- **完整性恢复**：CRC 校验失败时先把文件复制成 `corrupt_<时间戳>.dat`（最多保留 3 份），再以空内容重建，并在 `hello_prefs` 留下「下次打开应用告知用户」的标记。
- **旧数据迁移**：`PrefsContentMigration` 把历史 `saved_text`（SharedPreferences）搬进 DataStore 并清掉该键。
- **离机边界**：`allowBackup="true"` + `backup_rules.xml`（API ≤30）/ `data_extraction_rules.xml`（API 31+）显式 include `file` 与 `sharedpref` 两个域。

## 关键类型

- `ContentStore`（`object`，进程内单例）：`init(context)`、`readResult()`、`write(text, sequence)`、`nextSaveSequence()`、`takeCorruptionNotice(context)`、`saveScope`；`@VisibleForTesting` 的 `read()`、`readOverride`、`writeOverride`、`diskWriteCount`、`recordCorruptionNotice`。
- `ContentRead`（`sealed interface`）：三态语义 = `Success("")` 空便签 / `Success(text)` 有内容 / `Failed(cause)` 读失败。
- `ContentSerializer`（`object : Serializer<String>`）：`defaultValue = ""`；`writeTo` 写正文后追加大端 CRC32；`readFrom` 空流返回空串、长度 < 4 字节或 CRC 不匹配抛 `CorruptionException`；解码用 `String(bytes, 0, payloadLength, UTF_8)` 避免多一份 payload 副本。
- 损坏处理器：`ReplaceFileCorruptionHandler` 的内联 lambda，依次执行备份、修剪、记录标记、返回 `defaultValue`。
- `PrefsContentMigration`（`private class : DataMigration<String>`）：`shouldMigrate` = DataStore 当前值为空且 prefs 的 `saved_text` 非空；`migrate` 取 prefs 值；`cleanUp` 删除 `saved_text`。
- prefs 键：`content_corruption_file`（现场文件名，可能为 `""`）、`content_corruption_at`（毫秒时间戳）；旧正文键 `saved_text`。
- 常量：`FILE_NAME = "user_content.dat"`、`CORRUPT_PREFIX = "corrupt_"`、`MAX_CORRUPT_BACKUPS = 3`。

## 入口

- 初始化：`HelloWidgetApp.onCreate` 先 `AppCompatDelegate.setDefaultNightMode(MODE_NIGHT_FOLLOW_SYSTEM)`，再 `ContentStore.init(this)`；`init` 以 `::store.isInitialized` 守卫，重复调用直接返回。
- 读正文：
  - `MainActivity.onCreate` 的 `lifecycleScope` 协程里 `withContext(Dispatchers.IO) { ContentStore.readResult() }`，结果分派到 `onContentLoaded` / `onContentLoadFailed`。
  - `TextWidgetService.TextWidgetFactory.reload()` 在 `onCreate` / `onDataSetChanged` 中用 `runBlocking` 读取，只取 `Success.text` 或 `Failed` 两种展示文案。
  - `SyncManager.contentReader` 默认值是 `ContentStore.readResult()`，`Failed` 会被转成 `WebDavException`（读失败时一个 `PUT` 都不发）。
- 写正文：`MainActivity.saveContent` 是唯一生产写入点（返回键、失焦、`onStop`、深色模式切换、顶部「立即上传」都汇到这里）。
- 损坏告知：`onContentLoaded` 成功读盘后调用 `takeCorruptionNotice`，取到文件名时 toast `content_corrupted_rebuilt`。
- 备份入口：Manifest 的 `android:allowBackup` / `android:fullBackupContent` / `android:dataExtractionRules`，无自定义 `BackupAgent`，应用内也没有导出/恢复界面。

## 数据流 / 生命周期

- **打开应用只读盘**：不联网、不检测远端；读成功才解禁编辑器、装内容、聚焦、按需提示损坏。
- **读失败即锁写**：`onContentLoadFailed` 置 `loadFailed = true`、`loadCompleted = false`、清空并保持编辑器 `disabled`、toast `editor_load_failed`。`saveContent` 第一道闸门就检查 `loadFailed` 并拒绝写盘（含不经过 `shouldPersist` 的「立即上传」），第二道闸门是 `!loadCompleted && !editorTouched`（读盘未完成时的空编辑器）。
- **保存链路**：主线程 `nextSaveSequence()` 取号 → `saveScope.launch { ContentStore.write(text, seq) }`。`write` 在 `writeMutex` 内：若 `seq <= lastAppliedSeq` 直接返回 `true`（已有更新快照落盘）；否则比较 `store.data.first() == text`，相同则记日志跳过 `updateData`，不同才 `updateData` 并 `diskWriteCount++`；两种情况都推进 `lastAppliedSeq`。`CancellationException` 重抛，其它异常返回 `false`（磁盘旧内容保持不变）。
- **持久化语义**：`updateData` 挂起直到临时文件 + fsync + 原子重命名完成，所以「`write` 返回 true」意味着已经落盘（或本来就不需要再写）。
- **写后副作用**：`MainActivity` 在 `ok && syncTrigger != null` 时依次 `SyncRetry.schedule`、`SyncLauncher.request`，随后回主线程刷新 `TextWidgetProvider.updateWidgets`；失败时把 `savedOnLeave` 复位以便下次离开重试，并 toast `save_failed`。
- **损坏恢复时序**：读取校验失败 → corruption handler 在重建之前复制现场文件 → `pruneCorruptBackups` 按 `lastModified` 降序只留 3 份 → `recordCorruptionNotice` 写 prefs → 返回空值重建 `user_content.dat`。
- **损坏提示时序**：标记只由下一次**成功**读盘消费；`takeCorruptionNotice` 取一次即删两个键，因此同一事件只提示一次；读失败时标记会留到下次成功读盘。
- **迁移时序**：DataStore 构造时注入 `migrations`，框架在首次访问数据时调用；`cleanUp` 只在迁移成功后删 prefs 键。

## 依赖

- `androidx.datastore` 的 `datastore-core`（1.2.1，自定义 `Serializer` + `DataStoreFactory`）。
- kotlinx.coroutines：`Mutex`、`SupervisorJob`、`Dispatchers.IO`、`flow.first`、`AtomicLong`。
- 平台：`java.io.File`、`java.util.zip.CRC32`、`SharedPreferences`（`hello_prefs`，`MODE_PRIVATE`）。
- 仓库内耦合：`Context.prefs` 扩展属性定义在 `AppPreferences`（`hello_prefs`），存储层不再依赖编辑页；`MainActivity.MAX_CONTENT_CHARS = 10_000` 是输入层的字符上限。
- 下游消费者：`MainActivity`、`TextWidgetService`、`SyncManager`、`SyncSettings`、`EditorSettings`、`WidgetSettings`、`NotificationPermissionPrompt`（后四者只读写 `hello_prefs`）。

## 不变量与坑

- **`read()` 不是生产 API**：它对 `Failed` 返回空串，正是 fail-open 行为；编辑页 / 小组件 / 同步都已改用 `readResult`，新代码不得再用 `read()`。
- **`sequence` 只在进程内单调**：`sequenceSource` 与 `lastAppliedSeq` 都是内存状态，进程重启后从 0 重新计数；跨进程不存在可比性。
- **并发顺序不靠调度器**：单靠串行调度器不成立（协程在 `data.first()` / `updateData` 挂起时会释放执行许可），顺序保证来自 `writeMutex` 内的序号比较。
- **「内容未变」也要推进序号**：否则之后一个旧序号快照可能被误判为新快照而覆盖更新的内容。
- **跳过写盘不影响「保存即上传」**：保存路径仍会触发同步，是否真的发请求由同步层按内容哈希短路。
- **`write` 返回值语义重叠**：`sequence <= lastAppliedSeq` 与「真的写了盘」都返回 `true`，调用方无法区分，只能理解为「磁盘已是这份或更新的内容」。
- **损坏备份上限 3 份**：按 `lastModified` 排序删除更旧的；文件名用 `System.currentTimeMillis()`，同一毫秒内多次损坏会互相覆盖（现状）。
- **多次损坏只留最后一次标记**：`recordCorruptionNotice` 覆盖写两个 prefs 键，用户再次打开应用前若又损坏一次，只提示最新那次。
- **备份规则粒度是「域」不是「文件」**：两份规则都用 `path="."` include 整个 `file` 域与全部 `sharedpref`，且没有任何 `exclude`，因此 `corrupt_*.dat` 现场（含用户旧文本残片）与 `hello_prefs` 里的 WebDAV 口令都会随系统备份/换机迁移离机；XML 注释里「忘了加只会漏备」的说法只对**新增域**成立，`filesDir` 下新增文件会自动被备走。
- **迁移只在 DataStore 为空时发生**：若 DataStore 已有内容而 prefs 残留 `saved_text`，`shouldMigrate` 恒为 false，旧键不会被清理（无害但会一直被备份）。
- **测试注入点是进程级全局状态**：`readOverride` / `writeOverride` / `diskWriteCount` 挂在单例上，用例必须在 `@After` 复位，否则污染后续用例。
- **测试锚点**：`ContentSerializerTest` 钉文件格式与篡改检测，`ContentStoreBehaviourTest` 钉三态读 / 内容未变跳过写盘 / 20 次并发保存顺序 / 提示只一次，`MainActivityReadFailureTest` 钉读失败锁写，`MainActivityWriteFailureTest` 钉写失败不销毁编辑页。
- **`10_000` 是输入层约束**：`InputFilter` 只挡新增输入；历史超长内容仍完整加载、只能删不能加；`corrupt_*.dat` 完全不受此限制。

## 已知问题 / 待验证

**已知问题（代码注释、测试或文档里明确记录的）：**

- **损坏后应用内不可恢复**：现场文件只保留不提供恢复入口，审计报告已把它记为待用户手动取文件的边界。
- **fsync 不覆盖父目录项**：DataStore 的原子重命名只保证文件内容，断电后目录项不保证可见；本项目未自行补目录 fsync（决策快照的「已知问题」）。
- **0 字节文件算合法空内容**：写方（`ContentSerializer`）永远会写 4 字节 CRC，但外部工具清空文件后会被读成空便签而不是损坏，刻意的现状。
- **孤立代理项有损**：UTF-8 编码把孤立 surrogate 替换为 `?`，已由 `ContentSerializerTest.unpairedSurrogate_isLossilyEncoded_documentedBehavior` 固化。
- **`hello_prefs` 未加密**：WebDAV 口令以明文 SharedPreferences 存储（并由备份规则带离设备），代码里没有 `EncryptedSharedPreferences`。

**待验证（要验什么 / 怎么验）：**

- **备份通道真的带走两样东西**：装 debug 包 → 系统备份（`bmgr` 或厂商换机通道）→ 恢复后核对 `filesDir/user_content.dat` 与 `hello_prefs` 的内容；CI 无法覆盖，需真机。
- **写盘崩溃原子性**：在保存时强杀进程（真机 `adb shell kill`），重启后确认文件仍能通过 CRC（`ContentSerializerTest` 只覆盖序列化，不覆盖 fsync/rename 时序）。
- **`DataMigration` 的精确调用时机**：确认框架是在「首次读」还是「初始化即迁移」时调用 `PrefsContentMigration`；可查官方 DataStore 文档或 `datastore-core` 字节码，本仓库无用例钉住。
- **`ContentStore.init` 的调用顺序**：现有组件都经 `HelloWidgetApp.onCreate`；若新增 `ContentProvider`、`androidx.startup` 初始化器之类早于 `Application` 的入口，`lateinit store` 会抛未初始化异常 —— 新增此类组件时须复核。
