# sync Map

> 静态现状快照，不是决策历史。决策见 `.agents/decisions/sync.md`。
> Verified: 2026-12-05
> Maintained: 2026-12-06（仅更新目标切换语义，未全量复核）

## 职责

- 把本机正文**单向**上传到用户自己的 WebDAV 目录。
- 判定基准是「目标身份 + 两个哈希」：同一目标下只比当前内容的 `sha256Hex` 与「上次成功上传」的 `lastUploadedHash`；目标身份（`baseUrl` + `fileName`）与哈希一起持久化，目标变化会清空基线，同一内容也会向新目标上传一次。
- 变了就整份 `PUT` 成一个**新文件**；没变就一个请求都不发。
- 每次上传写新文件：`<前缀><yyyyMMdd_HHmmss_SSS><扩展名>`。
- 云端天然保留全部历史：旧文件永不覆盖、不改名、不清理。
- 保存即尝试上传；失败先在前台窗口内快速重试，再交给 JobScheduler 的一次性持久化任务补传。
- 正常情况下上传期间用前台服务承载，结束立即停止；前台启动被拒时降级为进程内协程。
- 真的上传成功与失败都有用户可见反馈（零请求空跑是静默的）。
- **明确不做**：不 `HEAD`/`PROPFIND`/`GET`/`DELETE`/`MOVE`/`COPY`，不读云端、不比对 ETag/时间/大小、不下载、不合并、无冲突处理。
- 也不做双向同步、定期/周期任务、后台常驻、多文件或目录级同步。
- 不保存任何云端元数据，只存本机事实（配置、上传哈希与目标身份、时间戳、结果/错误、访问锚点、重试预算、启动通道 token）。

## 关键类型

### UI

- `SyncActivity`：WebDAV 设置页，负责表单、状态报告块、明文警告、TOFU 指纹确认与手动触发。
- 表单控件 id：`sync_enable`、`sync_server`、`sync_file_name`、`sync_username`、`sync_password`。
- 动作按钮：`sync_save` 只落盘；`sync_now` 先 `saveFromFields()` 再 `SyncLauncher.request(MANUAL)`；`sync_trust` 确认待确认指纹；`sync_copy` 把 `sync_status` 原文写入剪贴板。
- 状态渲染：`renderStatus()` 拼接启用状态、实际写入地址与命名规则、上次结果、上次访问云端、重试队列、启动通道、`SyncDiagnostics.snapshot`，并订阅 `SyncManager.status` 显示运行/跳过。
- `sync_warning` 仅在 `SyncConfig.isCleartext` 时可见；`sync_tls_info` 显示 pending 或已信任指纹。

### 编排

- `SyncLauncher`：唯一触发入口。`isReady` = 已启用且 `SyncSettings.config` 非空；`request` 用 `ContextCompat.startForegroundService`，失败时写 `launchNote` 并降级到 `SyncManager.requestInProcess`。
- `SyncManager`：进程内唯一编排者。`Mutex` 单飞、`requestSeq`/`claimedSeq` 合并、`StateFlow<SyncStatus>` 供界面订阅；`performSync` 入口，`doSync` 分派，`uploadOnce` 做读盘→哈希→PUT，`attemptUploadWithWindowRetry` 负责窗口内重试。
- `SyncStatus`：`Idle` / `Running(trigger, startedAt)` / `Success(at, uploaded)` / `Failed(at, error, detail)` / `Skipped(reason)`；`SkipReason` 只有 `NOT_ENABLED` 与 `NOT_CONFIGURED`。
- `SyncEngine`：零 Android 依赖的纯函数集合，含 `sha256Hex`、`hasLocalChanges`、`nextUploadTimestamp`（`max(now, last+1)`）、`formatUploadTimestamp`；`SyncTrigger` 只有 `CLOSE_EDITOR` 与 `MANUAL`。
- 结果 token：`RESULT_NEVER` / `RESULT_SUCCESS` / `RESULT_FAILED`，与 `lastResult` 持久化共用。

### 配置

