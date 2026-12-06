# sync Decisions

> 快照，真相源是 git 历史与 `CHANGELOG.md`。新决策追加，不改写历史。
> Last distilled: 2026-12-06 (HEAD = 8f6f25a)

## 约束索引

- **D1** — 只做 WebDAV **单向上传**：不下载、不比对、不清理远端（v7.5）
- **D2** — 每次上传写**新文件**，文件名用本地时间 `yyyyMMdd_HHmmss_SSS`，旧文件永不覆盖（v7.6 / v8.4.0）
- **D3** — 无条件 `PUT`，不带任何 `If-*` 头（v7.5）
- **D4** — 绝不跟随跳转；TOFU 指纹固定「只增不减」，系统信任锚永远先校验（v7.2）
- **D5** — 网络层用 OkHttp 5.4.0，四段超时 + `callTimeout(60s)`；同一时刻绝不并发 PUT（v7.9 / v8.1.0）
- **D6** — 没有任何成功节流；要不要发请求只由内容哈希决定，只有失败才有重试间隔（v8.1.0）
- **D7** — 保存后失败：前台窗口内快速重试 2 次；窗口外由 JobScheduler 一次性持久化任务兜底，最多 5 次（v7.9 / v8.0.3）
- **D8** — 只有失败发 HIGH 通知；成功静默，只保留 Toast；前台服务通知是 Android 的硬要求（v8.5.6）
- **D9** — 刻意支持明文 http 与用户安装的 CA，并保留风险提示（v7.2）
- **D12** — 同一轮重试只记一次预算；查不到待执行任务时保留原截止时刻（2026-12-06）

## 详细

### D1: 纯单向上传

- **What**：只判断「本地内容相对上次成功上传是否变化」；变了就 `PUT` 新文件，没变一个请求都不发。代码里没有 HEAD / PROPFIND / GET，没有 ETag/时间/大小比较，没有冲突弹窗与冲突副本。
- **Why**：v7.5 删掉了全部双向比对。云端对本应用只是写入目的地；一旦引入下载/比对，就要处理「谁赢了、合并还是保留两份、时钟不可信」等无法自动判定问题。用户要的是「我写、云端留历史」，不是同步盘。
- **Alternatives**：双向同步（冲突不可判定）；上传前 HEAD 比对（多一个请求，且仍无法解决并发写）；保留冲突副本（用户已经明确不要）。
- **Chosen**：内容哈希决定是否上传，整份覆盖为新文件。
- **Tradeoffs**：没有「从云端恢复」；换机后旧内容不会自动回来（系统备份是另一条路）；云端被外部改过也不会被发现。
- **Watch out**：不要以「更完整」为由加回 GET/HEAD；`SyncEngine.hasLocalChanges` 是唯一判定点。
- **Source**：v7.5、`SyncEngine.kt` / `SyncManager.kt` KDoc、`docs/reports/V7.5_ONE_WAY_UPLOAD_REPORT.md`

### D2: 每次上传写新文件，文件名可读且单调

- **What**：文件名 = 用户设置的前缀 + `yyyyMMdd_HHmmss_SSS`（本地时区）+ 扩展名，例如 `note20261018_192437_123.txt`；时间戳取 `max(now, last+1)`，旧文件不清理、不改名。
- **Why**：v7.6 起每次上传写新文件，云端天然保留全部历史，旧文件永不被覆盖；v8.4.0 把裸 unix 毫秒改成用户能看懂、字典序等于时间序的格式。毫秒 + `+1` 保证同一秒密集上传/时钟回拨也不重名。
- **Alternatives**：覆盖同一个文件名（丢历史，且并发上传会互相覆盖）；用服务器时间（多一次请求且不可信）；UUID 文件名（不可读、无法按时间排序）。
- **Chosen**：本地时间 + 单调兜底；格式化是纯函数 `SyncEngine.formatUploadTimestamp(ms, zone)`，测试固定 `Asia/Shanghai`。
- **Tradeoffs**：云端文件会无限增长，需要用户自己清理；文件名依赖设备时钟（只影响可读性，不影响唯一性）。
- **Watch out**：`nextUploadTimestamp` 的参数从 v7.6.1 起就是毫秒，旧参数名 `nowSec/lastUploadedSec` 是错的（v8.4.0 已改名）；不要在文件名里用未转义的用户输入。
- **Source**：v7.6、v7.6.1 `5b46521`、v8.4.0 `d74d2fb`

