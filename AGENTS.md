# AGENTS.md — 在本仓库工作的规则

本文件写给**在本仓库里工作的编码 agent**。它记录的是项目维护者（用户）与本项目长期协作中形成的硬性规则、流程与踩坑经验。

优先级：**用户当前的明确指令 > 本文件 > README.md**。本文件与 README 冲突时以本文件为准（典型例子：README 有「本地构建」章节，那是写给人类开发者的，**不构成对 agent 的本地构建许可**）。

规则若已过时（例如用户解除了某条限制），**先改本文件，再改行为**；不要一边违反一边在本文件之外解释。

---

## 0. 知识层与阅读顺序（先读这里）

本仓库把「AI 的记忆」放在 `.agents/`，与产品代码解耦：`MODULES.md` 是模块索引，`maps/` 是「现在如何运作」，`decisions/` 是「为什么这样设计」。`AGENTS.md` 只保留硬规则；事实与取舍不在这里重复。

**任何改动前：**

1. 查 [`.agents/MODULES.md`](.agents/MODULES.md)，把要动的文件映射到模块 ID；
2. 只读对应模块的 `maps/<id>.md` 与 `decisions/<id>.md`，**不要**加载无关模块；
3. 地图答不出具体问题时才展开源码，问题答完即停；
4. 对要改的文件跑 `git log --oneline -10 -- <path>`，必要时看提交里的 `MODULE:` 决策块；
5. 已确认、尚未修复的事项看 [`docs/TODO.md`](docs/TODO.md) —— 它是计划，不是现状。

**完成任务后：** 行为变了就刷新地图（按 `.agents/skills/map-module/SKILL.md`）；设计取舍变了就追加决策（`distill-module`）；非琐碎提交按 `commit-context` 写 `MODULE:` 决策块。地图过期又没时间刷新时，必须在回复与提交里明确说「地图已过期」，不要假装它还是准的。

`.agents/skills/` 下的三个技能已能被 DSH 自动发现（2026-12-05 实测）；其他 agent 工具不保证自动注册，按路径读取即可。

---

## 1. 项目速览

| 项 | 值 |
|---|---|
| 应用 | `moe.hellowidget`：文本编辑器 + 桌面小组件；可选 WebDAV **单向上传**（不下载、不比对、无冲突） |
| 工程 | 单模块 `:app`，Kotlin + View 体系（无 Compose） |
| 工具链 | AGP **9.4.1**（内置 Kotlin / KGP 2.2.10）、Gradle **9.6.0**（wrapper 固定）、CI 用 **JDK 21**、字节码目标 **17** |
| SDK | compileSdk **36** / targetSdk **36** / minSdk **24** |
| 网络 | 运行时唯一网络库 **OkHttp 5.4.0**，全部在 `app/src/main/java/moe/hellowidget/sync/` |
| 存储 | 正文：DataStore（`filesDir/user_content.dat`）+ CRC32；配置：`hello_prefs`（SharedPreferences） |
| 版本号 | **唯一来源** `gradle.properties` 的 `hellowidget.versionName` / `hellowidget.versionCode` |
| 发版 | push `main` → 纯文档 push 只跑 `quality`，其余跑全量校验；仅改动含非文档、非 `.github/` 文件才发布 GitHub Release（tag 由 versionName 派生） |
| 许可证 | **MIT**。设计上参考过 GPL-3.0 项目（Fossify Notes），但**不得复制其代码/资源/文案** |
| 唯一测试者 | 用户本人。CI 能覆盖的在 CI 验，覆盖不了的要明确写「需真机验收」 |

---

## 2. 铁律（违反即返工）

1. **不在本地编译、跑测试、开模拟器**（用户明确要求：能上云的编译调试一律走 GitHub Actions）。
   允许的本地操作只有：读代码、`git`、`grep`/`git grep`、`android docs`、以及**只读**的产物检查（`aapt2 dump`、`apksigner verify`、`unzip -l`、`gh run view` 等）。
   **不要**执行 `./gradlew ...`、`sdkmanager`、`adb`、emulator（除非用户当轮明确要求）。