- `SyncConfig`：归一化后的目录地址（必以 `/` 结尾）、文件名模板、用户名、口令、TOFU 指纹；派生 `directoryUrl`、`historyFileName`、`historyFileUrl`、`historyFilePattern`、`isCleartext`、`host`。
- `SyncConfigValidator`：只接受 `http`/`https`（缺失 scheme 不自动补）、补尾部 `/`、拒绝 query/fragment、剔除 URL 里的 userinfo、校验文件名（≤128、禁 `/ \ : * ? " < > |`、拒绝恰为 `.` 或 `..`）。
- `UrlCodec.encodePathSegment`：按 UTF-8 逐字节百分号编码，只保留 RFC 3986 unreserved（空格编成 `%20` 而不是 `+`）。
- `SyncSettings`：`hello_prefs` 的全部读写。键包括 `sync_enabled`、`sync_base_url`、`sync_file_name`、`sync_username`、`sync_password`、`sync_tls_pin_sha256`、`sync_tls_pending_pin`、`sync_last_result`、`sync_last_error`、`sync_last_server_contact_at`、`sync_last_success_at`、`sync_last_uploaded_hash`、`sync_last_uploaded_ts`、`sync_last_uploaded_destination`、`sync_last_error_detail`、`sync_retry_attempts`、`sync_next_retry_at`、`sync_last_success_uploaded`、`sync_last_launch_note(_at)`。
- 口令明文存 prefs；备份规则显式 include `sharedpref`，因此口令会随系统备份/换机迁移离机。

### 传输

- `WebDavClient`：只有 `put`（强制覆盖）、`mkcol`、`close` 的阻塞接口；`WebDavError` 枚举 16 种失败分类，`WebDavError.isTransient` 决定是否值得重试。
- `isTransient` 为 true 的集合：`NETWORK`、`TIMEOUT`、`IO`、`SERVER_ERROR`、`NOT_FOUND`、`PARENT_NOT_FOUND`、`LOCKED`、`INSUFFICIENT_STORAGE`；凭据/权限/证书/不支持写入等一律不自动重试。
- `OkHttpWebDavClient`：OkHttp 5.4.0 实现。每实例一个 client、共享 `PROTOTYPE` 的连接池与 Dispatcher；连接 15s、读 30s、写 30s、整次 `callTimeout` 60s。
- HTTP 策略：`followRedirects(false)`、`followSslRedirects(false)`、只跑 HTTP/1.1、`retryOnConnectionFailure(true)`、UA 固定 `HelloWidget`。
- Basic 凭据显式按 UTF-8 编码；`close()` cancel 当前 `Call`，从根上避免半开连接长期占住同步锁。
- `MKCOL` 的 405/301 与非 `AncestorsNotFound` 的 409 视为「目录已存在」；其余状态映射为类型化错误。
- `TlsPinning`：系统 `X509TrustManager` 永远先校验；用户确认的公钥 SHA-256 指纹只是**额外**放行；两者都不满足时回调上层保存 pending 指纹，本次仍失败。

### 重试与通知

- `SyncRetry`：JobScheduler 兜底。固定 `JOB_ID`、`NETWORK_TYPE_ANY`、`setMinimumLatency(30s)`、`setBackoffCriteria(60s, EXPONENTIAL)`、`setPersisted(true)`；`MAX_ATTEMPTS = 5`。
- `schedule` 由 `MainActivity.saveContent` 与 `SyncActivity` 的「立即同步」调用；已有待执行任务时不重排，只重置预算；查不到刚排任务时用已落盘的 `nextRetryAt` 算剩余延迟，不把截止时间再推后。`cancel` 在成功后撤销并清零 `nextRetryAt`。`recordAttemptOnce` 是同一轮唯一的预算入口（暂时性失败 / 未预期异常 / 取消 / onStopJob 共用一个标志），并更新预计补传时刻。
- `runOnce` 先查 `isReady` 与预算，再用 `SyncManager.performSync(CLOSE_EDITOR)`（无窗口回调）执行；`running` 期间忽略 `cancel`，避免取消自己导致重排死循环。
- `SyncWindowRetry`：纯函数 `shouldRetry`（最多 2 次、仅暂时性错误、失败须发生在开始后 20s 内）与 `delayBeforeNext`（1s、3s）。
- `SyncNotifier`：`webdav_sync`（LOW、静音、前台服务强制通知，id `ID_PROGRESS`）与 `webdav_sync_failure`（HIGH、id `ID_FAILURE`）。
- 真正上传成功时只弹「已上传到云端」Toast（不发通知）；失败弹 Toast 并发 HIGH 通知；无 `POST_NOTIFICATIONS` 时通知静默跳过、同步照跑。
- `SyncRetryJobService`：`onStartJob` 在 IO 协程跑 `SyncRetry.runOnce` 后 `jobFinished(params, again)`；`onStopJob` 仅在预算未用完时返回 `true` 重排。

