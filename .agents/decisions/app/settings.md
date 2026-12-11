# app/settings Decisions

> 快照，真相源是 git 历史与 `CHANGELOG.md`。新决策追加，不改写历史。
> Last distilled: 2026-12-11 (HEAD = 83241ca, v8.8.0)

## 约束索引

- **D1** — 关于页是**构建期快照**：README + LICENSE + THIRD_PARTY_NOTICES + PRIVACY 生成 `assets/readme.html` / `readme.md`，运行时不联网（v8.6.0）
- **D2** — `AboutActivity` 不导出、无 intent-filter，只能从设置页底部进入（v8.6.0）
- **D3** — 关于页 WebView 关闭 JS / 文件 / Content / DOM Storage / 网络，只放行页内锚点与 http(s)/mailto 外链；WebView 不可用时退回 `TextView`（v8.6.0）
- **D4** — 入口放在设置页最底部；「恢复默认设置」与「关于 / 帮助」统一为同一种长方形文字按钮（v8.6.0 / v8.6.1）
- **D5** — 通知权限只在首次启动检查/询问一次；拒绝不阻塞保存与同步（v8.5.5）
- **D6** — 「恢复默认设置」只重置外观与编辑器配色，不动正文、WebDAV 配置与通知权限（现状）
- **D7** — 关于页第一行固定仓库链接；点击与 WebView 外链复用同一个 `openExternal()`（v8.6.2）
- **D8** — 字号分离 + RGBA 取色器 + Material 3 按钮（v8.8.0；SUPERSEDES D4 的按钮外观部分）

## 详细

### D1: 关于页是构建期离线快照

- **What**：`GenerateAboutAssets` 在构建期调 `tools/md2html.py`，把根目录的 `README.md`、`LICENSE`、`THIRD_PARTY_NOTICES.md`、`PRIVACY.md` 合并成自包含 `assets/readme.html`，并保留 `assets/readme.md` 给 `TextView` 兜底。
- **Why**：用户要求仿照另一个 app 的关于页，但入口放在设置页最底部；关于页必须在无网络时也能看，且不能引入新的 Markdown 依赖（v8.6.0）。构建期生成可以把「文档版本」与「APK 版本」绑定，避免运行时抓取 GitHub 带来的网络、限流、隐私与内容漂移。
- **Alternatives**：运行时从 GitHub 抓 README（离线不可用、增加网络路径）；在 APK 里放原始 Markdown 运行时解析（需要新依赖或自己写解析器）；只放纯文本 README（排版差、链接不可用）。
- **Chosen**：纯 Python 标准库转换器 + Gradle 任务，产物通过 AGP 9 变体 API 挂进 assets。
- **Tradeoffs**：关于页内容只在下次构建时更新；只包含中文文档；`python3` 成为构建前置；APK 增加约 63KB 未压缩资源（README 精简后实测 HTML 43.1KB + Markdown 19.7KB，打包后会压缩）。README 精简后离线关于页只保留最近三版，更早历史需联网看 CHANGELOG。
- **Watch out**：`assets/` 下没有源文件，`readme.html` / `readme.md` 是**构建产物**，不要手改、不要提交；`md2html.py` 会自检标题/代码块/表格数量并拒绝 `<img>`/`<script>`。
- **Source**：v8.6.0 `e6a1091`、`app/build.gradle.kts` 的 `GenerateAboutAssets`

### D2: AboutActivity 不导出

- **What**：Manifest 里 `AboutActivity` 为 `exported="false"`，不注册 intent-filter，也不写 `configChanges`（深浅色切换时重建，WebView 重新加载并按新主题着色）。
- **Why**：关于页只服务本应用设置页，没有跨应用入口；不导出可以把攻击面降到最小（v8.6.0）。不写 `configChanges` 是为了让 WebView 在主题切换后重新着色，而不是留在旧主题。
- **Alternatives**：导出并允许 `ACTION_VIEW`（外部应用可拉起，但没有必要）；写 `configChanges="uiMode"` 自己处理（要手动重载 WebView，复杂且易错）。
- **Chosen**：非导出 + 无 filter + 重建。
- **Tradeoffs**：`adb shell am start` 无法直接启动，截图/E2E 必须从主界面 → 设置 → 滚到底 → 点「关于 / 帮助」。
- **Watch out**：不要把 `exported` 改成 true 来「方便测试」；CI 的 `check_about_assets.py` 会把 Manifest 这条当门禁。
- **Source**：v8.6.0 `e6a1091`、`AndroidManifest.xml`

### D3: WebView 加固与降级

