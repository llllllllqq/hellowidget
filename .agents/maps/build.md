# build Map

> 静态现状快照，不是决策历史。决策见 `.agents/decisions/build.md`。
> Verified: 2026-12-05
> Maintained: 2026-12-20（未全量复核：新增 Dependabot 版本更新配置）

## 职责

- 唯一 CI 流水线：`.github/workflows/build.yml`。编译、静态检查、JVM 单测、仪器化测试、release 冒烟、发版全部在 GitHub Actions 完成；本地不做构建。
- 单模块 Gradle 工程（`:app`，Kotlin + View 体系），AGP **9.4.1**、Gradle wrapper **9.6.0**、JDK **21**（CI 所有 job）、字节码目标 **17**。
- SDK：compileSdk 36 / targetSdk 36 / minSdk 24。
- 版本号治理：`gradle.properties` 的 `hellowidget.versionName` / `hellowidget.versionCode` 是唯一来源，APK 元数据、Release tag、Release 标题全部由它派生。
- 构建期生成「关于页」离线资产（`assets/readme.html` + `assets/readme.md`），并在 APK 层做门禁。
- 签名与发布：release APK 仅在 keystore 与三个口令齐备时签名；只有 push `main` 才发布 GitHub Release。

## 关键类型（关键任务 / 配置）

| 名称 | 位置 | 作用 |
|---|---|---|
| `com.android.application` 9.4.1 | `build.gradle.kts`（根） | 唯一插件，`apply false`；AGP 9 内置 Kotlin（KGP 2.2.10），**不声明** `org.jetbrains.kotlin.android` |
| Gradle wrapper 固定 9.6.0 | `gradle/wrapper/gradle-wrapper.properties` | CI 只从 committed wrapper 取 Gradle（`gradle/actions/setup-gradle`） |
| Dependabot 版本更新 | `.github/dependabot.yml` | 每周检查 `gradle`（根目录，含 `app/build.gradle.kts` 与 wrapper）和 `github-actions`（`build.yml`）的新版本并开 PR；只按版本号判断，不判断 `minCompileSdk`，不自动合并 |
| `android {}` | `app/build.gradle.kts` | namespace `moe.hellowidget`、SDK 版本、版本号读取、viewBinding、签名、R8、compileOptions、testOptions |
| `GenerateAboutAssets`（`DefaultTask`） | `app/build.gradle.kts` | 以 `ProcessBuilder` 调 `python3 tools/md2html.py`（可用 `PYTHON` 环境变量覆盖解释器），产出 `build/generated/aboutAssets/<variant>/readme.html` 与 `readme.md` |
| `androidComponents.onVariants` | `app/build.gradle.kts` | 逐变体注册 `generate<Variant>AboutAssets`，用 `variant.sources.assets?.addGeneratedSourceDirectory(...)` 挂接 |
| `tools/md2html.py` | 仓库根 `tools/` | 纯标准库 Markdown→自包含 HTML 转换器，带自检（h2/代码块/表格行数、禁 `<img>/<script>`） |
| `check_about_assets.py` | `.github/scripts/` | 直接检查**release APK**：`AboutActivity` 必须 `exported=false` 且无 intent-filter；assets 完整性 |
| `check_knowledge.py` | `tools/` | 结构自检：模块注册/地图/决策/技能/相对链接/地图预算/双语键集合/源码路径覆盖；有 error 退出 1 |
| `check_commits.py` | `tools/` | 新提交自检：非 merge/非纯文档/净变更 >5 行必须有 `MODULE:` 与五段决策字段 |
| `release_smoke.sh` | `.github/scripts/` | 把要发布的 release APK 装进模拟器（API 36，各 job 一次）：安装→启动→轮询进程/前台→无 FATAL→截图 |
| `check_release_version.py` | `.github/scripts/` | release job 前置门禁：`versionCode` 必须大于所有历史 `v*` tag；当前 tag 已存在时必须指向 HEAD |
| `run_webdav_e2e.sh` | `.github/scripts/` | 编排两台 Python WebDAV 桩服务器 + `connectedDebugAndroidTest` + IME 开关 + 截图 |
| `webdav_stub_server.py` | `.github/scripts/` | 零第三方依赖的 WebDAV 替身，`--nutstore` 模拟坚果云非标准 409 |
| `libs.versions.toml` | 不存在 | 无版本目录，依赖版本全部内联在 `app/build.gradle.kts` 并附选型注释 |