2. **Android 平台问题只用 `android docs` 查**（见 §3），不要凭记忆回答 API 行为，也不要拿网页搜索结果替代官方文档。
3. **先有证据再加代码**：每个改动必须能追溯到「用户的明确要求 / CI 抓到的真实失败 / 审计报告里的事实」。**不做预防性加固、不假设性加分支**。
4. **只做被要求的事**：不顺手加功能、不顺手重构无关代码、不为「更规范」改别人没让改的东西。本仓库历史上专门有过一版（v8.3.0）是**删掉自己乱加的功能**。
5. **版本号只改 `gradle.properties` 两行**；tag / Release 标题 / APK 元数据全部由它派生，禁止手工建 tag 或手改 Release。
6. **不新增权限、不新增依赖**。确有必要时：先说明证据与代价并征得用户同意；新增依赖前必须核对 AAR 元数据的 `minCompileSdk`（本项目卡在 36，见 §10）。
7. **CI 是唯一事实来源**：没跑通对应 CI job 之前，不得声称「已修复 / 已验证」。
8. **不提交**：`.qa-tmp/`、`local.properties`、`*.keystore`、构建产物、任何 secret。不把 secrets echo/打印进日志。
9. **双语文案必须同步**：`app/src/main/res/values/strings.xml` 与 `values-en/strings.xml` 的**键集合必须一一对应**；条目数不写死，`check_knowledge.py` 会比对。
10. **不要删除/改写 `CHANGELOG.md` 的历史条目**（尤其是「边界」与「刻意没做」段落，它们是后人的证据）。
11. **禁止把工具缓存 / 中间产物放 `/tmp`**。本环境的 `bash` **每条命令相互独立，`/tmp` 不保留**（实测：上一条命令写进 `/tmp` 的文件，下一条命令就找不到了）。而 `android docs` 首次会下载约 **290MB**（CLI 运行时 bundle + 知识库），缓存若落在 `/tmp` 就等于**每次调用都重下一遍，纯烧流量**。
    需要可写 HOME 的工具，**只对该条命令**临时指定 HOME，缓存落在工作区的 gitignored 目录 `.android-user/`：
    ```bash
    HOME=$PWD/.android-user android docs search "app widget collections"
    ```
    **不要 `export HOME`** —— 那会把后续所有命令的 HOME 一起改掉（`gh` 认证、git 全局配置、Gradle 缓存都会跟着漂）。其它工具的缓存同理放工作区（如 `gh` 用 `XDG_CACHE_HOME=$PWD/.qa-tmp/ghcache`），下载的 APK / 日志 / 中间文件放 `.qa-tmp/`，**一律不要用 `/tmp`**。
12. **多机维护：动手前先 `git fetch origin` 并比较 `origin/main`**。本项目在多台机器上同时维护，本地 `main` 可能落后于远端；禁止在旧基线上改完就直接合并 / 发版。先 `git fetch origin`，把工作分支 rebase 到 `origin/main`（或明确合并），再重新跑 CI。推送 `main` 之前再 fetch 一次，确认没有新提交。

---

## 3. 用 `android docs` 查 Android 文档

**Android 平台问题只用 `android docs` 查**：API 行为/弃用/版本门控、Manifest 属性语义、权限、JobScheduler / 前台服务 / insets / 小组件 / DataStore 等机制，不要凭记忆或网页搜索代替。

- 命令、只读 HOME、缓存位置：见 [`docs/agent-environment.md`](docs/agent-environment.md)。
- 结论要写进代码注释（附 `kb://` 路径或官方文章标题），不要只写「官方文档说」。
- 纯 Kotlin 语法、项目内部业务逻辑、KDoc 已记录的既有决策**不用查**。

