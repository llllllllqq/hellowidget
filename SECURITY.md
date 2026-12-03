# 安全策略 / Security Policy

## 报告漏洞

请不要在公开 Issue 中披露未修复的安全问题。请通过 GitHub 的**私密漏洞报告**渠道联系维护者：

<https://github.com/llllllllqq/hellowidget/security/advisories/new>

报告请尽量包含：受影响版本、复现步骤、影响范围，以及是否涉及 WebDAV 凭据、证书固定或本地文件。
维护者会在确认后尽快回复；在修复发布前请避免公开细节。

## 支持版本

只支持**最新发布版**（GitHub Releases 的 Latest）。旧版本不再单独回补安全修复；
升级方式见 README 的「云编译」与 Releases 页面。

## 安全边界

- WebDAV 同步是用户显式配置的可选功能；不配置、不启用时应用不发起网络请求；
- 关于页是离线快照，不执行 JavaScript、不加载远程资源、不写 WebView 缓存；
- 自签名证书按 TOFU 指纹固定，指纹变化会再次要求用户确认；不会无条件信任所有证书；
- 备份会包含 WebDAV 口令（`hello_prefs`），这是 v8.2.0 起为换机迁移刻意接受的取舍。
