# agent 环境说明

> 本文件记录**在本工作区里跑工具**的环境事实与命令，不属于产品规则。
> 硬规则在 [`AGENTS.md`](../AGENTS.md)；模块现状在 [`.agents/maps/`](../.agents/maps/)。
> 环境变化时先改本文件，再改 `AGENTS.md` 的指针。

## 缓存与可写目录

- 本环境的 `bash` **每条命令相互独立**，`/tmp` 不保留：上一条命令写进 `/tmp` 的文件，下一条就找不到。
- **任何缓存、中间产物、下载物都不要放 `/tmp`**。统一放工作区的 gitignored 目录：
  - `.android-user/`：`android` CLI 的 HOME / SDK 缓存；
  - `.qa-tmp/`：APK、日志、artifacts、`gh` 缓存、临时输出。
- `~/.cache` / `~/.android` 在沙箱里通常是只读的，可能报 `Read-only file system`。

## `android docs`

`android` 在 PATH（`/home/pi/.local/bin/android`）；`android info` 报 `sdk: /home/pi/Android/Sdk`。

默认 HOME（`/home/pi`）不可写，直接跑会报：

```text
Failed to open ".../.android/cli/bundles/lock": Read-only file system
```

**正确写法：只给这一条命令临时指定可写 HOME**（不要 `export`，否则后续 `gh`、git、Gradle 的 HOME 都会漂）：

```bash
HOME=$PWD/.android-user android docs search "app widget collection RemoteViews"
HOME=$PWD/.android-user android docs fetch kb://android/develop/ui/views/appwidgets/collections
```

首次调用会下载约 **290MB**（CLI 运行时 bundle + 知识库）；缓存必须落在工作区，否则每次重下、纯烧流量。

若仍看到 `Failed to update Knowledge Base zip: /home/pi/.android/... Read-only file system` 的告警（CLI 的 Java 侧仍按默认 `user.home` 找缓存），把两个变量都指过去：

```bash
HOME=$PWD/.android-user ANDROID_USER_HOME=$PWD/.android-user/.android \
  android docs search "app widget collections"
```

工作区若有 `.qa-tmp/adocs` 包装脚本（gitignored），作用等价，可直接 `bash .qa-tmp/adocs docs search "..."`。

### 什么时候必须查

API 行为/弃用/版本门控、Manifest 属性语义、权限、JobScheduler / 前台服务 / insets / 小组件 / DataStore 等平台机制、官方推荐做法。

把依据写进代码注释（附 `kb://` 路径或官方文章标题），不要只写「官方文档说」。

### 什么时候不用查

纯 Kotlin 语法、项目内部业务逻辑、已有代码的既有决策（先读该文件 KDoc，它通常已记录原因与证据）。

### 其他 `android` 子命令

`layout` / `screen` / `run` / `install` / `emulator` / `analyze` / `preview` 默认不用。
`analyze` 属于只读产物检查，可用于看 APK/AAR 信息；需要真机交互的命令只在用户当轮明确要求时使用。

## 仓库自检

```bash
python3 tools/check_knowledge.py          # 模块/地图/决策/技能/相对链接
python3 tools/check_commits.py origin/main HEAD   # 新提交的决策块
```

- `check_knowledge.py` 只读文件，不联网；error 退出 1，warning 退出 0。
- `check_commits.py` 只检查 `base..head`：merge、纯文档、`[trivial]`、净变更 ≤ 5 行豁免。
- 两者都在 CI 的 `quality` job 里；本地先用它们，别等 CI 红。

## `gh` 与 Actions

- 若 `~/.cache` 不可写导致 `gh` 报错，给命令加：
  ```bash
  XDG_CACHE_HOME=$PWD/.qa-tmp/ghcache gh run list --branch <branch> --limit 5
  ```
- 从 Actions / Release 下载的 APK、日志、artifacts 一律放 `.qa-tmp/`，不要放 `/tmp`。
- 常用：
  ```bash
  gh run view <run-id> --json status,conclusion,url,jobs \
    --jq '"\(.status)/\(.conclusion) \(.url)", (.jobs[] | "\(.conclusion // .status)\t\(.name)")'
  ```

## DSH skill

`.agents/skills/` 下的 `commit-context` / `map-module` / `distill-module` 可被 DSH 自动发现（2026-12-05 实测）。
其他 agent 工具不保证自动注册，按 `.agents/skills/<name>/SKILL.md` 路径读取即可。