---

## 4. CI 工作流

`changes` job 在所有事件运行并判断改动类型；下表列其余 job。

| 分支 | 行为 |
|---|---|
| push `qa/**` | 纯文档：只跑 `quality`；其余：`quality` + `build` + `instrumented`(API 36) + `release-smoke`(API 36)，**不发版** |
| push `main` | 纯文档：只跑 `quality`；其余：上面全部校验；仅改动含非文档、非 `.github/` 文件时才追加 `release`（tag = `v<versionName>`） |
| PR / `workflow_dispatch` | 跑 `quality` + `build` + `instrumented` + `release-smoke`；`release` 不跑（fork 无 secrets 时 release 包未签名，流程不失败） |

日常循环：

```bash
git fetch origin
git switch -c qa/<主题> origin/main
# 改代码 / 测试 / 文档
git commit -m "..."                 # 非琐碎提交按 .agents/skills/commit-context 写决策块
git push -u origin HEAD
gh run list --branch qa/<...> --limit 5
```

- `quality` 还会跑 `tools/check_knowledge.py`（结构/链接/地图预算/双语键集合/源码路径覆盖）与 `tools/check_commits.py`（新提交决策块）；结构或提交不合规会直接红。
- **失败时**读 job 日志定位根因；只取失败附近的片段，不要把整份日志或无关 job 的输出拉进上下文；区分产品缺陷与测试写错；修因，不删断言、不放宽 CI。
- **等 CI 用长等待，不要按分钟轮询**：每个模型步都会重带完整上下文，反复 `sleep 55; gh run view` 是纯烧上下文。优先 `gh run watch <run-id> --exit-status --compact` 一次等到终态；若超过命令超时，就放后台并用长超时 `job_output(wait=true)` 等待。终态后再用**一次**批量命令取 jobs、测试统计、Release 与 APK 证据。
- **变更门控**：`changes` job 在 push 上对比 `event.before..HEAD`。全部改动为 `*.md` / `LICENSE` / `docs/` / `.agents/` 时 `docs_only=true`：只跑 `quality`（+ `changes` 自身），`build` / `instrumented` / `release-smoke` / `release` 全跳过。`.github/` 不算纯文档（仍跑全套校验）但 `publish_release=false`；只有含 app / 构建输入变化才允许发布。`quality` 永远运行。
- 流水线细节与关于页门禁见 [`.agents/maps/build.md`](.agents/maps/build.md)；发布步骤见 §5。

---

## 5. 发布清单（每次发版）

1. 改 `gradle.properties` 的 `versionName` / `versionCode`（唯一来源）。
2. `CHANGELOG.md` 顶部新增条目：**起因 / 改动 / 证据 / 边界**（该文件每条版本是一整行超长文本；读写用 §10 的定点方式，不要整段打印）。
3. `README.md` 的「当前版本」与受影响特性；相关 KDoc / XML 注释。
4. 更新 `.agents/maps/` 与 `.agents/decisions/`（行为或取舍变了就必须动）。
5. push `main`：纯文档 push 只等 `quality`；其余改动等 `quality` / `build` / `instrumented`(API 36) / `release-smoke`(API 36) 全绿，且改动含非文档、非 `.github/` 文件时还要等 `release` 全绿。release 会先跑 `check_release_version.py`，核对 Release 与 APK（版本、签名、about assets）。
6. 汇报：改了什么、没做什么、边界、需要真机验收的步骤。

签名、APK 门禁与 CI 细节见 [`.agents/maps/build.md`](.agents/maps/build.md)。

---

## 6. 测试规则

- **修 bug 先补能复现的断言**，再修到绿；断言行为不锁实现，警惕循环论证。
- 仪器化只在 CI 模拟器（API 36）；测试禁止真实联网（用 `webdav_stub_server.py`）。
- 时间断言固定 `Asia/Shanghai`；用例数以 CI 日志 `tests=... failures=0 errors=0` 为准。
- Robolectric 限制、关于页 4 条仪器化用例、E2E 参数等细节见 [`.agents/maps/qa.md`](.agents/maps/qa.md)。

