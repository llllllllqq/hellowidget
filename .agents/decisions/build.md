# build Decisions

> 快照，真相源是 git 历史与 `CHANGELOG.md`。新决策追加，不改写历史。
> Last distilled: 2026-12-20 (v8.8.5 之后)

## 约束索引

- **D1** — 版本号唯一来源是 `gradle.properties` 的两行；tag / Release / APK 元数据全部由它派生（v7.x）
- **D2** — **不在本地编译、跑测试、开模拟器**；能上云的编译调试一律走 GitHub Actions（用户明确要求）
- **D3** — CI 是唯一事实来源：`quality → build → instrumented(API 35/36) → release-smoke → release(main)`（v7.1 起逐步形成）
- **D4** — 关于页资源在构建期由 `tools/md2html.py` 生成，经 AGP 9 变体 API 挂进 assets（v8.6.0）
- **D5** — release 签名只在 keystore + 三个口令齐备时启用；fork PR 产出未签名包而不是失败（v8.0.0）
- **D6** — 发布只在 `main`；tag = `v<versionName>`，不手工建 tag、不手改 Release（v7.x）
- **D7** — 测试分三层：JVM/Robolectric、API 35/36 仪器化、release 包冒烟；debug 绿不等于 release 可发（v8.0.0）
- **D8** — 文档与代码同版：CHANGELOG 必写起因/证据/边界；历史条目不改写（长期约定）
- **D9** — README 只留用户入口 + 最近三版；AGENTS 只留硬规则，环境细节移 `docs/agent-environment.md`，模块细节留 maps（2026-12-05）
- **D10** — 知识层/提交自检接进 CI：`check_knowledge.py` + `check_commits.py`；`.gitignore` 只锚定根构建目录（2026-12-05）
- **D11** — 发布门禁补齐：API 36 release 冒烟、versionCode/tag 单调性、证书变量、aapt2 版本排序（2026-12-06）
- **D12** — CI 模拟器矩阵收缩为仅 API 36（instrumented 与 release-smoke）；替代 D3/D7/D11 中 API 35/36 双档的部分（v8.8.3）
- **D13** — 纯文档 / CI 配置 push 只跳过 release，quality/build/instrumented/release-smoke 照常；门槛由 quality 的 `publish_release` 输出提供（2026-12-17）
- **D14** — 纯文档 push 只保留 quality（+ changes 分类），跳过 build/instrumented/release-smoke/release；`.github/` 改动仍跑全套校验但不发版（2026-12-17）
- **D15** — Dependabot 每周检查 Gradle 与 GitHub Actions 并开版本更新 PR；只按版本号判断，不判断 `minCompileSdk`，不自动合并（2026-12-20）

## 详细

### D1: 版本号单一来源

- **What**：`gradle.properties` 的 `hellowidget.versionName` / `hellowidget.versionCode` 是唯一来源；`app/build.gradle.kts` 读取后写入 `versionName/versionCode`，CI 的 release job 用 `sed` 从同一文件派生 tag 与 Release 标题。
- **Why**：手工维护三处（gradle、tag、Release 标题）必然漂移；本项目历史上出现过 README 版本号落后一个版本的情况（v8.3.0 的 `docs(README)` 修正）。
- **Alternatives**：在 `app/build.gradle.kts` 写死；用 git tag 反推；用 CI 变量。前两者仍有多源，第三者让本地构建拿不到版本。
- **Chosen**：一个文件两行，其余全部派生。
- **Tradeoffs**：发版必须先改这两行再 push，否则 CI 会用旧版本号重复发布/失败。
- **Watch out**：不要手工建 tag；不要在 README/CHANGELOG 之外再维护版本常量；`release` job 的 `if` 必须保持 `push && refs/heads/main`。
- **Source**：`gradle.properties` 注释、`app/build.gradle.kts`、`.github/workflows/build.yml`

### D2: 不在本地构建

- **What**：agent 只做读代码、`git`、`grep`、`android docs`、只读产物检查（`aapt2 dump` / `apksigner verify` / `unzip -l` / `gh run view`）；`./gradlew`、`sdkmanager`、`adb`、emulator 除用户当轮明确要求外一律不跑。
- **Why**：用户明确要求「能上云的编译调试一律走 GitHub Actions」；本地构建既慢又可能与 CI（JDK 21 / Gradle 9.6 / AGP 9.4.1）产生环境差异，还会污染工作区。
- **Alternatives**：本地跑 `./gradlew test` 快速反馈；本地起模拟器。都被用户否掉。
- **Chosen**：CI 唯一构建环境；本地只读。
- **Tradeoffs**：每次验证要等 CI（分钟级）；agent 必须学会用静态检查和 CI 日志定位问题。
- **Watch out**：不要用「只看了一眼编译错误」代替 CI 结论；任何「已验证」必须能给出 run id。
- **Source**：`AGENTS.md` §2 铁律 1、§4

