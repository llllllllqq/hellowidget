# qa Map

> 静态现状快照，不是决策历史。决策见 `.agents/decisions/build.md`（测试策略与发布一同记录）。
> Verified: 2026-12-05
> Maintained: 2026-12-17（未全量复核：v8.8.5 退出用例补延迟 Job 兜底断言，仪器化只跑 API 36）

## 职责

- 两层测试：**JVM / Robolectric**（CI `quality` job，`:app:testDebugUnitTest`）与**仪器化**（CI `instrumented` job，模拟器 API 36，跑 debug 包）。
- 数量以 CI 为准：JVM 条数见对应 run 的 `tests=...`（数字不写死）；仪器化 API 36 腿 **21** 条（`app/src/test` 里 33 个用例类 + 3 个支撑文件；`app/src/androidTest` 里 5 个用例类 + 1 个诊断工具）。
- 覆盖主题：正文存储契约、编辑页保存闸门与撤回、顶栏几何与配色、小组件组装、同步编排 / 重试 / TOFU 证书固定、WebDAV 真机端到端、关于页与构建期资产。
- 定位原则：断言**行为**而非实现；能在 JVM 上用真实 Socket / 真 Activity 生命周期钉住的，就不放到模拟器上。

## 关键类型（关键测试件）

| 名称 | 位置 | 钉住什么 |
|---|---|---|
| `ContentStoreBehaviourTest` | `app/src/test/java/moe/hellowidget/` | 读失败与空便签区分、内容未变不写盘、并发保存按序号落盘、损坏提示只一次 |
| `ContentSerializerTest` | 同上 | 文件格式 = 载荷 + 大端 CRC32；位翻转 / 截断 / 追加垃圾 / 顺序互换全部拒绝 |
| `OkHttpWebDavClientTest` | 同上 | 真 Socket 断言原始请求：Basic 认证、**无条件 PUT**、空便签的 0 字节正文、不跟随 3xx、`MKCOL` 幂等、8 KiB 错误体上限、整体超时 |
| `SyncManagerTest` | 同上 | 同步编排：单飞、只在内容变化时发请求、成功只 Toast / 失败 Toast+HIGH 通知 |
| `SyncManagerUploadTest` | 同上 | 并发触发不并行 PUT、飞行中的保存由尾随一轮补上、手动触发不合并 |
| `SyncRetryTest` | 同上 | 持久化 JobScheduler 任务：单实例、网络约束、指数退避、5 次预算、`onStopJob`/`runOnce` 单轮只记一次、清单声明与权限 |
| `SyncSettingsTest` / `SyncDebugCopyTest` / `SyncConfigTest` | 同上 | 哈希基线语义、URL 规范化、状态块长按复制 |
| `TlsPinningTest` | 同上 | 真 TLS 握手 + 直接调用 `PinningTrustManager`：自签名拒绝并回报真实指纹、确认后放行、错指纹仍拒、系统信任锚免 pin |
| `WidgetBehaviourTest` | 同上 | 点击挂在根容器、列表 `wrap_content`、长内容内滚、字号按应用 `displayMetrics` 算 px、异步刷新读盘不在调用线程、返回键退出等刷新提交后才 finish 并排好 8 秒延迟兜底 |
| `MainActivityTopBarTest` / `MainActivitySaveGateTest` / `MainActivityUndo*Test` / `MainActivityWriteFailureTest` | 同上 | 56dp 顶栏抗高 inset、保存闸门（读盘未完成不得写空内容）、撤回无限深度与重建竞态、写盘失败不关窗且后台不补弹 Toast |
| `sync/SyncWindowRetryTest` | `app/src/test/java/moe/hellowidget/sync/` | 前台窗口内快速重试的纯逻辑（不碰 Android、不碰网络） |
| `StubHttpServer` | `app/src/test/java/moe/hellowidget/` | JVM 桩服务器：真 `ServerSocket`，传 `SSLContext` 即变 HTTPS；一个连接一个请求 |
| `TlsFixtures` + `app/src/test/resources/tls/*.pem` | 同上 | 自签名测试证书（CN=hellowidget-test、SAN 含 `IP:127.0.0.1`、100 年），只服务 JVM 单测 |
| `AboutInstrumentedTest` | `app/src/androidTest/java/moe/hellowidget/` | 关于页 4 条：设置页底部入口→About→返回、assets 离线完整、56dp 顶栏 + versionName、仓库链接位于版本行之上且可点击 |
| `MainActivityEntryInstrumentedTest` | 同上 | 进入即弹输入法且光标在首行行首；顶栏 4 个入口且内容不被挤压（像素级断言 + 自拍截图） |
| `SyncE2eInstrumentedTest` | 同上 | 11 条 WebDAV 端到端：PUT 语义、去重、每上传新文件、不读云端、前台服务、失败通知、系统兜底任务 |
| `SyncNutstoreQuirkE2eInstrumentedTest` | 同上 | 坚果云非标准 409 兼容：目录自动创建、旧文件不动、深层缺失路径给可操作错误 |
| `SyncActivityImeInstrumentedTest` | 同上 | 同步设置页聚焦输入框后表单不被输入法遮住 |
| `ImeInsetsDiag` | 同上 | 非测试的诊断工具：dump `padB` / ime inset / softInputMode，区分「平台没发 inset」与「测试读法不对」 |

