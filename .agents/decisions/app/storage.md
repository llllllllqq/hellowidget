# app/storage Decisions

> 快照，真相源是 git 历史与 `CHANGELOG.md`。新决策追加，不改写历史。
> Last distilled: 2026-12-05 (HEAD = fb91ff3)

## 约束索引

- **D1** — 正文用 DataStore（自定义 Serializer：UTF-8 正文 + 4 字节 CRC32）原子写入（v5.0）
- **D2** — 读盘返回三态 `Success / Failed`，**不再把读失败压成空串**（v8.4.0）
- **D3** — 并发保存用「主线程取单调序号 + 锁内旧序号跳过」保证最终落盘的是最新快照（v8.4.0）
- **D4** — 内容没变就跳过写盘（v8.4.0）
- **D5** — CRC 损坏时保留 `corrupt_<ts>.dat` 现场（最多 3 份）并持久化「待告知」标记（v8.4.0）
- **D6** — 系统备份改为显式 include `file` + `sharedpref`，口令随备份离机是刻意代价（v8.2.0）
- **D7** — 旧 SharedPreferences 内容通过 `DataMigration` 一次性迁移，成功后清理旧键（v5.0）

## 详细

### D1: DataStore + 自定义 CRC32 序列化器

- **What**：`ContentStore` 用 `DataStoreFactory` 创建单例，`ContentSerializer` 定义文件格式为 `[UTF-8 正文][4 字节大端 CRC32]`；文件是 `filesDir/user_content.dat`。
- **Why**：需要「任意时刻崩溃都不会产生写一半的文件」；DataStore 内部是临时文件 + `FileDescriptor.sync()` + 原子重命名（v8.4.0 对着 datastore-core 1.2.1 字节码核过）。CRC32 用来区分「合法空内容」与「文件损坏」，比只看长度可靠。
- **Alternatives**：SharedPreferences（v5.0 之前，整份 XML 重写、无原子性保证）；Room/SQLite（为一段文本引入数据库过重）；手写临时文件 + rename（要自己处理 fsync、并发、损坏恢复）。
- **Chosen**：DataStore + 4 字节 CRC 尾巴，正文与校验和同一个文件。
- **Tradeoffs**：每次保存重写整份文件（因此有 10k 上限）；CRC32 只查意外损坏，不防恶意篡改；DataStore 的 fsync 不覆盖父目录项（见「已知问题」）。
- **Watch out**：不要改文件格式而不加迁移；读的时候必须按 `payloadLength` 构造字符串，别多复制一份 payload。
- **Source**：v5.0、`ContentStore.kt` KDoc、v8.4.0 `d74d2fb`

### D2: 读盘三态，读失败不是空便签

- **What**：`readResult(): ContentRead` 返回 `Success(text)` 或 `Failed(cause)`；生产路径用 `readResult`，`read()`（失败返回 `""`）只留给测试/确实可安全降级的场景。
- **Why**：旧 `read(): String` 把「空便签」「文件不存在」「读失败」压成同一个 `""`；编辑页读失败会把空内容显示给用户，退出时再把磁盘上唯一一份内容覆盖掉 —— 审计里最严重的静默数据丢失路径（v8.4.0）。
- **Alternatives**：抛异常让调用方 try/catch（容易漏）；返回 `null`（Kotlin 里与空串仍易混）；加一个 `isCorrupt` 布尔（状态会组合爆炸）。
- **Chosen**：显式 sealed interface；编辑页读失败保持禁用、`shouldPersist=false`；小组件显示「内容读取失败」；同步层报 `WebDavError.IO` 且零 PUT。
- **Tradeoffs**：所有调用方都要处理两个分支；旧 `read()` 仍需保留给测试，存在被误用的可能。
- **Watch out**：不要在生产代码新增 `read()` 调用；`MainActivityReadFailureTest` 与 `SyncManagerTest` 的「读失败零 PUT」是锚点。
- **Source**：v8.4.0 `d74d2fb`

### D3: 单调序号 + 互斥锁保证保存顺序

- **What**：`saveContent` 在主线程按用户操作顺序调用 `nextSaveSequence()` 取号；`write(text, sequence)` 在 `writeMutex` 内比较 `lastAppliedSeq`，序号更小的快照直接跳过。
- **Why**：DataStore 只保证「写是串行的」，不保证「按调用方意图排序」。两次重叠保存（例如「立即上传」与 `onStop` 保存）可能让旧快照最后落盘。第一版用 `Dispatchers.IO.limitedParallelism(1)` 被 CI 的 20 次并发用例证伪：协程在 `data.first()` / `updateData` 挂起时会释放执行许可，续体恢复顺序由 IO 线程决定。
- **Alternatives**：`limitedParallelism(1)`（已被证伪）；单线程 dispatcher（仍可能因挂起点乱序）；在写盘前 sleep/合并（不可靠且增加延迟）。
- **Chosen**：序号在**主线程**取，锁内只认更大的序号。
- **Tradeoffs**：多一个 `AtomicLong` 与一次比较；如果调用方忘了在主线程取号，顺序保证会退化。
- **Watch out**：新保存路径必须走 `nextSaveSequence()`；`ContentStoreBehaviourTest` 的 20 次并发保存断言不能删。
- **Source**：v8.4.0 `d74d2fb`、`0611530`