### D3: CI 流水线结构

- **What**：`quality`（Lint + JVM 单测）→ `build`（debug/release APK + 关于页资产/Manifest 门禁）→ `instrumented`（API 35、36 矩阵，含 WebDAV E2E 与关于页截图）→ `release-smoke`（API 35 起一次 release 包）→ `release`（仅 main，发布 GitHub Release）。`qa/**` 分支只跑到 release-smoke，不发版。
- **Why**：便宜且快的检查前置（quality），需要模拟器的后置；release 包必须单独冒烟，因为 debug 与 release 的 R8/资源收缩差异会掩盖问题（v8.0.0 引入 release-smoke）。
- **Alternatives**：全部塞进一个 job（失败定位差、无法并行）；只在 main 跑（PR 无保护）；用第三方 CI（迁移成本）。
- **Chosen**：分 job + 明确 `needs` + 双 API 矩阵。
- **Tradeoffs**：CI 时间与额度消耗更大；`instrumented` 与 `build` 并行，失败时仍可能同时跑完。
- **Watch out**：不要为了省时间删 API 36 腿或 release-smoke；`release-smoke` 目前只覆盖 API 35，API 36 的 release 包无自动化验证（已知缺口）。
- **Source**：`.github/workflows/build.yml`、v8.0.0 `13c976e`

### D4: 关于页资产构建期生成

- **What**：`GenerateAboutAssets`（`DefaultTask`）用 `ProcessBuilder` 调 `python3 tools/md2html.py`，输入根目录 README / LICENSE / THIRD_PARTY_NOTICES / PRIVACY，输出 `readme.html` + `readme.md`；通过 `variant.sources.assets?.addGeneratedSourceDirectory(task, ...)` 挂到每个变体。
- **Why**：关于页必须离线、零运行时网络；构建期生成能把文档版本与 APK 绑定。AGP 9 的 `android.sourceSets` 不接受 `Provider`，必须用变体 API 才能让任务在 `mergeAssets` 前运行。
- **Alternatives**：运行时抓 GitHub（离线不可用）；把生成文件提交进 `assets/`（会与 README 漂移）；用第三方 Markdown 库（违反「不新增依赖」）。
- **Chosen**：纯 Python 标准库脚本 + 变体 API。
- **Tradeoffs**：构建机必须有 `python3`；关于页内容只在下次构建更新；生成物不可手改。
- **Watch out**：`app/src/main/assets/` 不存在，不要往里放文件；`md2html.py` 的自检（h2/代码块/表格计数、拒绝 `<img>/<script>`）是构建门禁；`check_about_assets.py` 再从 APK 侧验一遍。
- **Source**：v8.6.0 `e6a1091`、`app/build.gradle.kts`、`tools/md2html.py`

### D5: 条件签名与未签名 fork 包

- **What**：`signingConfigs.release` 只在 keystore 文件存在且 `KEYSTORE_PASSWORD` / `KEY_ALIAS` / `KEY_PASSWORD` 齐备时设置；否则 release 产出未签名包，CI 不因此失败。签名校验用 `apksigner verify`（minSdk 24 起 AGP 默认不产出 v1/JAR 签名，不能看 `META-INF/CERT*`）。
- **Why**：fork PR 没有 secrets，不应因为「签不了名」整条流水线红；同时要保证正式包签名连续（可与上一版覆盖安装）。
- **Alternatives**：强制签名（fork PR 必红）；把 keystore 提交进仓库（严重安全问题）；用 debug 签名发布（不可升级）。
- **Chosen**：条件签名 + `apksigner verify` + 比对签名 SHA-256。
- **Tradeoffs**：未签名包不能直接安装；CI 需要额外一步校验签名。
- **Watch out**：不要把 keystore / 口令写进仓库或日志；签名 SHA-256 必须与上一版一致，否则用户无法覆盖安装。
- **Source**：v8.0.0 `1945b7b`、`app/build.gradle.kts` signingConfigs、`AGENTS.md` §10