### 诊断

- `SyncDiagnostics`：只读、零网络、零落盘；`snapshot()` 输出 `bucket=… pendingJobReason=… pendingJobExpedited=… scheduled=… retryAttempts=…`。
- 版本门控：standby bucket API 28+、`pendingJobReason` API 34+、`pendingJobExpedited` API 31+，取不到返回 `null`。
- `SyncErrorText`：`WebDavError` → 双语字符串资源；`ofName` 从持久化枚举名还原历史失败原因。

## 入口

- **保存后触发**：`MainActivity.saveContent` → `ContentStore.write` 成功后先 `SyncRetry.schedule`，再 `SyncLauncher.request(trigger)`，全程在 IO 协程内、主线程跳转之前完成。
- 触发保存的路径：返回键、`onWindowFocusChanged(false)`、`onUserLeaveHint`、`onStop`、深色模式切换、设置页返回。
- **立即上传**：`MainActivity.uploadToCloudNow` 先用 `SyncLauncher.isReady` 判断，未就绪弹 `sync_upload_not_ready`；就绪则 `saveContent(..., MANUAL)`，先落盘再上传。
- **应用打开时只读**：`MainActivity` 加载时只从 `ContentStore` 显示内容，并调 `SyncDiagnostics.logSnapshot("打开应用")`；不算哈希、不检测、不启动服务、不联网。
- **SyncActivity 手动触发**：`syncNow` → `saveFromFields()` 校验并落盘 → `SyncLauncher.request(MANUAL)`；`syncSave` 只保存；`syncTrust` 确认 pending 指纹。
- **系统重试**：`SyncRetry.schedule` 排入 → 系统在有网络时拉起 `SyncRetryJobService.onStartJob` → `SyncRetry.runOnce` → `SyncManager.performSync(CLOSE_EDITOR)`。
- **前台服务启动**：`SyncLauncher.request` → `startForegroundService` → `SyncService.onStartCommand`（先 `startForeground` 再启动协程）→ `SyncManager.performSync(trigger, onWindowPhase)`。
- 前台服务启动被拒：记 `launchNote`（`fgs-refused:<异常类型>` 或 `fgs-rejected:<异常类型>`）并转 `SyncManager.requestInProcess`。

## 数据流 / 生命周期