## 入口（触发方式）

- CI：`quality` job 先跑 `tools/check_knowledge.py`（结构/链接/预算/双语键集合）与 `tools/check_commits.py`（新提交决策块），再跑 `:app:lintDebug` + `:app:testDebugUnitTest`，并从 `app/build/test-results/testDebugUnitTest` 打印 `tests=/skipped=/failures=/errors=`。
- CI：`instrumented` job 的矩阵 `[36]` 调 `bash .github/scripts/run_webdav_e2e.sh`；脚本负责起桩、开 IME、跑 `:app:connectedDebugAndroidTest` 并传 4 个 instrumentation 参数（`webdavUrl` / `webdavControlUrl` / `webdavNutstoreUrl` / `webdavNutstoreControlUrl`）。
- 本地：**不跑**。仓库规则禁止本地 `./gradlew`、`adb`、模拟器；所有结论以 CI 日志为准。
- 仪器化结果汇总：`app/build/outputs/androidTest-results/connected/**/TEST-*.xml`（AGP 放在子目录，必须递归找）。

## 数据流 / 生命周期

- **JVM 执行模型**：`@RunWith(RobolectricTestRunner::class)` + `@Config(sdk = [34])` + `@LooperMode(PAUSED)`。纯 JVM 类（`ContentSerializerTest`、`SyncConfigTest`、`SyncEngineTest`、`WidgetSizingTest`、`TlsPinningTest`、`sync/SyncWindowRetryTest`）刻意不加 Robolectric。
- **等待异步落定**：`ActivityTestSupport` 提供 `awaitEditorEnabled` / `awaitMainIdle` / `idleMain`，交替 `shadowOf(getMainLooper()).idle()` 与 `Thread.sleep`，因为读盘/写盘的 `withContext(Dispatchers.IO)` 续体要显式 idle 才执行。
- **JVM HTTP 路径**：`OkHttpWebDavClient` → `StubHttpServer`（真 `ServerSocket`）；断言的是桩收到的请求行/头/正文，而不是我们自己的分支。
- **TLS 路径**：`StubHttpServer(TlsFixtures.sslContext)` 起真 `SSLServerSocket` → 客户端握手 → `PinningTrustManager`；另一组用例绕过网络直接调 `checkServerTrusted`。
- **端到端链**：`run_webdav_e2e.sh` 起 8080（标准）与 8081（`--nutstore`）两台 `webdav_stub_server.py` → 轮询 `/__control__/count` 判就绪 → `settings put secure show_ime_with_hard_keyboard 1` → `connectedDebugAndroidTest`（模拟器经 `10.0.2.2` 访问）→ 打印两份请求日志作为「真的用了 PUT/MKCOL、没有读取动作」的实证 → 收截图 → 导出 `SyncRetry/SyncManager/SyncService/SyncNotifier` 相关 logcat。
- **桩服务器**：存储全在内存（files/etags/mtimes/collections + 可重入锁）；ETag 每次写入换新值；不发任何 3xx；`/__control__/*` 是无鉴权回环控制面（reset / log / count / file / etag / exists）；`--nutstore` 才打开三条非标准 409 行为，默认关以保证其它用例按 RFC 语义跑。
- **每用例隔离**：`SyncE2eInstrumentedTest` 用 `TestName` 派生各自的远端目录（`note-<方法名>`，目录本身由被测代码 `MKCOL`），用例之间不共享文件。
- **截图链**：`MainActivityEntryInstrumentedTest` 自己 `screencap` 并复制到 `/sdcard/Download/hellowidget-shots/`，脚本 `adb pull` 归档；`connectedAndroidTest` 结束后应用会被卸载，脚本因此先重装 debug 包再用 `monkey` 拉起兜底截图，「高刘海」条件靠 `cmd overlay enable ...cutout.emulation.tall`。
- **关于页截图走 uiautomator**：`AboutActivity` 与 `SettingsActivity` 都是 `exported=false`，`adb shell am start` 进不去；脚本先 `monkey` 拉起主界面 → 点 `moe.hellowidget:id/action_appearance` → 按实际 `wm size` 算坐标滚 10 次到设置页底部 → 点 `moe.hellowidget:id/helpButton` → `uiautomator dump` 断言存在 `resource-id="moe.hellowidget:id/about_version"` → 截图（浅色 / 深色各一张）。

## 依赖