### D6: 只在 main 发布，tag 由版本号派生

- **What**：`release` job 的 `if` 是 `github.event_name == 'push' && github.ref == 'refs/heads/main'`；tag = `v<versionName>`，Release 标题/说明由 CI 生成；`qa/**` 分支只验证不发版。默认一个版本号只发布一次；用户明确要求时可复用同一 tag 重发（2026-12-05 结构整理），由 CI 更新同一个 Release 的资产。
- **Why**：防止在测试分支误发版；tag 与 APK 元数据同源，避免手工建错 tag。
- **Alternatives**：手动 `gh release create`（易漂移）；每个分支都发（tag 冲突）；用 `workflow_dispatch` 手动发布（可保留，但不是主路径）。
- **Chosen**：main push 自动发布。
- **Tradeoffs**：合并到 main 即发布，没有「再确认一次」的闸门；发版前必须确保 CHANGELOG/README 已更新。
- **Watch out**：默认不要在 main 上推 docs-only 提交而不升版本号——会触发一次重复 tag 的发布尝试；结构/文档改动先走 `qa/**` 验证。只有用户明确要求「重复发布最新版」时才这样做，并且要说明这不是常规发版流程。
- **Source**：`.github/workflows/build.yml`、`AGENTS.md` §4/§5、2026-12-05 用户要求重复发布 v8.6.2

### D7: 三层测试与 release 冒烟

- **What**：JVM（JUnit4 + Robolectric）覆盖纯逻辑与 Activity 生命周期；仪器化（API 35/36）覆盖 IME、顶栏、关于页、WebDAV E2E；`release-smoke` 把 release 包装进模拟器起一次。
- **Why**：Robolectric 跑不了真实 IME/launcher/RemoteViews 宿主行为；debug 包与 release 包的 R8/资源收缩差异可能让「debug 绿」变成「release 崩」。
- **Alternatives**：只跑 JVM（漏平台行为）；只跑仪器化（慢、贵）；不做 release 冒烟（v8.0.0 之前确实漏过）。
- **Chosen**：三层各司其职，测试数量以 CI 日志的 `tests=... skipped=0 failures=0 errors=0` 为准。
- **Tradeoffs**：CI 时间长；Robolectric 有已知限制（AppWidgetHost 不可用、未 attach 的 View `performClick` 不执行）。
- **Watch out**：修 bug 必须带能先红的回归断言；不要用被测函数自己的返回值做循环论证；测试禁止真实联网（用 `webdav_stub_server.py`）。
- **Source**：`AGENTS.md` §6、`.github/workflows/build.yml`、`docs/reports/QA_REPORT.md`

### D8: 文档与代码同版

- **What**：每个版本在 `CHANGELOG.md` 顶部新增条目，必须含**起因 / 改动 / 证据 / 边界**；README 顶部版本、版本历史首条、受影响特性同步；历史条目（尤其「边界」「刻意没做」）不改写。
- **Why**：本项目由用户单人在真机上验收，CI 只能覆盖一部分；「当时为什么这么决定、哪里没做」是后人（和下一次 AI）唯一的证据。删改历史会让错误决策被重新引入。
- **Alternatives**：只写「修复 bug」；把决策只放在 commit 里；用 GitHub Release notes 代替 CHANGELOG。
- **Chosen**：CHANGELOG 作为长期证据链；`.agents/decisions/` 作为可快速读取的派生视图。
- **Tradeoffs**：写一条 CHANGELOG 的成本很高（本项目条目普遍很长）；改报告路径这类机械操作也要小心不碰内容。
- **Watch out**：只改链接目标不算改写内容，但要在提交里说明；不要删除旧版本的「边界」段落；CHANGELOG 里的测试数字以 CI 为准。
- **Source**：`AGENTS.md` §5、`CHANGELOG.md` 顶部条目

### D9: README / AGENTS / 环境文档分层