### D3: 无条件 PUT

- **What**：`PUT` 不带 `If-Match` / `If-None-Match` / `If-*-Since`；必要时先 `MKCOL` 建目录。
- **Why**：每次写的是**新文件名**，不存在「覆盖别人」的语义；条件请求只会让自建 NAS/坚果云的兼容性问题更多（v7.5）。服务端不需要参与「要不要写」的判断。
- **Alternatives**：`If-None-Match: *` 防重名（但文件名已经单调，重复概率极低）；`If-Match` 做乐观锁（没有读取，拿不到 ETag）。
- **Chosen**：无条件写。
- **Tradeoffs**：若两台设备恰好算出同一文件名，后写者覆盖先写者；应用只做单机，且毫秒 + 单调兜底把概率压到可忽略。
- **Watch out**：不要为了「更严谨」加 `If-*`；`OkHttpWebDavClient` 的请求构造是唯一出口。
- **Source**：v7.5、`OkHttpWebDavClient.kt` KDoc

### D4: 不跟随跳转 + TOFU 只增不减

- **What**：`followRedirects=false`、`followSslRedirects=false`；证书校验先走系统默认 `X509TrustManager`（含 `network_security_config` 的 system + user CA），指纹匹配用户确认值时**额外**放行；两者都不满足则回调保存真实指纹、本次失败；主机名校验同样支持固定指纹。
- **Why**：302 到第三方域名会把 Basic 凭据一起送出去，是凭据泄漏的经典路径；自签名 NAS 的证书通常连主机名也对不上，TOFU 是让它可用的唯一办法。系统信任锚永远先校验，保证「用户确认」不是绕过系统校验的后门（v7.2）。
- **Alternatives**：跟随跳转（泄漏凭据）；信任所有证书（等于没有 TLS）；只允许系统信任（自签名 NAS 用不了）；预置证书（无法适配每台 NAS）。
- **Chosen**：不跳转 + 系统校验 + 用户指纹额外放行。
- **Tradeoffs**：少数把 WebDAV 放在 302 后面的服务器无法使用；用户必须核对指纹（首次连接会失败一次）。
- **Watch out**：不得改成「信任所有证书」；不得把固定指纹做成「只认指纹、不认系统」；明文 http 的风险提示要保留。
- **Source**：v7.2、`TlsPinning.kt` KDoc、`network_security_config.xml`

### D5: OkHttp 5.4.0 + 四段超时 + 单飞/合并

- **What**：`OkHttpWebDavClient` 用 `connectTimeout 15s` / `readTimeout 30s` / `writeTimeout 30s` / `callTimeout 60s`；`close()` 真正 cancel 在途请求；`SyncManager` 用 `Mutex` 保证同一时刻只有一个上传，领跑者开始后登记的请求并入这一趟。
- **Why**：v7.9 之前是手写 Socket，`write()` 没有超时、`close()` 空实现，一条半开连接能占着全局锁好几分钟，表现为「保存了却再也传不上去」。`callTimeout` 覆盖 DNS → 建连 → 写正文 → 服务端处理 → 读响应整条链路。单飞保证绝不并发 PUT，合并让 PUT 次数由「上传批次」而不是「保存次数」决定（v8.1.0）。
- **Alternatives**：继续手写 Socket 并补超时（容易漏）；用 WorkManager（多一个依赖，且不解决前台反馈）；每次保存各发一个 PUT（并发覆盖、丢历史）。
- **Chosen**：OkHttp 5.4.0（`minCompileSdk=36` 下最新的 5.x；5.5.0 要求 compileSdk 37），单飞 + 合并。
- **Tradeoffs**：新增运行时依赖（v7.2「零依赖」的说法到此结束）；5.4.0 是版本上限，compileSdk 升 37 前不能升 5.5。
- **Watch out**：升级 OkHttp 前先读 AAR 的 `minCompileSdk`；`SyncManagerTest` 的「绝不并发」断言不能删；`close()` 必须真的取消。
- **Source**：v7.9 `6724e2d`、v8.1.0 `952fab4`、`app/build.gradle.kts` 依赖注释

