# HelloWidget仓库逻辑与设计审计报告

# HelloWidget 仓库逻辑与设计审计报告

> 审计对象：`llllllllqq/hellowidget`
> 分析基线：`main` 分支提交 `66da61e8616c6d832e9ac73abc26b082a9d7bf5c`（2026-12-05）
> 对应版本：v8.6.2 / versionCode 45
> 审计日期：2026-12-06
> 范围：产品代码、测试、仓库结构、`.agents/` 知识层、各类 Markdown 文档、GitHub Actions CI 与发布流程

## 1. 结论摘要

仓库整体工程质量较高：模块边界总体清楚，DataStore、同步单飞、失败重试、TOFU 证书固定等关键路径都有较多测试与历史证据。但本次审计仍发现 **14 个未被仓库现有“已知问题 / 边界”覆盖的不足**，其中：

- **P1：4 个**——可能导致新同步目标收不到数据、编辑内容在内部跳转后丢失、正式 Release 误发布 debug 包、发布签名连续性未受 CI 保护。
- **P2：5 个**——手动同步缺少持久化重试、重试预算可被异常路径绕过、重试预计时间失真、失败详情未真正持久化、知识层 `Maintained` 机制与自检脚本冲突。
- **P3：5 个**——双语音量硬编码且无键级门禁、文档重复与陈旧断言、矩阵产物同名、低层模块反向依赖 UI、模块索引覆盖不足。

最优先处理顺序：

1. 修复 WebDAV 目标变化后的哈希基线问题。
2. 修复打开设置 / 同步页时的静默保存失败路径。
3. 收窄 Release 附件，并增加签名连续性门禁。
4. 修补重试预算与手动同步兜底。
5. 收紧知识层自检，消除已确认的文档漂移。

## 2. 审计方法与验证边界

本次采用以下方法：

- 全量阅读 `app/src/main` 产品代码、`.agents/`、根目录文档与 `.github/workflows/build.yml`，并抽查保存、同步、重试、发布相关测试。
- 运行 `python3 tools/check_knowledge.py`：结果为 `PASS`，10 个模块、7 份地图、6 份决策，0 error / 0 warning。
- 对 `tools/*.py`、`.github/scripts/*.py` 执行 Python 语法检查，对 Shell 脚本执行 `bash -n`，均通过。
- 核对中英文 `strings.xml`：两边均为 **139 条**，键集合完全一致。
- 通过 GitHub API 核实最新 Release v8.6.2 的实际附件，以及 CI run `47485365350` 的产物列表。
- 按仓库规则未执行 Gradle、模拟器或真机测试；因此代码逻辑结论基于静态调用链、测试覆盖与公开 CI 产物证据，未声称完成运行时复现。

## 3. 发现汇总

| ID | 级别 | 领域 | 问题 |
| --- | --- | --- | --- |
| C-01 | P1 | 同步逻辑 | 更换 WebDAV 地址或文件名后，旧上传哈希导致新目标零上传 |
| C-02 | P1 | 保存逻辑 | 打开设置 / 同步页时写盘失败被静默，编辑内容可能仅存内存 |
| CI-01 | P1 | 发布流程 | 正式 Release 同时上传 debug APK |
| CI-02 | P1 | 发布流程 | 决策要求签名 SHA-256 连续性，CI 未实际执行 |
| C-03 | P2 | 同步逻辑 | 同步设置页“立即同步”不排持久化重试任务 |
| C-04 | P2 | 重试逻辑 | JobService 未预期异常重排不增加预算，可能无限重试 |
| C-05 | P2 | 诊断逻辑 | `nextRetryAt` 不随退避更新，预计补传时间会过期 |
| C-06 | P2 | 诊断逻辑 | “完整失败原因记在状态区”的承诺未实现 |
| K-01 | P2 | 知识层 | `Maintained` 局部刷新机制与检查脚本直接冲突 |
| K-02 | P3 | 资源治理 | 双语音量硬编码为 138，且 CI 不校验键集合 |
| K-03 | P3 | 文档治理 | 规范重复、陈旧断言与语义冲突缺少机械门禁 |
| CI-03 | P3 | CI 产物 | API 35 / 36 矩阵上传同名 artifact，难以区分 |
| A-01 | P3 | 代码结构 | 存储与设置模块反向依赖 `MainActivity.prefs` |
| A-02 | P3 | 仓库结构 | 模块注册表不校验路径覆盖，`app/shell` 无地图 |

