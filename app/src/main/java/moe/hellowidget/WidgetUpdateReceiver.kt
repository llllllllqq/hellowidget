package moe.hellowidget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 小组件的主动刷新入口：
 *  - v8.6.1：`ACTION_MY_PACKAGE_REPLACED`，包更新后立刻按当前 prefs 重建 RemoteViews；
 *  - v8.8.1：`ACTION_BOOT_COMPLETED`，重启解锁后再补一次刷新，兜住部分桌面
 *    （Android 17 / HyperOS 4 实测）在解锁后只显示透明初始布局、要等用户打开应用
 *    保存一次才绑定的情况。
 *
 * 为什么用 `BOOT_COMPLETED` 而不是 `LOCKED_BOOT_COMPLETED`：本应用不是
 * directBootAware，正文与 prefs 都在 credential encrypted storage；开机后必须先完成
 * 用户解锁才能读取。官方 Direct Boot 文档也把 `BOOT_COMPLETED` 作为「应用只做后台
 * 延迟动作」时的解锁后通知（`kb://android/privacy-and-security/direct-boot`）。
 *
 * `RECEIVE_BOOT_COMPLETED` 权限在 v7.9 就已因 JobScheduler 的 setPersisted 声明，
 * 这里没有新增权限；广播只由系统发出。
 */
class WidgetUpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_BOOT_COMPLETED -> TextWidgetProvider.updateWidgets(context.applicationContext)
        }
    }
}