### D6: 没有成功节流，哈希决定请求

- **What**：删除 1 分钟闸门；每次保存后立刻尝试；`hasLocalChanges(localHash, lastUploadedHash)` 为 false 时零请求；只有失败才产生重试间隔（前台 1s/3s，系统任务指数退避）。
- **Why**：v8.1.0 的真机日志证明，防重复上传的一直是内容哈希，不是闸门；闸门唯一作用是让**真的变了**的内容晚 60 秒才上传，而且一次「零请求的空跑」也会把闸门关上 60 秒，把紧随其后的真实上传静默跳过（用户看到「退出没上传」）。
- **Alternatives**：保留 1 分钟闸门（会导致可复现的静默跳过）；保留闸门但只在真的上传后计时（仍会让用户等）；每次保存都无条件 PUT（浪费且并发风险）。
- **Chosen**：哈希短路 + 单飞合并 + 失败退避。
- **Tradeoffs**：连续编辑并保存时可能产生较频繁的请求（但每次都是新文件，且单飞合并吸收）；云端文件增长更快。
- **Watch out**：`lastAttemptAt` 不能再被当成「多久后才能再试」；`lastServerContactAt` 是「打开应用只读盘」的证据（一次请求都没发）。
- **Source**：v8.1.0 `952fab4`、`SyncEngine.kt` KDoc

### D7: 前台窗口重试 + JobScheduler 持久化兜底

- **What**：保存后启动前台服务同步；失败若发生在开始后 20 秒内，最多重试 2 次（约 1s / 3s）；窗口外由 `SyncRetry` 排一个固定 id、`setPersisted(true)`、带网络约束的一次性任务，首次延迟 30 秒、指数退避（60 秒量级）、最多 5 次，成功即取消。
- **Why**：v7.8 起自动上传只由保存触发，而这次触发可能因进程冻结、FGS 被拒、半开连接而无声消失；系统任务能在进程被杀/重启后补传（v7.9）。v8.0.3 把前台窗口用于真正的工作（快速吃掉瞬时网络抖动），而不是把通知挂久一点。
- **Alternatives**：WorkManager（依赖 + 初始化成本）；AlarmManager（不保证网络时机）；无限重试（长期驻留，违背「零后台占用」）；只靠用户手动上传（会丢内容）。
- **Chosen**：前台窗口 2 次 + 系统任务 5 次封顶；只对「看起来暂时性」的失败重排（`shouldReschedule` 纯函数）。
- **Tradeoffs**：5 次用完就停，之后要等下一次保存/手动上传；系统任务不显示进度，只在最终失败时发 HIGH 通知；`RECEIVE_BOOT_COMPLETED` 与 `ACCESS_NETWORK_STATE` 两个 normal 权限是它的前置条件。
- **Watch out**：任务内同步仍走 `SyncManager` 同一把锁，绝不并发 PUT；任务 id 固定，重复排入是替换不是堆积；`setBackoffCriteria` 参数顺序是毫秒在前。
- **Source**：v7.9 `6724e2d`、v8.0.3 `2896796`、`SyncRetry.kt` KDoc

### D8: 只有失败发通知

