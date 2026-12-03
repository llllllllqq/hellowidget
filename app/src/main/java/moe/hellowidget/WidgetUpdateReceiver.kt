package moe.hellowidget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * v8.6.1：应用更新后主动刷新桌面小组件。
 *
 * 包被替换后，部分桌面会先保留旧 RemoteViews（或按 XML 默认 14sp 重新 inflate），
 * 直到下一次显式更新/缩放才重新读取设置。于是用户在设置页看到字体仍是 17sp，
 * 小组件却短暂显示成默认大小；把设置改成另一个值才会“恢复”。
 * 这里监听 `ACTION_MY_PACKAGE_REPLACED`，更新完成后立刻用当前 prefs 重建一次 RemoteViews。
 *
 * 不需要新权限；广播只由系统发出。
 */
class WidgetUpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            TextWidgetProvider.updateWidgets(context.applicationContext)
        }
    }
}