## 4. 代码与产品逻辑问题

### C-01 · P1 · 更换 WebDAV 目标后，新目标会收到零请求

**证据**

- `SyncSettings.saveConfig()` 只写地址、文件名和凭据，不清空 `sync_last_uploaded_hash`：`app/src/main/java/moe/hellowidget/sync/SyncSettings.kt:81-88`。
- `SyncManager.uploadOnce()` 仅比较“当前内容哈希”和“上次成功上传哈希”，相同就零请求返回：`SyncManager.kt:360-371`。
- `SyncActivity.saveFromFields()` 保存新配置后允许直接点“立即同步”：`SyncActivity.kt:150-157`、`72-76`。

**触发路径**

1. 用户已向服务器 A 上传内容 `X`，本地记录 `lastUploadedHash = hash(X)`。
2. 用户把目录地址从 A 改到 B，或只改文件名前缀。
3. 内容仍为 `X`，点“立即同步”。
4. 代码判定“本地无变化”，不发送任何请求；B 实际是空目录。

**影响**

用户会看到“无改动、无需上传”，但新目标没有数据。对于把 WebDAV 当作备份目的地的用户，这是静默的备份缺失。

**建议**

- 至少在设计上传身份时纳入 `baseUrl + fileName`；目标变化时清除旧哈希。
- 更稳妥的做法是按“目标身份”分别保存哈希，例如 `hash(normalizedDestination + "\n" + contentHash)`。
- 增加回归测试：先上传 A，再切换到 B，内容不变，手动同步必须向 B 发出一次 PUT。

### C-02 · P1 · 内部跳转时的保存失败被静默

**证据**

- 顶栏点击设置或同步页时立即 `startActivity()`：`MainActivity.kt:475-486`。
- `onStop()` 对应用内跳转使用 `notifyFailure = leavingApp`，而 `openingSettings=true` 时 `leavingApp=false`：`MainActivity.kt:619-627`。
- `saveContent()` 只有在 `notifyFailure && !ok` 时才弹失败提示：`MainActivity.kt:970-973`。
- 现有写失败测试只覆盖返回键：`MainActivityWriteFailureTest.kt:33-61`。

**触发路径**

1. 用户编辑内容。
2. 点击顶栏设置或 WebDAV 同步。
3. 写盘失败，但没有任何提示。
4. 编辑页被设置页覆盖；若进程在设置页被系统回收，未落盘编辑丢失。

**影响**

这与决策 D5“保存失败不关窗、不重建”的语义不一致：返回键和深色模式路径受保护，但内部跳转路径实际已经离开编辑页且失败不可见。

**建议**

- 打开设置 / 同步页前先保存，成功后再跳转；失败则留在编辑页并提示。
- 若必须立即跳转，至少显示持久错误状态，并保留未保存缓冲区，回来时明确恢复。
- 补充测试：`openingSettings=true` 且写失败时，不得静默跳转，或必须保留并提示未保存内容。

### C-03 · P2 · 同步设置页手动同步缺少持久化重试

**证据**

- `MainActivity.saveContent()` 写盘成功后会先 `SyncRetry.schedule()`：`MainActivity.kt:938`。
- `SyncActivity` 的“立即同步”直接调用 `SyncLauncher.request(MANUAL)`：`SyncActivity.kt:72-76`。
- `SyncLauncher.request()` 本身不排重试任务：`sync/SyncLauncher.kt:31-63`。