- **What**：成功不发用户可见通知，只保留 Toast「已上传到云端」；失败发 `webdav_sync_failure`（`IMPORTANCE_HIGH`）通知，点开进同步设置页，内容 sanitize 后截断；前台服务仍持有一条 LOW 的「运行中」通知，结束即移除。
- **Why**：用户要求「保留 Toast，通知只在失败时发，渠道 HIGH」。成功通知即使延长到 5 秒也仍被用户错过（v8.5.4/v8.5.5 的真机取证），继续加长只会更吵（v8.5.6）。
- **Alternatives**：保留成功进度通知（用户看不到且噪音）；成功也发 HIGH（过度打扰）；完全不用前台服务（Android 不允许长时间后台同步）。
- **Chosen**：失败 HIGH + 成功静默 + 前台服务 LOW 伴生通知。
- **Tradeoffs**：同步执行期间通知栏一定有一条 LOW 通知（系统硬要求）；成功反馈只剩 Toast，错过就没有。
- **Watch out**：前台服务通知不能被当成「成功提醒」删掉——`startForeground` 必须绑一条；失败详情必须先 `sanitize`，口令不得进通知。
- **Source**：v8.5.6 `f47549a`、`SyncNotifier.kt` KDoc

### D9: 刻意支持明文 http 与用户 CA

- **What**：`network_security_config.xml` 的 `base-config cleartextTrafficPermitted="true"`，信任锚包含 `system` 与 `user`；设置页对明文 http 给出风险提示。
- **Why**：用户要连自己的 NAS，很多自建 WebDAV 只有 http 或自签名证书；如果为了「更安全」收紧，用户会直接连不上自己的服务器（v7.2 的刻意取舍）。
- **Alternatives**：禁止明文（自建 NAS 用不了）；只信任系统 CA（自签名证书用不了）；强制 https + 固定指纹（首次配置门槛过高）。
- **Chosen**：允许 http + 用户 CA，但把风险明确告诉用户。
- **Tradeoffs**：明文 http 下凭据与内容可被同网段窃听；用户安装的 CA 可能被滥用（这是用户自己的选择）。
- **Watch out**：不要删除风险提示；不要把 `user` CA 去掉；TLS 固定仍是「额外」层，不替代系统校验。
- **Source**：v7.2、`network_security_config.xml` 顶部注释

### D10: 上传基线绑定目标身份

- **What**：持久化「上次成功上传的目标身份」（`baseUrl + "\n" + fileName`，不含凭据）与内容哈希；`SyncManager.uploadOnce` 只有在**目标身份一致且内容哈希未变**时才零请求。`SyncSettings.saveConfig` 检测到目标变化时额外清空运行时状态（上次结果/时间、重试预算、哈希与身份）。
- **Why**：2026-12-06 审计 C-01：旧实现只比内容哈希；用户从目标 A 切到 B、内容不变时会被判定「无改动」，B 静默收到零请求。只做「保存时清哈希」仍有一个竞态：A 的在途上传可能在清空之后完成，把 A 的哈希写回，B 又会误判。把目标身份一起存下来，才能让在途上传写回的是 A 的身份，B 下一次比较必然不匹配。
- **Alternatives**：只清哈希（有在途写回竞态）；按目标分别存多份哈希（要迁移、要清理旧目标）；目标变化后无条件 PUT（每次保存都重传，浪费）。
- **Chosen**：目标身份 + 内容哈希双基准；目标变化清运行时状态；同一目标仍由内容哈希短路。升级前没有身份键的老数据按「目标未知」处理，下一次同步保守重传一次。
- **Tradeoffs**：升级后第一次同步可能多一个历史文件；切换目标会丢掉旧目标的「上次成功 / 上次访问」诊断；切回旧目标会多一个新文件（单向上传，可接受）。
- **Watch out**：不要简化回「只看哈希」；零请求空跑也要写回目标身份；`saveConfig` 收到的是归一化后的 `baseUrl` / `fileName`，比较时不要再自行改尾斜杠；`resetRuntimeState` 必须同时删身份键。
- **SUPERSEDES**：D6 中「请求只由内容哈希决定」的部分。
- **Source**：2026-12-06 审计 C-01、`SyncSettings.destinationKey`、`SyncManager.uploadOnce`、`SyncManagerUploadTest.destinationChange_withUnchangedContent_uploadsToTheNewTarget`