1. 编辑器内容经 `MainActivity.saveContent` 写入 `ContentStore`（DataStore 原子写 + CRC32，按 `sequence` 保证旧快照不覆盖新快照）。
2. 写盘成功且 `syncTrigger != null`：`SyncRetry.schedule(context)` 先给系统留一份「还欠一次上传」的持久化任务。
3. 紧接着 `SyncLauncher.request` 校验 `isReady`；不满足则写 `skipped:not-ready` 并返回 false（调用方据此提示）。
4. 前台服务路径：`SyncService` 在 5 秒内 `startForeground(ID_PROGRESS, progressNotification)`，随后 `SyncManager.performSync`。
5. 服务类型：API 34+ `shortService`、API 29~33 `dataSync`、更低传 0；Manifest 中两种类型都已声明。
6. `performSync` 在**进锁前**把 `requestSeq` 加一（代表「内容此刻已在盘上」）；拿锁后非 `MANUAL` 且 `claimedSeq >= mine` 的请求直接复用 `lastResult`（合并，不重复 PUT）。
7. 领跑者认领 `requestSeq.get()` 后执行 `doSync`；`MANUAL` 永不并入，自己走一趟。
8. `doSync`：未启用 → `Skipped(NOT_ENABLED)`；配置非法 → 记失败并发通知 → `Failed(NOT_CONFIGURED)`；否则构造 `WebDavClient`（可注入测试工厂），状态置 `Running`。
9. `uploadOnce`：`ContentStore.readResult()`；`Failed` 直接抛 `WebDavError.IO`，绝不把空内容当新版本上传；成功则 UTF-8 编码并 `sha256Hex`。
10. `SyncEngine.hasLocalChanges(localHash, lastUploadedHash)` 为 false → `recordSuccess(uploaded = false)`、不更新 `lastServerContactAt`、零请求返回 `Success`。
11. 有变化 → `nextUploadTimestamp(now, lastUploadedTs)` 算毫秒时间戳（同一毫秒/时钟回拨也单调递增）→ 写 `lastServerContactAt` → `putNewFile`。
12. `putNewFile`：`PUT <baseUrl><前缀+时间戳+扩展名>`；若回 404/父目录缺失，先 `MKCOL config.directoryUrl` 再重试一次 `PUT`。
13. PUT 成功 → `recordSuccess(localHash, timestamp, uploaded = true)` → `SyncStatus.Success(uploaded = true)`；`doSync` 撤销系统重试任务、撤销失败通知、弹「已上传到云端」Toast。
14. 失败 → `classify` 成 `WebDavError`，detail 过 `sanitize(password)` 后写入日志/Toast/通知；`TLS_UNTRUSTED` 时把指纹存为 pending。
15. 失败收尾：更新 `lastServerContactAt`、`recordFailure`、弹失败 Toast、发 HIGH 失败通知、状态置 `Failed`；`finally` 里 `client.close()`。
16. 前台窗口内（`onWindowPhase != null`）：每次失败后由 `SyncWindowRetry.shouldRetry` 决定是否退避重试，重试前把通知正文改成「网络不稳，正在重试（n/2）…」，成功后恢复默认文案。
17. 窗口内没救回来才落回第 15 步；系统重试任务仍在（30s 最短延迟 + 60s 起指数退避），会接手补传。
18. 前台服务收尾：无论成功/失败/`Skipped`，`stopForeground(REMOVE)` + `stopSelf(startId)`，返回 `START_NOT_STICKY`；`onTimeout`（shortService 约 3 分钟）立即 `stopSelf`，`onDestroy` 取消协程，内容不丢、由兜底任务补。
19. 系统任务路径：`runOnce` 查 `isReady` 与 `retryAttempts < MAX_ATTEMPTS`；`shouldReschedule` 为 true、未预期异常、执行中被取消都走 `recordAttemptOnce`；`onStopJob` 在 `running` 时只读本轮结果、不重复记账，在协程未开始时才自己记一次；成功后归零预算并清预计时刻。
20. 界面反馈：`SyncActivity` 收集 `SyncManager.status`；状态行另显示 `lastSuccessAt`/`lastServerContactAt`、重试队列（含 `nextRetryAt`）或预算耗尽、启动通道 token、诊断快照；失败时追加 `lastErrorDetail`（已 sanitize、截断 500 字）。

## 依赖

- `com.squareup.okhttp3:okhttp:5.4.0`：唯一网络库，仅 `sync/` 使用；`OkHttpWebDavClient` 依赖它，`TlsPinning` 产出 `SSLSocketFactory`/`X509TrustManager`/`HostnameVerifier` 注入 OkHttp。
- `androidx.datastore:datastore-core:1.2.1`（经 `ContentStore`）：`SyncManager.contentReader` 调 `ContentStore.readResult()`；同步层不直接依赖 DataStore API。
- `SharedPreferences`（`MainActivity.prefs` → `hello_prefs`）：`SyncSettings` 唯一持久化介质；`SyncActivity`、`SyncService`、`SyncRetry` 读写它，`SyncDiagnostics` 只读。
- `kotlinx.coroutines`：`SyncManager` 的 `Mutex`/`StateFlow`/`SupervisorJob`；`SyncService` 与 `SyncRetryJobService` 各自的 IO 作用域。
- 平台 API：`NotificationManagerCompat`/`NotificationChannel`（`SyncNotifier`）、`JobScheduler`（`SyncRetry`、`SyncDiagnostics`）、`UsageStatsManager`（`SyncDiagnostics`）、`ServiceCompat.startForeground`（`SyncService`）。
- **没有 WorkManager**：`app/build.gradle.kts` 无 `androidx.work` 依赖，代码中也没有 `WorkManager`；后台兜底完全由 JobScheduler 一次性任务承担。
- 测试路径：`.github/scripts/webdav_stub_server.py` 提供标准与 `--nutstore` 两种桩；`.github/scripts/run_webdav_e2e.sh` 同时起 8080（标准）与 8081（坚果云），模拟器经 `10.0.2.2` 访问，`/__control__/*` 控制面供断言。
- 依赖方向：UI（`SyncActivity`/`MainActivity`）→ `SyncLauncher`/`SyncManager.status`；服务（`SyncService`/`SyncRetryJobService`）→ `SyncManager`/`SyncRetry`；`SyncManager` → `WebDavClient` + `SyncEngine` + `SyncSettings` + `SyncNotifier` + `SyncRetry`。
- `SyncEngine`/`SyncConfig`/`UrlCodec` 不依赖 Android，可直接 JVM 单测。

