# app/shell Map

> 静态现状快照，不是决策历史。决策见 `.agents/decisions/app/shell.md`。
> Maintained: 2026-12-17（未全量复核：新增 WidgetRefreshJobService，v8.8.2）

## 职责

- 应用进程入口：`HelloWidgetApp` 的 `Application` 级初始化（DataStore 等）。
- Manifest 的权限、组件导出、备份/换机迁移策略。
- 主题、颜色、尺寸、双语字符串、图标、菜单等基础资源。
- 统一的应用配置存储入口 `AppPreferences`（`hello_prefs`），不再由低层模块 import 编辑页。

## 关键类型

- `HelloWidgetApp`：`Application` 子类，进程级初始化；不启动后台轮询。
- `AppPreferences`：`hello_prefs` 文件名与 `Context.prefs` 扩展的唯一入口。
- `AndroidManifest.xml`：组件导出、权限、`network_security_config`、备份规则引用。
- `res/values*`、`res/values-en`：中英双语文案；键集合必须一一对应。

## 入口

- 系统启动：`Application.onCreate()` → DataStore 初始化。
- 编辑页 / 设置页 / 同步页 / 关于页：全部 `exported="false"`，只由应用内显式 `Intent` 打开。
- 桌面小组件：`TextWidgetProvider` 由系统 AppWidget 框架绑定；API 31+ 直接集合项，`TextWidgetService` 只在 API 24–30 作为绑定式集合服务使用；`WidgetUpdateReceiver` 监听 `MY_PACKAGE_REPLACED` 与 `BOOT_COMPLETED`；`WidgetRefreshJobService` 在解锁窗口后做一次延迟补刷。
- 备份：`backup_rules.xml` / `data_extraction_rules.xml` 显式 include `hello_prefs` 与正文文件；改规则必须同步 UI/README/CHANGELOG。

## 数据流 / 生命周期

- 进程启动只做初始化；不发起网络、不启动同步前台服务。
- 配置读写全部走 `AppPreferences.of(context)`；正文存 DataStore，不在 prefs。
- 备份/换机迁移由系统在安装/恢复时读取 XML 规则，应用运行时不额外上传。

## 依赖

- `androidx.core` / `appcompat` 等基础库；无网络库依赖。
- 资源被所有产品模块引用；`AppPreferences` 被存储、同步、设置、小组件模块引用。

## 不变量与坑

- **新增组件默认 `exported="false"`**；需要跨进程暴露时必须配签名级权限。
- **权限最小化**：现有 `INTERNET` 仅用于 WebDAV；`RECEIVE_BOOT_COMPLETED` 因 v7.9 JobScheduler 持久化任务声明，v8.8.1 起同时供小组件开机补刷使用（未新增权限）；新增权限前必须有证据并征得用户同意。
- **备份规则是可审计清单**：`backup_rules.xml` / `data_extraction_rules.xml` 改了就同步 UI 说明、README、CHANGELOG。
- **双语键集合必须一一对应**（当前 139/139）；`check_knowledge.py` 会比对，不写死条目数。
- `AppPreferences` 不得反向依赖任何 Activity；旧 `MainActivity.Companion.prefs` 已移除。

## 已知问题 / 待验证

- 无新增已知问题。真实 launcher 下的 RemoteViews 渲染仍只能真机验收（见 `app/widget` 地图）。