---

## 7. 代码与文案约定

- Kotlin，4 空格缩进；可见性最小化（`private` / `internal`）。
- **安全关键逻辑单独成文件 + 完整 KDoc**（例：`sync/TlsPinning.kt`）。
- **注释用中文，写「为什么 / 证据 / 边界」**，而不是复述代码在做什么；历史踩坑注释不要删。
- 所有用户可见文案进 `strings.xml` 双语；中文 Kotlin 字符串里用「」而不是直引号（aapt2 对撇号敏感）；KDoc 里避免出现 `*/*`（会破坏块注释）。
- 不新增全局可变单例（`ContentStore` / `SyncManager` 是既有例外）。
- 不引入 WebView / JS 桥（v8.6.0 的关于页是用户明确要求的唯一离线 WebView 例外：禁 JavaScript/文件/网络，不注册 JS 桥）；新增组件默认 `exported="false"`，需要跨进程暴露的必须配签名级权限；`PendingIntent` 一律 `FLAG_IMMUTABLE`。
- 改动前先读目标文件的 KDoc —— 本仓库大量设计决策（含「为什么不这样做」）都写在那里。

---

## 8. 安全与网络不变量（不得回退）

这些是历次审计与真机取证定下来的语义，改动任何一条都需要用户明确同意，并在 CHANGELOG 里写清代价：

- **无条件 `PUT`**：不带任何 `If-Match` / `If-None-Match` / `If-*-Since`；每次上传写**新文件**（历史天然保留）。
- **绝不跟随跳转**（`followRedirects=false`）：防止 Basic 凭据被 302 带去第三方域名。
- **TOFU 证书固定「只增不减」**：系统信任锚永远先校验，用户确认的指纹只是**额外**放行；不得改成「信任所有证书」。
- **绝不并发 `PUT`**（单飞 + 合并）；**要不要发请求只由「目标身份 + 内容哈希」决定**（目标变化会清空上传基线）；**只有失败才有重试间隔**。
- **保存即尝试上传；打开应用只读盘**（不检测、不联网）。
- **口令不得出现在日志 / Toast / 状态区 / 通知**（错误详情必须先 `sanitize`）。
- **明文 http 的风险提示必须保留**（其为自建 NAS 刻意支持）；「信任用户 CA」也是刻意配置 —— 不要以「更安全」为由收紧到让用户连不上自己的服务器。
- **备份规则就是「到底备份了什么」的可审计清单**（`backup_rules.xml` / `data_extraction_rules.xml`），改它必须同步 UI 说明、README、CHANGELOG。
- 依赖升级/安全评估：涉及网络层时，用公开漏洞库（OSV API、Snyk、GitHub Advisory）核对**精确版本**，把查询结论写进报告；不要凭「版本号看起来旧」下判断。

---

## 9. 许可与外部参考

- 本项目 **MIT**（`LICENSE`）。**可以**阅读 GPL 项目的公开源码做设计对比；**不可以**复制其代码、资源、文案、布局。实现依据以 Android 官方文档为准，并在注释里标注来源。
- 新增第三方资源必须更新 `THIRD_PARTY_NOTICES.md`。

---

## 10. 常见坑（跨模块）