## 入口（触发方式）

- `push` 到 `main`、`push` 到 `qa/**`、`pull_request` → `main`、`workflow_dispatch`。
- Dependabot 版本更新：`.github/dependabot.yml` 每周扫描一次 Gradle 与 GitHub Actions；它只开 PR，不直接改 main，PR 仍由 CI 验证后人工合并。漏洞告警/安全更新由仓库设置 Automatic dependency submission 与 Dependabot security updates 负责，不由该文件控制。
- 并发控制：`concurrency.group = build-<workflow>-<ref>`，`cancel-in-progress: true`。
- 权限：全局 `contents: read`；仅 `release` job 单独申请 `contents: write`。
- Job 组成：`changes`（变更分类）、`quality`、`build`、`instrumented`（矩阵 `[36]`）、`release-smoke`（矩阵 `[36]`）、`release`。
- 触发差异：`changes` 在所有事件运行；纯文档 push（全部改动为 `*.md` / `LICENSE` / `docs/` / `.agents/`）令 `docs_only=true`，只保留 `quality`，`build` / `instrumented` / `release-smoke` / `release` 跳过；`.github/` 改动不算纯文档（仍跑全套校验）但 `publish_release=false`；`main` push 且改动含非文档 / CI 文件才允许 `release`；PR 因无 secrets 产出未签名 release 包，流程不失败。

## 数据流 / 生命周期（CI 流水线）

```
changes ──┬─→ quality（所有事件；纯文档 push 也只跑它）
          ├─→ build ──→ release-smoke（docs_only != true）
          ├─→ instrumented(36)（docs_only != true）
          └─→ release（仅 push main 且 publish_release == true；仍需 quality/build/instrumented/release-smoke 全绿）
```

- `quality`：解析 runner 自带 SDK（写 `local.properties` 的 `sdk.dir`）→ `./gradlew --version` → `python3 tools/check_knowledge.py` → `python3 tools/check_commits.py <base> HEAD` → `:app:lintDebug` → `:app:testDebugUnitTest`（Robolectric 运行时从 Google 的 Maven Central 镜像拉 `android-all-instrumented`，避开 `repo1.maven.org` 对 hosted runner 的 429）→ 打印 Lint 严重度/规则统计与 `tests=/skipped=/failures=/errors=` → 上传 `quality-reports`。
- `build`：`secrets.KEYSTORE_BASE64` 解到 `$RUNNER_TEMP/hello-release.keystore`（不进工作区）→ `assembleDebug` → `assembleRelease` → `python3 .github/scripts/check_about_assets.py <release apk>` → 清理 keystore → `aapt2 dump badging` 留证 → 上传 `apks`。
- `release-smoke`：`needs: [build, changes]`、`if: needs.changes.outputs.docs_only != 'true'` → 下载 `apks` → 放开 `/dev/kvm` → 模拟器 **API 36** 执行一次 `release_smoke.sh` → 上传 `release-smoke-api<API>/` 截图。
- `instrumented`：矩阵 **API 36**，`fail-fast: false`；放开 KVM → 模拟器执行 `run_webdav_e2e.sh`；脚本内先起 8080（标准 WebDAV）与 8081（`--nutstore`）两台桩服务器，再 `settings put secure show_ime_with_hard_keyboard 1`，然后 `./gradlew :app:connectedDebugAndroidTest` 并传四个 instrumentation 参数（`webdavUrl` / `webdavControlUrl` / `webdavNutstoreUrl` / `webdavNutstoreControlUrl`，模拟器侧均为 `10.0.2.2`）；随后打印两台桩的请求日志、`adb pull` 测试自拍截图、补拍顶栏与「高刘海」截图、`uiautomator` 走查关于页截图、导出同步相关 logcat。
- `release`：`if` 要求 `github.event_name == 'push' && github.ref == 'refs/heads/main' && needs.changes.outputs.publish_release == 'true'`，`needs: [changes, quality, build, instrumented, release-smoke]`（`fetch-depth: 0` 以读取历史 tag）；`changes` 在 push 上对比 `event.before..HEAD`：改动全为 `*.md` / `LICENSE` / `docs/` / `.agents/` 时 `docs_only=true`、跳过构建与测试；含 `.github/` 改动时 `docs_only=false`（跑全套校验）但 `publish_release=false`；含 app/构建输入才 `publish_release=true`；用 `sed` 从 `gradle.properties` 读出 `versionName`/`versionCode`，tag=`v<versionName>`，标题 `HelloWidget v<versionName>`；先跑 `python3 .github/scripts/check_release_version.py`（versionCode 递增 + tag 不被旧提交占用），再 `apksigner verify --print-certs` 校验签名并把证书 SHA-256 与 `vars.RELEASE_CERT_SHA256`（未配置时回退当前证书）比对，最后 `softprops/action-gh-release` **只上传 `dist/**/app-release.apk`**（debug 包只留在 workflow artifact `apks`，不作为发行物），`generate_release_notes` 与 `make_latest` 均开启。
- 关于页生成链：`README.md` + `LICENSE` + `THIRD_PARTY_NOTICES.md` + `PRIVACY.md` → `GenerateAboutAssets` → `tools/md2html.py` → `build/generated/aboutAssets/<variant>/` → `mergeAssets` → APK 内 `assets/readme.html`、`assets/readme.md`。

