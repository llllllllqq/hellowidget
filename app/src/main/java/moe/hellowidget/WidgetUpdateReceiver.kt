package moe.hellowidget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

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
        val action = intent?.action ?: return
        if (action != Intent.ACTION_MY_PACKAGE_REPLACED && action != Intent.ACTION_BOOT_COMPLETED) {
            return
        }
        Log.i(TAG, "收到 $action，刷新小组件")
        val appContext = context.applicationContext
        // 广播主线程不能同步读盘（API 31+ 刷新会读 DataStore）。goAsync 让广播在 IO
        // 协程结束前保持存活；官方文档要求仍在约 10 秒内 finish，这里只把 IO 移出主线程。
        val pending = goAsync()
        // 解锁完成 / 包替换时桌面宿主可能还没恢复，8 秒后再补一次。
        WidgetRefreshJobService.schedule(appContext)
        TextWidgetProvider.updateWidgetsAsync(appContext).invokeOnCompletion {
            pending?.finish()
        }
    }

    private companion object {
        const val TAG = "WidgetUpdateReceiver"
    }
}