### D4: 内容没变就不写盘

- **What**：`write` 在锁内先比较 `store.data.first()`，相同则只更新序号、不调用 `updateData`，也不算一次 `diskWriteCount`。
- **Why**：每次失焦/切后台都会走保存，真正需要落盘的只有内容变化的那一次；30KB 整份重写是纯浪费（v8.4.0 用户选定）。
- **Alternatives**：不做比较，永远写；用内存里的 lastText 比较（多一份状态，且可能与 DataStore 缓存不一致）。
- **Chosen**：直接读 DataStore 内存缓存比较。
- **Tradeoffs**：每次保存多一次 `first()`；内容没变时仍会走同步层的哈希判断（上传触发语义不变）。
- **Watch out**：不要因为「跳过写盘」就跳过上传触发；两者是不同层。
- **Source**：v8.4.0 `d74d2fb`

### D5: 损坏现场 + 待告知标记

- **What**：CRC 校验失败时，`ReplaceFileCorruptionHandler` 先把 `user_content.dat` 复制成 `corrupt_<ts>.dat`，往 `hello_prefs` 写 `content_corruption_file/at`，再以空内容重建；编辑页下次**成功读盘**后提示一次并清除标记；损坏备份只保留最近 3 份。
- **Why**：损坏可能发生在小组件/后台进程的首次读取里，用户当时不在编辑页；只在当场 Toast 会丢通知。无限保留备份会让私密文本累积并计入系统备份配额（v8.4.0）。
- **Alternatives**：只打日志；损坏就直接清空；永久保留所有备份。前者用户无感，第二种放弃恢复可能，第三种隐私/空间风险。
- **Chosen**：持久化标记 + 一次提示 + 最多 3 份现场。
- **Tradeoffs**：标记存在 SharedPreferences 里，若用户清除应用数据会丢；损坏内容本身仍留在 `filesDir`，可能被系统备份带走。
- **Watch out**：`takeCorruptionNotice` 只能在成功读盘后调用，否则会提前消费标记；`MainActivityCorruptionNoticeTest` 盯着「只提示一次」。
- **Source**：v8.4.0 `d74d2fb`

### D6: 备份规则显式 include

- **What**：`allowBackup="true"`；`backup_rules.xml`（API ≤30）与 `data_extraction_rules.xml`（API 31+）显式 include `file` 域（`filesDir`，当前含 `user_content.dat` 与最多 3 份 `corrupt_*.dat`）与 `sharedpref` 域（`hello_prefs`）。
- **Why**：v8.2.0 用户要求「隐私让位于数据安全」，换机不能从零开始；显式 include 让规则本身成为「到底备份了什么」的可审计清单，新增目录忘了加只会漏备份，不会误备份。
- **Alternatives**：继续 `allowBackup=false`（换机丢数据）；留空规则（语义不明确）；全量备份（会把缓存/日志一起带走）。
- **Chosen**：显式两域 include，并在同步设置页写明「WebDAV 口令会随系统备份离机」。
- **Tradeoffs**：口令随备份离开设备；备份内容包含损坏现场（可能含用户旧文本）；规则是**域级**而不是文件级——以后往 `filesDir` 新增文件会自动被备份，必须自觉 exclude；不同厂商换机助手行为不完全可控。
- **Watch out**：改规则必须同步 UI 说明、README、CHANGELOG；不要把「更安全」当成收紧到用户无法换机的理由。
- **Source**：v8.2.0 `0279ea8`、`backup_rules.xml` / `data_extraction_rules.xml` 顶部注释

### D7: 旧 SharedPreferences 内容迁移

- **What**：`PrefsContentMigration` 在 DataStore 当前值为空且旧 `hello_prefs` 里有 `saved_text` 时迁移，`cleanUp` 删除旧键。
- **Why**：v5.0 从 SharedPreferences 切到 DataStore，不能让老用户内容消失。
- **Alternatives**：首次启动时手动判断并写 DataStore（与 DataStore 初始化竞争）；保留双读（长期双份状态）。
- **Chosen**：官方 `DataMigration`，由 DataStore 在初始化时串行执行。
- **Tradeoffs**：迁移只在 DataStore 为空时发生；如果用户先写入了新内容，旧内容不会被合并（刻意的，避免覆盖）。
- **Watch out**：`cleanUp` 成功后旧键必须删除，否则每次初始化都会重复判断；迁移代码不要依赖 Activity 上下文。
- **Source**：v5.0、`ContentStore.kt` 的 `PrefsContentMigration`

## 已知问题 / 边界

- **fsync 不覆盖父目录项**：DataStore 的原子重命名只保证文件内容，不保证目录项在断电后一定可见（DataStore 的边界，本项目未自行补 fsync）。
- **0 字节文件**：仍被当作合法的空内容，而不是损坏；写方永远不会产出 0 字节，但外部工具可能（v8.4.0 审计 P2-5，刻意未改）。
- **系统重建恢复路径**：如果实例状态里的文本超限，不会弹超限提示（只在读盘加载路径提示）。