- **What**：`configureSafely()` 关闭 `javaScriptEnabled`、`allowFileAccess`、`allowContentAccess`、`domStorageEnabled`、`loadsImagesAutomatically`、缩放；`blockNetworkLoads=true`；`loadDataWithBaseURL(null, ...)`；`AboutClient` 只允许页内锚点（`about/data/null`）与 http(s)/mailto 外链，其余 scheme 直接拦截；WebView 初始化失败或主框架加载失败时用等宽 `TextView` 显示 `readme.md`。
- **Why**：关于页内容是构建期可信文档，但 WebView 仍是攻击面；关闭 JS/文件/网络后，即使文档里混入恶意链接也无法执行或读取本地文件（v8.6.0）。部分精简 ROM 没有 WebView，必须有兜底。
- **Alternatives**：只用 `TextView`（排版差、表格/代码块不可读）；用 CustomTabs（需要网络）；允许 JS 做目录跳转（没必要）。
- **Chosen**：离线 WebView + 严格 URL 策略 + 文本兜底。
- **Tradeoffs**：`TextView` 兜底是等宽 12sp，表格/长链接排版较差；HTML 里的图片在构建期被删除，关于页没有截图/徽章。
- **Watch out**：允许 http(s) 外链意味着点击会离开应用（这是刻意的，交给系统浏览器）；不要恢复 `file://` 或 `content://` 访问；`about_no_browser` 文案要保留。
- **Source**：v8.6.0 `e6a1091`、`AboutActivity.kt` KDoc

### D4: 底部入口与统一文字按钮

- **What**：设置页最底部依次是 `btn_reset`（恢复默认设置）与 `helpButton`（关于 / 帮助），两者都是 `match_parent`、`minHeight=48dp` 的长方形文字 `Button`；`helpButton` 启动 `AboutActivity`。
- **Why**：用户要求入口放在设置页最底部（v8.6.0），随后要求把两个按钮统一成长方形文字按钮（v8.6.1）。原来的问号 `ImageButton` 图标语义弱、与「恢复默认设置」样式不一致。
- **Alternatives**：保留问号图标按钮；把关于放进顶栏菜单；用 `TextButton` 样式但宽度 `wrap_content`。前两者不符合「底部入口」，第三者点击区域偏小。
- **Chosen**：两个全宽文字按钮，48dp 最小高度。
- **Tradeoffs**：没有图标提示，纯文字；设置页底部多占两行高度。
- **Watch out**：删除了 `ic_about_help.xml`，不要再引用；`about_entry` / `settings_reset` 双语文案必须同步；E2E 依赖 `helpButton` 的 id。
- **Source**：v8.6.0 `e6a1091`、v8.6.1 `3e1a178` / `fb91ff3`

### D5: 通知权限只在首次启动问一次

- **What**：`NotificationPermissionPrompt` 用 `hello_prefs` 的 `notification_permission_asked` 标记；只在从未询问过、且通知不可用时展示应用内说明，再由用户点「开启通知」拉起系统权限框；永久拒绝时引导去系统设置；拒绝不影响保存/同步。
- **Why**：Android 13+ `POST_NOTIFICATIONS` 是运行时权限，新安装默认没有；同步失败通知是用户需要的反馈，但一上来弹系统框缺少解释（v8.5.5）。用户要求「首次启动检查，没有就主动申请」。
- **Alternatives**：第一次同步失败时再申请（更贴近场景，但用户可能已错过一次失败）；每次启动都检查（打扰）；不申请，只依赖 Toast（用户可能看不到）。
- **Chosen**：首次启动、先说明用途、只问一次。
- **Tradeoffs**：用户点「暂不」后不再自动问；永久拒绝只能去设置；权限说明框会短暂夺焦，已抑制首次启动的「失焦即保存」。
- **Watch out**：`isPermanentlyDenied` 只能在权限回调里调用（首次请求前它也会返回 false）；不要把「已询问」标记写成「已授予」。
- **Source**：v8.5.5 `3f3bd2c`、`NotificationPermissionPrompt.kt` KDoc

### D6: 恢复默认设置的边界

- **What**：`resetSettings()` 重置 `fontSp`、`textColor`、`bgColor`、`bgAlpha`、编辑器浅色/深色背景与文字色共 8 项，持久化、刷新预览并通知小组件更新。
- **Why**：用户要「恢复默认设置」，语义应限定在**外观**；如果连正文或 WebDAV 配置一起清掉，会造成不可逆的数据/配置丢失。
- **Alternatives**：同时清空 WebDAV 配置；同时清空正文；弹窗让用户勾选范围。前两者危险，第三者把简单操作复杂化。
- **Chosen**：只重置外观，正文、同步配置、通知权限都不动。
- **Tradeoffs**：用户若想「彻底恢复出厂」需要另去系统设置清数据；设置页没有这个入口。
- **Watch out**：新增外观设置项时要同步加进 `resetSettings`；按钮文案不要写成「恢复出厂设置」。
- **Source**：v8.6.x 现状、`SettingsActivity.resetSettings`