- **What**：README 删除 v8.5.6 及以前的版本历史（保留当前 + 最近两版摘要 + CHANGELOG 链接），项目结构改为顶层目录 + MODULES 链接，云编译压成 job 顺序；AGENTS 的 `android docs` 环境细节移到 `docs/agent-environment.md`，CI/发布/测试/坑位压缩为规则 + 地图链接；CONTRIBUTING 压成流程 + 链接。
- **Why**：README 37KB 中约 1/3 是 CHANGELOG 的二次复述，项目结构/云编译又与 MODULES 和 build map 重复；AGENTS 24KB 里混入工具环境与模块细节，改一处要维护两份，已经出现 137/138、8.6.1/44、“前三步”这类漂移。
- **Alternatives**：继续双份维护（会持续漂移）；把 AGENTS 砍到 appine 的 33 行（安全/发版/取证规则会失去常驻位置）；把 README 全部移进 `.agents`（用户和 GitHub 入口消失）。
- **Chosen**：README 只保留用户入口与最近三版；AGENTS 保留铁律/安全不变量/汇报格式；环境细节进 `docs/agent-environment.md`；模块细节留 maps/decisions；历史只留 CHANGELOG。
- **Tradeoffs**：离线关于页不再包含完整版本历史（只保留最近三版 + 需联网的 CHANGELOG 链接）；读者查旧细节要多点一次链接；AGENTS 仍约 200 行，不是 appine 的 33 行。
- **Watch out**：README 是 About 页构建输入，改完必须跑 `md2html.py` + CI 的 about 门禁；不要为了“更短”删掉安全不变量或汇报格式；历史条目仍不改写。
- **Source**：2026-12-05 用户要求精简；验证以同提交的 GitHub Actions run 为准

### D10: 知识层与提交自检接进 CI

- **What**：新增 `tools/check_knowledge.py`（模块注册/地图/决策/技能/相对链接/地图预算）与 `tools/check_commits.py`（新提交的 `MODULE:` + 五段决策）；`quality` job 在 Lint 前跑两者；`.gitignore` 只忽略 `/build/`、`/app/build/`，并忽略 `__pycache__/`、`*.pyc`。
- **Why**：appine 的精髓不是目录，而是“索引能被机械检查、提交必须留下取舍、CI 会红”。在此之前，地图超限、死链、孤儿文件、提交不写决策都不会被 CI 发现；hellorename 今天的 `e119796` 还证明无锚点的 `build/` 会把 `.agents/maps/build/` 一起吞掉。
- **Alternatives**：继续靠人记得（会漂移）；直接复制 hellorename 的 `agents_check.py`（标题格式、`fable-mind`、`docs/design.md` 等要求与本仓库不同，会全红）；只做本地脚本不接 CI（等于没有约束）。
- **Chosen**：写本仓库自己的两种格式检查 + CI `quality` gate；文档只有结构自洽能被证明，内容正确性仍以代码为准。
- **Tradeoffs**：多两个 Python 文件与两步 CI；地图/决策写错会直接红；纯文档/`[trivial]`/≤5 行提交豁免，避免形式主义。
- **Watch out**：`.gitignore` 绝不能写无锚点的 `build/`（会吞 `.agents/maps/build/`）；`check_commits.py` 只检查本次 `base..head`，不追溯旧历史；`__pycache__` 不要提交。
- **Source**：2026-12-05 用户要求；hellorename `85e0f6e`（QA 自检）与 `e119796`（gitignore 教训）；本仓库 `quality` 接线


### D11: 发布门禁补齐

- **What**：`release-smoke` 改为 API 35/36 矩阵；release job 增加 `check_release_version.py`（versionCode 必须大于所有历史 `v*` tag，当前 tag 若已存在必须指向 HEAD）；证书 SHA-256 优先读 `vars.RELEASE_CERT_SHA256`，未配置回退当前证书；`check_about_assets.py` 按数字段排序 build-tools；`release_smoke.sh` 用进程/前台轮询替代固定 `sleep 6`；`GenerateAboutAssets` 允许 `PYTHON` 环境变量覆盖解释器。
- **Why**：2026-12-06 已知问题清单中的发布门禁缺口：release 包没在 API 36 上冒烟、版本号回退/ tag 重名只能人工发现、密钥轮换必须改 workflow、aapt2 字符串排序可能选中旧版本、固定睡眠在慢 runner 上会误判。
- **Alternatives**：只加 API 36 一条腿（漏 35 的边到边行为）；把版本检查写进 shell 内联（难单测/难复用）；把证书哈希继续硬编码（轮换要改代码）；按字符串排序 build-tools（9.x 会排在 36.x 后）。
- **Chosen**：脚本化版本门禁 + 双 API 矩阵 + 变量回退；所有检查只读 git/本地文件，不新增 secrets。
- **Tradeoffs**：CI 多一个 API 36 模拟器腿，时间与额度增加；版本门禁只在 main 的 release job 跑，qa 分支无法端到端证明；证书变量未设置时仍回退硬编码值。
- **Watch out**：`check_release_version.py` 需要 `fetch-depth: 0`；不要删 36 腿；证书变量名是 `RELEASE_CERT_SHA256`；aapt2 排序必须按数字段，不能按字符串。
- **Source**：2026-12-06 已知问题清单、`.github/workflows/build.yml`、`.github/scripts/check_release_version.py`、`.github/scripts/check_about_assets.py`