- **不要用 `META-INF/CERT*` 判断 APK 是否已签名**：minSdk 24 起 AGP 默认关闭 v1 签名，必须 `apksigner verify`。
- **AGP 9 内置 Kotlin**：不要加 `org.jetbrains.kotlin.android` 插件或 `kotlinOptions{}`；升级依赖前先读 AAR 的 `minCompileSdk`（`core-ktx 1.19.x` / `okhttp-android 5.5.x` 要求 compileSdk 37）。
- **仪器化跑 debug、发布跑 release**：别把 debug 绿当成可发版；`release-smoke` 不可省。
- **小组件字号不要直接传 SP**：应用侧算 px + `COMPLEX_UNIT_PX`；包更新后靠 `MY_PACKAGE_REPLACED` 刷新。
- **`CHANGELOG.md` 每个版本是一条超长单行**：不要 `sed -n '1,80p'` 读多行，也不要把 `CHANGELOG.md` 放进全仓 `grep -R`；一条旧版本就可能有几万字符。只取目标版本行并用 `cut -c` 截断（行号可用 `grep -n '^- \*\*v<版本>\*\*' CHANGELOG.md | cut -c1-160` 找），写入用脚本/编辑在顶部插入；全仓搜索加 `--exclude=CHANGELOG.md`。
- 环境/缓存/`android docs` 的坑见 [`docs/agent-environment.md`](docs/agent-environment.md)；模块级坑见对应 `maps/<id>.md`。

---

## 11. 汇报格式（用户偏好）

- 中文；**先结论，后证据**。
- 给可复核的证据：CI run id、失败 job/用例名、`tests=...` 数字、日志关键行、APK 哈希/签名。
- **失败了就如实说**（哪一轮、哪个用例、为什么），不要隐瞒或粉饰；本仓库的 CHANGELOG 里记录过多起「CI 抓到了我的错误」的案例。
- 明确区分：**已验证**（CI 跑过）/ **无法验证**（需用户真机，例如 launcher 拖拽、像素级效果）。
- 不夸大：没做的事说没做（「刻意没做」是 CHANGELOG 的固定段落）。

---

## 12. 关键文件索引

- **模块与路径**：`.agents/MODULES.md`（唯一索引）
- **现状**：`.agents/maps/`；**取舍**：`.agents/decisions/`
- **文档总索引**：`docs/README.md`；**历史证据**：`CHANGELOG.md` + `docs/reports/`
- **版本号**：`gradle.properties`；**CI**：`.github/workflows/build.yml`

---

## 13. 知识层维护（`.agents/`）

结构：`MODULES.md` 是索引；`maps/<id>.md` 是现状；`decisions/<id>.md` 是取舍；`skills/` 是操作手册。三者与产品代码解耦，**不参与编译**。

- **行为变化** → 刷新对应地图。只做定点刷新时写 `Maintained: <日期>` 并注明「未全量复核」，不要改 `Verified` 假装全量复核过。
- **设计取舍变化** → 追加决策快照；替代旧决策时写 `SUPERSEDES`，**不改写旧条目**。
- **地图规则**：不写 `path:line` 行号；不写版本演进史；「已知问题」只写代码注释/TODO/测试/CHANGELOG「边界」里明确存在的；单份地图 ≤ ~40 KB / 500 行，超了拆模块而不是压缩到失真。
- **提交**：非琐碎改动按 `.agents/skills/commit-context/SKILL.md` 在提交正文写 `MODULE:` / `WHY` / `ALTERNATIVES` / `CHOSEN` / `TRADEOFFS` / `RISKS`；纯 typo/注释/≤5 行改动可省略。
- **地图过期**：必须在回复与提交里明确写「地图已过期」，不能假装它还是准的。
- **冲突处理**：硬规则以本文件为准；模块事实以 `maps/` 为准，但**代码与地图冲突时以代码为准**，并立即刷新地图、在提交里说明旧断言错在哪。
- **自检**：改完跑 `python3 tools/check_knowledge.py`；提交前跑 `python3 tools/check_commits.py <base> HEAD`。两者都在 CI 的 `quality` job 里，不能靠人记得。
- **登记**：新增/合并/拆分模块必须同步改 `MODULES.md` 与本文件 §12/§13。

---

*本文件随项目规则演进而更新。修改前先确认用户意图；改完把「为什么改」写进提交说明。*