### D7: 关于页第一行固定仓库链接

- **What**：`activity_about.xml` 在顶栏与版本行之间插入 `about_repo`（`TextView`，`match_parent`、18dp 左右内边距、`about_link` 颜色、`selectableItemBackground`、可点击/可聚焦），文本取 `about_repo_url`（中英两份 strings）；`AboutActivity.setupRepoLink()` 点击调用 `openExternal()`；`AboutClient.handleUrl` 的 http(s)/mailto 分支复用同一个 `openExternal()`。
- **Why**：用户要求「在关于界面最开始的位置添加仓库的 GitHub 链接，其余不动」；固定链接需要与页内链接同一套放行规则，若两处各写一套，某次维护后很容易出现「一处能开、一处静默」的分叉（v8.6.2）。
- **Alternatives**：把仓库地址写进 README（关于页要等下次构建才更新，且不在第一行）；在 WebView 里插入一条 HTML 链接（位置随文档内容漂移，不满足「第一行」）；让 `about_repo` 自己 `Intent(ACTION_VIEW)`（与 WebView 链接的兜底逻辑重复）。
- **Chosen**：独立 `TextView` + 统一 `openExternal()`；URL 只存 `about_repo_url` 一处。
- **Tradeoffs**：关于页多一行固定 UI；链接打开需要联网/浏览器，关于页自身仍零网络请求；仪器化不点击它，只钉位置/文本/可点击，真实拉起浏览器仍需真机看一眼。
- **Watch out**：`about_repo` 必须在 `about_version` 之上（测试用 `repo.top < version.top`）；改仓库地址要同时改中英两份 `about_repo_url`；不要为这条链接恢复 `file://`/`content://` 放行。
- **Source**：v8.6.2 `c994bee`、`CHANGELOG.md` v8.6.2 条目


### D8: 字号分离、RGBA 取色器与 Material 3 按钮

- **What**：设置页把「小组件字体大小」与「编辑器文字大小」拆成两个点选列表（10..34sp 每个整数）；颜色 / 背景 / 编辑器配色改成可点整行，打开 `ColorPickerDialog`（HSV 色盘 + 手动 A/R/G/B + `#AARRGGBB` 预览）；背景改存完整 ARGB（`widget_bg_argb`），旧 RGB + 百分比在读取时迁移。底部「恢复默认设置」「关于 / 帮助」改成 Material 3 outlined / tonal 外观。
- **Why**：用户明确要求两组字号分开、字号滑杆改点选列表；原固定 12 色色板 + 101 档透明度滑杆无法手动输入 RGBA；底部 AppCompat Button 观感过旧（参考另一个项目 hellorename 的 Material 3 按钮）。同时必须保留 v8.6.1 的教训：小组件字号仍由应用进程算 px 后以 PX 下发，不能把换算移回桌面进程。
- **Alternatives**：继续共用 `widget_font_size`（违背分开设置）；保留 SeekBar（窄屏易误触、无法直接选 17sp/23sp）；只为按钮引入 `com.google.android.material` 并换整套主题（新增依赖，改变全应用外观）；背景继续存百分比（A 通道 256 档会被量化成 101 档）；颜色只保留固定色板（不能输入任意 RGBA）。
- **Chosen**：新增 `EditorSettings.KEY_FONT_SIZE`，新键缺失时回退旧共享值；字号用 `AlertDialog.setSingleChoiceItems` 列出 10..34 每个整数；`ColorPickerDialog` 用系统 Canvas 画 HSV 色盘并配 A/R/G/B 输入框，背景存 `WidgetSettings.KEY_BG_ARGB`；按钮用 `ripple` + `shape` 手绘 Material 3 tonal / outlined，不新增依赖。
- **Tradeoffs**：两组字号不再自动同步，用户要分别设置；背景 alpha 从 101 档变成 256 档，旧 50% 迁移为 127/255（不是 128）；Material 外观是手工复刻而非官方 `MaterialButton`；HSV 色盘只表达 RGB，alpha 必须用输入框；新增自绘 View 与 drawable，增加真机像素验收面。
- **Watch out**：`TextWidgetService` 的 `applyDimension(SP→px)` + `COMPLEX_UNIT_PX` 不能动；`WidgetSettings` 旧键不要双写；取色器只有点确认才回调落盘；两个按钮的 ID/顺序/全宽/48dp 不变，`AboutInstrumentedTest` 依赖它们。
- **SUPERSEDES**：D4 的「统一为长方形文字 Button」外观部分（入口位置、全宽、48dp、顺序保持不变）。
- **Source**：v8.8.0 `83241ca`、`SettingsActivity.kt`、`ColorPickerDialog.kt`、`WidgetSettings.kt`、`EditorSettings.kt`