### D11: 重试预算覆盖所有失败路径，预计时刻随退避更新

- **What**：`SyncRetry.recordAttempt` 成为唯一预算入口：暂时性失败、未预期异常、`SyncRetryJobService.onStopJob` 的系统重排都递增 1 次；每次重排按 60s/120s/240s/480s 更新 `nextRetryAt`，到第 5 次清零。
- **Why**：2026-12-06 审计 C-04/C-05：旧实现只在「已分类的暂时性失败」递增预算，`JobService` 捕获未预期异常后直接 `again=true`，`onStopJob` 也只按未变化的计数重排，三条路径都能绕过 5 次上限；同时 `nextRetryAt` 只在首次 `schedule` 写一次，退避后状态页会显示过去的时刻。
- **Alternatives**：只在 `runOnce` 递增（漏掉异常与 stop）；不显示绝对时刻只显示「已排队」（诊断信息变少）；让系统自己算时间、不落盘（`JobInfo` 不暴露绝对截止时刻）。
- **Chosen**：所有失败路径统一 `recordAttempt`；用与系统退避同量级的 60s 起步、指数增长、封顶 16 分钟的时刻估算。
- **Tradeoffs**：`onStopJob` 在任务尚未执行时被系统叫停也会消耗一次预算（可能提前停）；极端情况下 `onStopJob` 与正在执行的 `runOnce` 各记一次，预算消耗更快；`nextRetryAt` 仍是估算，实际执行由系统调度。
- **Watch out**：新增失败路径必须走 `recordAttempt`，不要直接 `setRetryAttempts`；`recordAttempt` 到上限时必须把 `nextRetryAt` 清零，否则状态页会显示一个不会发生的时刻。
- **Source**：2026-12-06 审计 C-04/C-05、`SyncRetry.recordAttempt`、`SyncRetryJobService.onStopJob`、`SyncRetryTest.recordAttempt_backsOffAndClearsTheEstimateAtTheBudgetLimit`


### D12: 同一轮重试只记一次预算，重排保留原截止时刻

- **What**：`SyncRetry` 增加单轮 `attemptRecorded` 标志与 `recordAttemptOnce`；`onStartJob` 先 `prepareJobRun`，`runOnce` 在失败/取消时记预算，`onStopJob` 在 `running` 时只读本轮 `runWantsReschedule`、不重复记；协程未开始时才由 `onStopJob` 记一次。`schedule` 在 `isScheduled` 查不到时用 `nextRetryAt` 算剩余延迟，而不是重新加 30 秒。
- **Why**：2026-12-06 审计 C-04 残余：`onStopJob` 与正在执行的 `runOnce` 并发时可能各记一次，5 次预算提前用完；同时个别系统 `getPendingJob` 对刚排任务返回 null，重排会把截止时间反复推后。
- **Alternatives**：只在 `runOnce` 记（协程还没开始就被停止时漏记）；只在 `onStopJob` 记（执行中取消/异常漏记）；查不到就无条件重排（推后截止时间）。
- **Chosen**：单轮 CAS 标志 + 两条路径共享；截止时刻落盘并用于剩余延迟。
- **Tradeoffs**：`onStopJob` 在预算刚好耗尽时可能多放行一次系统重排（下一次 `runOnce` 立即因预算停止）；`nextRetryAt` 仍是估算，实际执行由系统决定。
- **Watch out**：不要绕过 `recordAttemptOnce` 直接 `setRetryAttempts`；新增失败路径必须接入单轮标志；`prepareJobRun` 必须在协程启动前调用。
- **Source**：2026-12-06 审计 C-04 残余、`SyncRetry.recordAttemptOnce`、`SyncRetryJobService.onStopJob`、`SyncRetryTest.recordAttemptOnce_isIdempotentWithinTheSameRun`