## 依赖

- 仓库源：`settings.gradle.kts` 用 `RepositoriesMode.FAIL_ON_PROJECT_REPOS`，仅 `google()` + `mavenCentral()`（插件仓库另加 `gradlePluginPortal()`）。
- 运行时依赖（全部内联版本）：`appcompat 1.8.0`、`datastore-core 1.2.1`、`lifecycle-runtime-ktx 2.11.0`、`activity-ktx 1.13.0`、`core-ktx 1.18.0`、`okhttp 5.4.0`。
- 测试依赖：`junit 4.13.2`、`robolectric 4.17`、`androidx.test.ext:junit 1.3.0`、`androidx.test:runner 1.7.0`。
- 构建机外部依赖：`python3`（生成关于页；`GenerateAboutAssets` 默认 `python3`，可用 `PYTHON` 覆盖）、`aapt2`（门禁脚本从 `ANDROID_HOME` 的 build-tools 里找，按数字版本排序）。
- 版本上限硬约束：`core-ktx 1.19.x` 与 `okhttp-android 5.5.x` 的 AAR 元数据要求 `minCompileSdk=37`，本项目卡在 36。

## 不变量与坑

- 版本号只改 `gradle.properties` 两行；不要手建 tag、不要手改 Release。
- 不要给 `app/build.gradle.kts` 加 Kotlin 插件或 `kotlinOptions{}`——AGP 9 内置 Kotlin 与其新 DSL 不兼容。
- 不要开启 `android.enableJetifier`（会改写第三方字节码，遇 Java 21 class 直接崩）。
- `app/src/main/assets/` **不存在**：`readme.html` / `readme.md` 是构建产物，不得手写、不得提交。
- AGP 9 的生成资产必须走 `variant.sources.assets?.addGeneratedSourceDirectory(...)`；旧的 `android.sourceSets` 不接受 Provider。
- 签名是**条件启用**：`HELLOWIDGET_KEYSTORE`（或根目录 `hello-release.keystore`）+ `KEYSTORE_PASSWORD` + `KEY_ALIAS` + `KEY_PASSWORD` 四者齐备才设 `signingConfig`，否则产出未签名包。
- fork PR 的未签名包：`release_smoke.sh` 用 `apksigner verify` 判定后跳过（exit 0），`release` job 不在 PR 上运行，所以不会因此变红。
- `release_smoke.sh` 的「跳过」判据与 `release` job 的「必须有签名包」判据必须一致，都基于 `apksigner`，不能看 `META-INF/CERT*`（minSdk 24 起 AGP 关闭 v1 签名）。
- `release` job 的版本门禁必须在发版前跑；它只读 git tag 与 `gradle.properties`，不联网。`check_about_assets.py` 的 aapt2 必须按版本号排序（`9.x` 不能排在 `36.x` 后面）。
- `android-emulator-runner` 的 `enable-hw-keyboard: false` 是空操作；软键盘真正靠脚本里的 `show_ime_with_hard_keyboard 1`。
- 仪器化跑的是 **debug** 包，发布的是 **release** 包（R8 + 资源收缩）；`release-smoke` 因此不可省略。
- **模拟器只在 API 36 跑（v8.8.3）**：API 36 是 targetSdk 所在档，覆盖预测性返回、强制边到边、IME insets 等；API 35（Android 15）档已移除，代价是失去 Android 15 真机运行时的独立信号（强制边到边在 36 同样覆盖，`dataSync` 6h 上限不适用于本应用——API 34+ 已用 `shortService`）。两档原本并行，删除 35 档主要节省 runner 时间（每次少一个约 4 分钟的模拟器 job），墙钟只受最慢 job 影响。
- `check_about_assets.py` 的阈值与 `AboutInstrumentedTest` 的断言是两套独立检查（APK 层 + 设备层），改一处要同步另一处。
- `md2html.py` 自检失败会让 `GenerateAboutAssets` 抛 `GradleException`，即 `assembleRelease` 直接失败。
- `check_knowledge.py` 只保证结构自洽（索引/标题/链接/预算/双语键集合/路径覆盖），不能证明地图内容正确；内容仍以代码为准。
- `.gitignore` 只忽略根 `/build/` 与 `/app/build/`；不要写成无锚点的 `build/`，否则未来 `.agents/maps/build/` 会被吞掉。