- JVM：`junit 4.13.2`、`robolectric 4.17`；仪器化：`androidx.test.ext:junit 1.3.0`、`androidx.test:runner 1.7.0`、`junit 4.13.2`。均不进入发布包、不改变 minSdk。
- `app/build.gradle.kts` 的 `testOptions`：`unitTests.isReturnDefaultValues = true`（android.jar 方法返回默认值）、`unitTests.isIncludeAndroidResources = true`（Robolectric 需要真实布局/主题）、9 条 `--add-opens`（JSSE 服务端握手要反射 `java.net.InetAddress` 私有字段，缺则 `InaccessibleObjectException`）。
- CI 额外依赖：`python3`（桩服务器）、`adb`、`uiautomator`、`curl`（脚本的就绪轮询）。
- 测试专用资源：`app/src/test/resources/tls/test-server-cert.pem` 与 `test-server-key.pem`（不进 APK）。

## 不变量与坑

- **Robolectric 限制**（已踩过）：无法用 `AppWidgetHost` / `allocateAppWidgetId`（需系统签名权限）；未 attach 到窗口的 View，`performClick` 会投递到永不执行的 RunQueue —— 必须先 `buildActivity(...).setup()` + `setContentView` + `idle` 主 Looper；默认 `LooperMode.PAUSED`，必须显式 idle。
- **TLS 用例刻意不用 Robolectric**：同一套 `SSLServerSocket` 桩在 Robolectric 沙箱下握手后拿不到响应，改为纯 JVM 反而更真实；凭据留空，凭据编码由 `OkHttpWebDavClientTest` 覆盖。
- **禁止真实联网**：端到端只打仓库自带的 `webdav_stub_server.py`；JVM 侧只打 `StubHttpServer`。
- **时间断言固定 `Asia/Shanghai`**：否则 CI 机器时区会让文件名格式断言漂移。
- **警惕循环论证**：不要用被测函数的返回值（或同一份 mock 状态）证明同一件事；本仓库历史上出现过一次（用注入读失败状态下的 `ContentStore.read()` 断言磁盘未变）。
- **无参数即跳过**：`SyncE2eInstrumentedTest` 在 `webdavUrl` / `webdavControlUrl` 缺失时 `assumeTrue` 整体跳过，所以「21 条、skipped=0」本身就是 CI 真的传了参数的证据；`SyncNutstoreQuirkE2eInstrumentedTest` 同理依赖 `--nutstore` 桩。
- **仪器化跑的是 debug 包**，release 包（R8 + 资源收缩）由 `release-smoke` 单独覆盖，不能拿「debug 绿了」推 release。
- **关于页用例保持 +4**：新增关于页能力时同步加用例，别把四条拆成更多或合并。
- 用例数量变化写进 CHANGELOG，数字以 CI 日志的 `tests=... skipped=0 failures=0 errors=0` 为准。

## 已知问题 / 待验证

已知问题（均有注释或 CHANGELOG「边界」出处）：

- 桌面小组件的真实渲染与点击投递在 CI 里无法观测（`AppWidgetHost` 需系统签名权限）；`WidgetBehaviourTest` 只能把契约拆成「布局几何」与「RemoteViews 组装」两半来钉。
- `WidgetSizingTest` 只读源码里 `widget_info.xml` 的声明值，launcher 的格子折算与拖拽下限不在测试内。
- IME 用例依赖 `show_ime_with_hard_keyboard 1`：不设它时 API 36 镜像软键盘不显示、ime inset 恒为 0，表现为「输入法看起来正常但用例假失败」（v8.0 实测 API 35 `pIme=294` 通过 / API 36 `pIme=0` 失败）。
- 仪器化只在 API 36 跑；API 34 档已取消，其「未强制边到边 + 显式 `enableEdgeToEdge()`」路径仅由 Robolectric 的 `@Config(sdk = [34])` 覆盖；API 35（Android 15）档在 v8.8.3 移除，失去 Android 15 真机运行时的独立信号。

待验证 / 必须真机验收：

- **真机验收项**：桌面添加 / 缩放 / 拖拽小组件、文字下方空白真的能点开应用、`MY_PACKAGE_REPLACED` 后字号立即刷新、像素级配色与顶栏观感、通知栏失败通知的真实可见性、关于页 WebView 在真机上的排版与外链跳转。验法：安装 CI 产物 release APK，按 CHANGELOG 该版本的「边界」段落逐条走。
- **真实 Android 的 TLS 栈**：CI 端到端走的是明文 `http`，`TlsPinningTest` 是 JVM 的 SunJSSE；真机 / 仪器化下自签名证书与指纹确认流程未被自动化覆盖。验法：真机连自建 NAS 的自签名 HTTPS 地址，走一遍「待确认→确认→再次上传」。
- **API 36 的 release 包**：run 50028722638 的 `release-smoke` API 36 通过；真机像素观感仍是独立项。
- **截图的像素断言**：顶栏白字/图标的像素计数在容器里通过，但真实渲染图的观感仍需人眼复核归档产物。