## 不变量与坑

- **无条件 PUT**：`WebDavClient.put` 与 `OkHttpWebDavClient.buildRequest` 不设任何 `If-Match`/`If-None-Match`/`If-*-Since`；每次上传是新文件，不存在条件写。
- **绝不跟随跳转**：`followRedirects(false)` + `followSslRedirects(false)`；3xx 映射成 `WebDavError.REDIRECT`，提示「请直接填写最终地址」——防止 Basic 凭据被 302 带到第三方域名。
- **TOFU 只增不减**：系统信任锚永远先校验，指纹只是额外放行；指纹不匹配时会话仍交给系统校验，绝不「信任所有证书」；新指纹只写 pending，必须用户确认。
- **绝不并发 PUT**：`SyncManager` 的 `Mutex` 覆盖整个 `doSync`，前台服务与 JobScheduler 共用同一把锁。
- **要不要发请求由「目标身份 + 内容哈希」决定**：`uploadOnce` 先比 `lastUploadedDestination`；一致时才用 `SyncEngine.hasLocalChanges` 比内容。目标变化会清空哈希与身份，因此同一内容也会向新目标发一次 PUT。「本地无改动」也走 `Success`，但 `uploaded=false` 且不更新 `lastServerContactAt`；升级前没有身份键的老数据会保守重传一次。
- **只有失败才有重试间隔**：成功（含零请求空跑）会 `SyncRetry.cancel` 并清零预算；代码中**不存在**节流闸门/最小同步间隔（30 分钟、1 分钟的闸门均已不在代码中）。重试预算 5 次是硬上限：暂时性失败、未预期异常、执行中被取消、系统在 `onStopJob` 里要求重排都计入；同一轮最多记一次。
- 唯一间隔：`SyncWindowRetry` 的 1s/3s，以及 JobScheduler 的 30s 最短延迟与 60s 起指数退避。
- **口令不入日志/界面/通知**：`SyncManager.sanitize(detail, password)` 把口令替换成 `***` 后才进日志、Toast、失败通知。
- URL 归一化会剥掉 userinfo，避免把 `https://user:pass@host/` 里的凭据写进 prefs 或显示到界面。
- **明文 http 提示必须保留**：`network_security_config.xml` 的 `cleartextTrafficPermitted="true"` 是有意配置；`SyncConfig.isCleartext` 驱动 `sync_cleartext_warning` 常驻警告；同一配置刻意 `src="user"` 信任用户 CA。
- **前台服务类型**：Manifest 声明 `dataSync|shortService`；运行时按 SDK 二选一，保证传入类型一定已声明。
- `shortService` 超时走单参数 `onTimeout` 立即 `stopSelf`（否则 ANR）；双参数重载保留兜底。
- **通知渠道职责分离**：LOW 渠道只履行前台服务强制通知、结束即撤；HIGH 渠道只在失败时创建/发送，成功时 `cancelFailure`；`ID_PROGRESS` 与 `ID_FAILURE` 独立，`stopForeground(REMOVE)` 不会误删失败通知。
- **保存即上传、打开只读盘**：自动上传只由保存语义触发；打开应用只加载内容 + 记一行诊断，零请求、零哈希。
- **合并语义**：`MANUAL` 永不并入（用户当下意图，最多多一次零请求哈希比较）；非 `MANUAL` 在领跑者开始前登记的请求复用其结果；合并粒度是「一趟」，PUT 次数由上传批次决定。
- **文件名单调**：`nextUploadTimestamp` 取 `max(now, last+1)`；格式化用的本地时间来自时间戳值而非墙上时钟，时钟回拨也不重名。
- 改时区只影响文件名排序，不影响功能（客户端从不读云端）。
- **坚果云 409**：`MKCOL` 的 409 需正文含 `AncestorsNotFound` 才算父目录缺失，否则视为目录已存在；`PUT` 的 409 统一映射 `PARENT_NOT_FOUND` 并触发一次 `MKCOL` 重试。
- **`close()` 真取消**：OkHttp 的 `close()` cancel 在途 `Call`，避免半开连接长期占住全局锁。
- **未启用/配置非法**：`doSync` 返回 `Skipped` 或 `Failed(NOT_CONFIGURED)`；`SyncRetry.schedule`/`runOnce` 都先看 `isReady`，不排无意义任务。
- `SyncRetry.schedule` 的任何异常都被吞掉并记日志，兜底功能绝不拖垮保存与上传主流程。