## 已知问题 / 待验证

已知问题（均有代码注释 / CHANGELOG「边界」出处）：

- `release_smoke.sh` 顶部注释明写「已知不覆盖：桌面小组件的 RemoteViews 真实渲染（需要真实 launcher 宿主，留作后续）」。
- 关于页是**构建时快照**：README / 许可证 / 隐私声明改动后必须重新构建发版才进入 APK（CHANGELOG v8.6.0「边界」）。
- README 顶部的远程徽章在构建期被 `md2html.py` 删除，关于页里看不到图（关于页 WebView `blockNetworkLoads=true`；应用声明 `INTERNET` 仅用于 WebDAV 上传）。
- `md2html.py` 只覆盖注释里列出的语法子集，遇到不支持的 Markdown 是**静默跳过**；真正的兜底是它的计数自检（h2 / 代码块 / 表格行）。
- 无版本目录（`gradle/libs.versions.toml` 不存在），依赖版本内联在 `app/build.gradle.kts`；Dependabot 每周开版本更新 PR，但它不判断 `minCompileSdk`，升级时仍要按 CI 与 AAR 元数据人工核对（`core-ktx 1.19.x` / `okhttp-android 5.5.x` 需要 compileSdk 37）。

待验证（写清验什么、怎么验）：

- **`check_release_version.py` 只在 main 的 release job 运行**：qa 分支不跑该 job；本地在 8.7.0/47 上可单独跑通，但「tag 冲突 / versionCode 回退在 CI 里会红」仍由 main 的 release job 证明。
- **`GenerateAboutAssets` 的 `PYTHON` 覆盖**：CI 默认 `python3` 路径已通过（run 47595067605 的 build job）；特殊环境用 `PYTHON` 覆盖的路径未验证。
- **`release_smoke.sh` 的进程/前台轮询**：run 50028722638 的 API 36 腿输出「进程存活 / MainActivity 已进入前台 / 无 FATAL」；慢 runner 的极端时序仍只能靠后续运行观察。
- **API 36 release 包**：run 50028722638 的 `release-smoke` API 36 通过（该 qa run 的版本元数据是 8.8.2/50，因为版本号在随后 docs 提交才升到 8.8.3/51）；8.8.3 发版时由 main 的 release job 再验证一次。