**触发路径**

用户在同步设置页首次配置并启用同步，然后点“立即同步”。如果之前没有保存触发过任务，此次失败只有前台窗口重试，没有 JobScheduler 兜底。

**影响**

同一种“立即上传”意图，从编辑页触发会有系统兜底，从同步设置页触发却没有，行为不一致。

**建议**

统一手动同步入口：先确保配置已保存，再 `SyncRetry.schedule()`，最后启动同步；或把这层编排下沉到 `SyncLauncher.request()`。

### C-04 · P2 · 未预期异常可绕过 5 次重试预算

**证据**

- `SyncRetry.runOnce()` 只在对“已分类的暂时性失败”递增预算：`SyncRetry.kt:262-271`。
- `SyncRetryJobService` 捕获其他 `Throwable` 后直接 `again=true`：`SyncRetryJobService.kt:44-55`。
- `onStopJob()` 也只根据未变化的 `retryAttempts` 决定是否重排：`SyncRetryJobService.kt:66-81`。

**影响**

若 `SharedPreferences` 类型异常、未捕获的程序错误等持续发生，任务可无限重排，违背“最多自动重试 5 次、不长期唤醒进程”的设计约束。

**建议**

把所有失败路径统一计入预算，包括未预期异常和 `onStopJob` 重排；预算耗尽后强制结束。补充异常注入测试。

### C-05 · P2 · 重试预计时间只计算第一次，之后会显示过去时刻

**证据**

- `SyncRetry.schedule()` 写入 `nextRetryAt = now + 30s`：`SyncRetry.kt:163-169`。
- 后续 `runOnce()` 失败并请求退避重排时，只增加 `retryAttempts`，不更新 `nextRetryAt`：`SyncRetry.kt:262-271`。
- 状态页直接显示该时间：`SyncActivity.kt:270-284`。

**影响**

第一次重试失败后，JobScheduler 会按 60 秒起步指数退避，但界面仍显示第一次的预计时刻，容易让用户误判任务卡死。

**建议**

每次重排时更新预计时间，或者状态页只显示“已排队”而不显示无法准确计算的绝对时间。

### C-06 · P2 · “完整失败原因”并未持久化到状态区

**证据**

- README 声称“完整失败原因仍记在同步设置页的同步状态里”：`README.md:115`。
- `SyncSettings.recordFailure()` 只保存错误枚举名：`sync/SyncSettings.kt:231-236`。
- `SyncActivity.lastResultLine()` 只把枚举映射为本地化文案：`SyncActivity.kt:216-240`。
- 实时 `SyncStatus.Failed.detail` 没有被状态页渲染：`SyncActivity.kt:198-205`。

**影响**

服务器返回的详细原因只出现在 Toast、通知和 logcat 中；进程重启或 Toast 错过之后，状态区无法提供完整诊断信息。

**建议**

持久化经过 `sanitize` 和长度限制的 detail，并在状态区展示；或者修正文档，明确状态区只保存错误类别。

## 5. CI 与发布问题

### CI-01 · P1 · 正式 Release 同时上传 debug APK

**证据**

- `build` job 上传 `app/build/outputs/apk/**/*.apk`：`.github/workflows/build.yml:202-208`。
- `release` job 使用 `files: dist/**/*.apk`：`.github/workflows/build.yml:419-429`。
- GitHub API 核实最新 Release v8.6.2 实际包含：
  - `app-debug.apk`：4,995,878 bytes
  - `app-release.apk`：1,168,123 bytes

**影响**

- 用户可能误装 debug 包；debug 与 release 签名不同，后续覆盖安装会失败。
- 正式发布面扩大，debug 包通常更大且 `debuggable`，不适合作为发行产物。

**建议**

Release 只上传 `dist/app-release.apk`；debug APK 继续作为 workflow artifact 供测试使用。

### CI-02 · P1 · 签名连续性只写在决策里，CI 未执行