## 已知问题 / 待验证

- **0 字节正文被视为合法内容**：`ContentSerializerTest` 明确「空内容 = 0 字节 payload + 4 字节 CRC」，所以空便签上传时 `PUT` 的 body 是 0 字节；`OkHttpWebDavClientTest` 已钉客户端发出 `Content-Length: 0` 且不是 chunked，**服务端/中间层**对空 body 的处理仍未覆盖。
- **父目录 fsync 不在本仓库覆盖范围**：`ContentStore` 依赖 DataStore 的「临时文件 + fsync + 原子重命名」；`fsync` 是否覆盖父目录项属于 DataStore 内部实现，静态代码无法证实，**待验证**（验证方式：读 DataStore 对应版本源码或构造掉电测试）。
- **`isScheduled` 可能查不到刚排的任务**：个别系统上 `getPendingJob` 对刚排任务返回 null；`schedule` 现在按已落盘的 `nextRetryAt` 算剩余延迟，重排不再把截止时间推后 30 秒，但「查不到」本身仍是平台边界。
- **错误正文读取是尽力而为**：`OkHttpWebDavClient.errorBody` 只在有 `Content-Length` 或 `Transfer-Encoding: chunked` 时才读（上限 8 KiB），否则放弃正文；这类服务器的失败 detail 只剩状态码/原因短语。
- **窗口内快速重试只在前台路径生效**：`SyncRetryJobService` 调 `performSync` 时 `onWindowPhase = null`，系统任务路径不做窗口内重试，只依赖自身退避与 5 次预算。
- **`onStopJob` 与 `runOnce` 的极端交错**：已用单轮 `attemptRecorded` 标志避免各记一次；若系统在协程启动前叫停，由 `onStopJob` 记，`runOnce` 不会再记；反之由 `runOnce` 记。
- **厂商 ROM / 待机分桶**：`SyncDiagnostics` 记录到真机可能返回公开 SDK 之外的 `EXEMPTED(5)`；个别 OEM 上 `getPendingJobReason` 可能未实现而返回 null；系统实际何时执行 30s 延迟任务不受应用控制，**需真机验证**。
- **通知权限被拒**：同步照跑，但前台服务通知只出现在 Task Manager、失败通知不显示；`SyncActivity` 只在启用/保存时请求 `POST_NOTIFICATIONS`，没有权限时状态行仍可读。
- **版本门控**：bucket/reason/expedited 分别 API 28/34/31 起可用；`SyncService.dataSync` 分支覆盖 API 29~33，API 24~28 传类型 0。这些分支的运行时行为无法靠 JVM 单测完全覆盖，仪器化测试仅跑 API 35/36。
- **TLS 指纹变化**：用户确认过的指纹在服务器换证书后会失配，本次同步失败并写入新的 pending 指纹，需要用户再次确认；这是 TOFU 的预期行为而非缺陷。
- **验证现状**：JVM 侧覆盖 `SyncEngine`/`SyncConfig`/`SyncSettings`/`SyncRetry`/`SyncWindowRetry`/`SyncManager`（含并发合并、读盘失败零 PUT、TLS 指纹）与 `OkHttpWebDavClient`（超时、取消、跳转、错误映射）；仪器化侧覆盖单次无条件 PUT、无改动零请求、历史保留、前台服务与失败补传。真机才可验的部分（系统调度延迟、厂商 ROM 行为、通知样式）仍标为待验证。