### D12: CI 模拟器只保留 API 36

- **What**：`instrumented` 与 `release-smoke` 的矩阵从 `[35, 36]` 收缩为 `[36]`；workflow 注释、`AGENTS.md`、`maps/build.md`、`maps/qa.md`、`maps/sync.md`、`MODULES.md` 同步改为 API 36。JVM/Robolectric 层不变（仍以 SDK 34 为主）。
- **Why**：用户反馈 CI 耗时过长并询问能否删掉 API 35 只测 API 36。API 36 是 targetSdk 所在档，覆盖预测性返回、边到边 opt-out 禁用、IME insets 等关键行为；API 36 同样存在 targetSdk 35+ 强制边到边。API 35 档原先额外提供 Android 15 运行时信号，但 `dataSync` 的 6h 上限不适用于本应用（API 34+ 已用 `shortService`）。旧 run 49945286007 的 7 个 job 合计约 14m34s、墙钟 4m18s，其中两个 API 35 模拟器 job 合计约 5m25s；qa run 50028722638 去掉 35 后 4 个 job 合计约 9m01s、墙钟 3m46s（qa 不跑 release job）。两档原本并行，所以墙钟主要只减少最慢 job 的差值（旧 API35 236s → 新 API36 223s），但每次运行少一个约 4 分钟的模拟器 job。
- **Alternatives**：保留双档但只在 main 跑 API 35（qa 循环仍慢、发布仍需等）；减少仪器化用例或跳过截图（丢失真实环境覆盖）；仅缓存模拟器快照/加速启动（改动更大、效果不稳定）；保留 API 35 仅作为周期性手动 workflow（维护成本高，非当前需要）。
- **Chosen**：两处矩阵都只保留 API 36；在注释与文档中明确失去 Android 15 独立运行时信号，未来若出现只在 15 复现的问题再按证据加回。
- **SUPERSEDES**：D3 / D7 / D11 中「instrumented / release-smoke 使用 API 35/36 双档矩阵」的部分；其余 CI 结构、门禁与 release 流程保持不变。
- **Tradeoffs**：不再自动验证 Android 15（API 35）设备上的真实 IME/顶栏/WebDAV 行为；`sdk 34` Robolectric 仍覆盖未强制边到边分支，API 36 覆盖强制边到边与 API 36 行为变更；墙钟收益有限（约 13–20 秒），主要收益是 runner 时间。
- **Watch out**：不要为了省时间删除 API 36 腿或 `release-smoke`；改动模拟器矩阵时同步更新 `AGENTS.md`、README 与 build/qa/sync maps；`release-smoke` 仍必须在签名门禁之外独立验证 release 包启动。
- **Source**：v8.8.3 用户要求、`.github/workflows/build.yml`、run 49945286007 与 qa run 50028722638 的 job 时间

### D13: 纯文档 / CI 配置 push 跳过 release，校验照常

- **What**：`quality` 在 main push 上用 `git diff event.before..HEAD` 判断：改动全在 `*.md`、`LICENSE`、`docs/`、`.agents/`、`.github/` 时输出 `publish_release=false`，否则 `true`；`release` 的 `if` 增加 `needs.quality.outputs.publish_release == 'true'`。前四个校验 job 不变。
- **Why**：2026-12-17 用户要求「推送 AGENTS.md、CHANGELOG.md 等代码无关内容时不触发 release，但校验必要」；旧行为在 main 上任何 push 都尝试发版，docs-only 会撞已有 tag。用户拒绝 workflow 级 `paths-ignore`（会连 knowledge/commit 自检一起跳过）。
- **Alternatives**：workflow 级 `paths-ignore`（校验也消失）；只按版本号变化发布（改变现有 main push 语义，影响 D6 的同版本重跑/重发）；拆两个 workflow（依赖复杂）。
- **Chosen**：在已有全历史 checkout 的 `quality` 做路径门控，输出给 `release`；所有校验 job 保留。
- **SUPERSEDES**：D6 中「默认不要在 main 上推 docs-only……」的 Watch out；「只在 main 发布、tag 由版本号派生」不变。
- **Tradeoffs**：纯文档 / `.github` push 仍跑 build、instrumented、release-smoke（用户要求校验不能少）；README/LICENSE/PRIVACY/THIRD_PARTY_NOTICES 虽进关于页资产，单独改动不算发布，带版本号时一起发布；新增非发布目录需维护白名单。
- **Watch out**：`event.before` 全零或对象不可得时保守发布；不要改成 workflow 级 `paths-ignore`；`publish_release` 是字符串，按 `'true'` 比较。
- **Source**：2026-12-17 用户要求、`.github/workflows/build.yml`、`.github/scripts/check_release_version.py`、D6