**证据**

- 构建决策明确要求“比对签名 SHA-256”“必须与上一版一致”：`.agents/decisions/build.md:61-69`。
- 实际 release job 只执行 `apksigner verify --print-certs`，没有与上一版证书比较：`.github/workflows/build.yml:405-417`。

**影响**

如果签名密钥被意外替换，CI 仍会发布一个“签名有效”但无法覆盖安装的新包，直接阻断老用户升级。

**建议**

- 在 release job 中获取上一版 Release APK 的证书 SHA-256，与当前包比较。
- 或把预期签名证书 SHA-256 固定为 secret / 仓库配置，并在发布前严格比对。
- 比较失败时禁止创建 Release。

### CI-03 · P3 · 矩阵 artifact 同名

**证据**

- API 35 和 API 36 都上传 `instrumented-reports`：`.github/workflows/build.yml:353-361`。
- CI run `47485365350` 的 API 返回两个同名 artifact。

**影响**

人工排查时难以从名称区分腿；下游若按名称下载，也可能产生歧义。

**建议**

改成 `instrumented-reports-api${{ matrix.api-level }}`。

## 6. `.agents/`、文档与仓库结构问题

### K-01 · P2 · `Maintained` 机制与自检脚本冲突

**证据**

- `AGENTS.md:194` 和 `.agents/README.md:75` 允许局部刷新使用 `Maintained: ...`。
- `tools/check_knowledge.py:110-111` 只接受 `Verified: YYYY-MM-DD`。
- `map-module/SKILL.md:72` 又要求每个 `Verified` 日期是今天。

**影响**

按 `AGENTS.md` 做局部维护会让 CI 直接失败；维护者只能把未全量复核的地图伪装成 `Verified`，反而破坏新鲜度语义。

**建议**

三处规则统一：检查器同时接受 `Verified` 与 `Maintained`，并验证 `Maintained` 必须包含“未全量复核”说明；技能文档同步修正。

### K-02 · P3 · 双语音量硬编码且无键级门禁

**证据**

- `AGENTS.md:57`、`.agents/MODULES.md:19` 都写“当前 138/138”。
- 实际两份 `strings.xml` 均为 **139 条**，键集合一致。
- `check_knowledge.py` 不检查 Android 资源键集合。

**影响**

当前没有漏译，但硬编码数字已经失真；CI 只能发现数量差异，无法发现“数量相同但键不同”的漏译。

**建议**

删除文档中的易失真计数，改为“键集合必须一致”；在 CI 增加 XML 键集合比较。

### K-03 · P3 · 规范重复、陈旧断言与语义冲突缺少门禁

**主要表现**

- `AGENTS.md` §0 / §13、`.agents/README.md`、三个 skill 重复定义读取顺序、地图预算、提交字段和维护规则。重复本身不是错误，但当前没有唯一规范源，已经产生 K-01、K-02 这类漂移。
- README 写 CI “依次运行”：`README.md:46`；实际 `quality`、`build`、`instrumented` 相互并行，`release-smoke` 只依赖 `build`：`.github/workflows/build.yml:26-377`。
- `SyncService` KDoc 仍把“打开应用”列为同步启动点：`SyncService.kt:38`，与“打开应用只读盘”的核心不变量冲突。
- Manifest 注释仍写同步页有“冲突处理”：`AndroidManifest.xml:88`，而 v7.5 起已明确不做冲突处理。
- `md2html.py` 注释称应用没有 INTERNET 权限：`tools/md2html.py:13`，实际 Manifest 为 WebDAV 声明了该权限。

**建议**

- 将 `.agents/README.md` 或 `AGENTS.md` 明确为唯一规范源，其他文件只保留链接与操作步骤。
- 在 CI 增加简单的文档一致性检查，例如禁止已废弃术语、校验 README 的 job 依赖描述。
- 对核心不变量（打开不联网、不做冲突处理）建立可搜索的断言清单。

