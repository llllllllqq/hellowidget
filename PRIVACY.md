# 隐私声明

HelloWidget 是一个本地优先的文本编辑器 + 桌面小组件。关于页（About）是**构建时打包的离线快照**，
打开它不会发起任何网络请求，也不会上传、分析或共享任何数据。

## 不收集什么

- 不收集账号、设备标识符、位置、通讯录、使用统计或崩溃日志；
- 不接入广告、分析、推送或第三方 SDK；
- 不请求存储、相机、麦克风、位置等权限。

## 网络与 WebDAV

应用**只在用户主动配置并启用 WebDAV 同步时**使用网络：把笔记内容上传到**用户自己的** WebDAV
服务器（地址、用户名、口令由用户填写）。这是用户明确发起的功能，不是后台上报。
关于页本身不联网：WebView 的 `blockNetworkLoads`、`javaScriptEnabled`、文件访问与 DOM Storage
全部关闭；外部链接交给系统浏览器，由用户决定是否打开。

## 本地数据与缓存

- 正文：`filesDir/user_content.dat`（DataStore 格式，CRC32 校验）；
- 设置与 WebDAV 配置：`SharedPreferences` 的 `hello_prefs`；
- 损坏现场：`corrupt_<时间戳>.dat`（最多保留 3 份）；
- 关于页只读取 APK 内的 `assets/readme.html` 与 `assets/readme.md`，不写入 WebView 缓存，
  也不使用 Cookie / DOM Storage。

系统备份开启（`allowBackup="true"`）时，正文与 `hello_prefs`（含 WebDAV 口令）可能随
Android Auto Backup 或厂商换机助手离开设备；这是为了数据安全与换机迁移而刻意接受的取舍，
同步设置页和 README 均已写明。

## 权限

应用现有权限仅用于已经存在的功能（网络同步、前台服务、通知、开机后的系统重试任务等）；
关于页**没有新增任何权限**。完整列表与用途见 `app/src/main/AndroidManifest.xml` 的 `uses-permission` 注释。

## 变更

本声明随版本更新；如有重大变化会在 [CHANGELOG.md](CHANGELOG.md) 中记录。