### D14: 纯文档 push 只保留 quality 校验

- **What**：新增 `changes` job 输出 `docs_only` / `publish_release`；改动全为文档时 `build`/`instrumented`/`release-smoke`/`release` 跳过，只跑 `quality`（和 `changes` 自身）；`.github/` 改动仍跑全套校验但 `publish_release=false`；`quality` 不受门控。
- **Why**：2026-12-17 用户指出纯文档 push 不需要构建 APK、模拟器、冒烟（run 50043358868 跑了 4/5 job）；D13 只跳过 release，范围过宽。
- **Alternatives**：继续全跑（用户拒绝）；workflow 级 `paths-ignore`（quality 也没了）；把 `.github` 算纯文档（workflow 改动将无人验证）。
- **Chosen**：`changes` 统一分类，quality 始终跑，其余 job 按两个输出门控。
- **SUPERSEDES**：D13 中「quality/build/instrumented/release-smoke 仍全跑」「由 quality 输出 publish_release」；D13 跳过 release 的结论保留。
- **Tradeoffs**：所有事件多一个轻量 `changes` job；纯文档不重建 APK（README 等关于页资产要等下次非纯文档构建）；`.github` 改动跑全套但不发版。
- **Watch out**：`build`/`instrumented`/`release-smoke` 的 `if` 依赖 `needs.changes.outputs.docs_only`；不要把 `.github` 并进 `docs_only`，否则 workflow 改动无 CI。
- **Source**：2026-12-17 用户反馈、run 50043358868、`.github/workflows/build.yml`

### D15: Dependabot 只开版本更新 PR，不自动合并

- **What**：新增 `.github/dependabot.yml`，每周检查 `gradle`（根目录，覆盖 `app/build.gradle.kts` 与 wrapper）和 `github-actions`（`build.yml` 里固定到 commit SHA 的 actions）；每个依赖各自开 PR，最多同时 5 个；不配置自动合并。漏洞告警与安全更新由仓库设置里的 Automatic dependency submission / Dependabot security updates 负责，不由该文件控制。
- **Why**：2026-12-20 用户询问「能否用 Dependabot 自动检测依赖」，确认要定期检查新版本后明确要求「帮我添加」；项目依赖版本内联且无版本目录，目前升级完全靠人工发现。
- **Alternatives**：只开漏洞告警（发现不了没有漏洞的新版本）；把 minor/patch 全部并成一个 PR（一个依赖失败会拖累整批）；开启自动合并（CI 只能证明构建通过，不能替代 `minCompileSdk` 判断）；继续纯人工维护（用户已明确要求添加）。
- **Chosen**：两个生态各自每周扫描，依赖更新各自成 PR，全部由 CI 验证后人工合并。
- **Tradeoffs**：每周可能多出最多 5 个 PR；Dependabot 只解析版本号，不理解 compileSdk 36 / `minCompileSdk` 36，可能提出在本项目必然失败的升级（`core-ktx 1.19.x`、`okhttp-android 5.5.x` 都要求 compileSdk 37），需要人看 CI 关闭或暂缓；`.github/` 改动按 D14 跑全套校验但不发版。
- **Watch out**：不要把 `.github/dependabot.yml` 移出 main（否则配置不生效）；不要开启自动合并；升级前仍以 CI 结果和 AAR 的 `minCompileSdk` 为准；Gradle 传递依赖的漏洞告警可能只能告警、无法自动生成安全更新 PR。
- **Source**：用户 2026-12-20 请求、`.github/dependabot.yml`、GitHub Docs Dependabot supported ecosystems