### A-01 · P3 · 低层模块反向依赖 `MainActivity.prefs`

**证据**

- `ContentStore` 从 `MainActivity.Companion` 导入 prefs 扩展：`ContentStore.kt:12-13`。
- `SyncSettings`、`WidgetSettings`、`EditorSettings`、`NotificationPermissionPrompt` 也依赖同一扩展。
- 地图本身也承认存储层反向依赖编辑页伴生对象：`.agents/maps/app/storage.md:52`。

**影响**

`MainActivity` 成为全局配置入口，存储 / 同步 / 设置模块与 UI Activity 形成不必要的反向耦合，增加测试和未来模块化成本。

**建议**

抽出 `AppPreferences.kt` 或 `HelloPreferences.kt`，只暴露 prefs 名称与访问扩展，不让低层模块依赖 Activity。

### A-02 · P3 · 模块注册表不校验路径覆盖，关键 `app/shell` 无地图

**证据**

- `MODULES.md` 声称是“所有 ID 的唯一来源”，并列出各模块路径。
- `check_knowledge.py` 只解析模块 ID、检查地图 / 决策文件，不验证源码文件是否被任何模块路径覆盖。
- `app/shell` 拥有 Manifest、权限、备份、主题和字符串等关键面，但没有独立地图：`.agents/MODULES.md:15-19`；检查器将其列为可选：`tools/check_knowledge.py:42`。

**影响**

新增源码文件可能 silently 落在地图之外；安全关键 shell 模块缺少现状快照，只能依赖 AGENTS 片段和代码注释。

**建议**

- 为模块路径增加简单的前缀 / glob 覆盖检查，新增未覆盖文件时报警。
- 为 `app/shell` 增加轻量地图，至少覆盖权限、导出组件、备份域与资源契约。

## 7. 已排除的仓库已知问题

按要求，以下仓库已明确记录的问题未计入本次发现：

- release-smoke 只跑 API 35、未覆盖 API 36 release 包。
- 小组件缺少真实 launcher 仪器化覆盖。
- 关于页是构建时快照、Markdown 转换器只支持子集。
- DataStore 的 0 字节文件、父目录 fsync、损坏现场不可在应用内恢复等边界。
- WebDAV 口令明文存储并随备份离机。
- tag / versionCode 单调性未做 CI 比较。
- 窗口内重试、厂商 ROM、通知权限等已标注的平台边界。

## 8. 建议的修复顺序与回归测试

### 第一批：数据与发布安全

1. **C-01**：目标身份纳入上传哈希；测试“A 上传后切 B，内容不变也必须 PUT”。
2. **C-02**：内部跳转前保存；测试写失败时不静默离开。
3. **CI-01**：Release 仅附 release APK；测试 Release 资产列表。
4. **CI-02**：签名证书 SHA-256 连续性门禁；测试证书变化时发布失败。

### 第二批：重试与诊断一致性

1. **C-03 / C-04 / C-05**：统一手动同步重试编排、所有失败计入预算、每次退避更新预计时间。
2. **C-06**：持久化并展示 sanitize 后的失败详情。

### 第三批：知识层与结构治理

1. **K-01 / K-02 / K-03**：统一规范源，修复 `Maintained` 检查，增加资源键集合与文档一致性门禁。
2. **CI-03 / A-01 / A-02**：矩阵产物命名、prefs 提取、模块路径覆盖检查与 `app/shell` 地图。

## 9. 总体评价

HelloWidget 的核心数据路径和同步安全设计相对成熟，历史文档与测试也体现了较强的证据意识。当前最主要的问题不是“缺少功能”，而是**跨状态切换时的语义不完整**：上传哈希没有绑定目标、保存失败没有绑定导航动作、重试预算没有绑定所有失败路径、发布门禁没有绑定决策文档。优先修补这些跨状态契约，可以同时提升数据可靠性、发布安全性和知识层的可信度。
