package moe.hellowidget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.UserManager
import android.util.Log
import android.widget.RemoteViews
import android.widget.RemoteViews.RemoteCollectionItems
import androidx.annotation.RequiresApi
import androidx.annotation.VisibleForTesting

/**
 * 小组件入口：把「背景 + 点击 + 列表数据」组装成 RemoteViews 交给桌面。
 *
 * v8.5.0 的点击模型（见 [buildWidgetViews]）：
 *  - **根容器**（`widget_root`，FrameLayout）承接点击 → 短内容时文字下方那片空白也可点；
 *  - **列表项**走 `setPendingIntentTemplate` + 工厂/直接集合项里的 `setOnClickFillInIntent`
 *    （官方唯一受支持的做法），所以点文字同样是打开应用。
 *
 * 绝不能对 `ListView` 本身调用 `setOnClickPendingIntent`：部分桌面（含 MIUI）会因此
 * 让整个小组件加载失败。根容器是普通 ViewGroup，不受这条限制。
 *
 * v8.8.1：API 31+ 改用 `RemoteCollectionItems` 直接携带单条列表项，不再依赖
 * `RemoteViewsService`（API 24–30 仍保留旧路径）。原因不是「桌面不刷新」这么简单：
 * Android 17 的 `AppWidgetManager.tryAdapterConversion()` 会把
 * `setRemoteAdapter(int, Intent)` 在更新时转换成 `RemoteCollectionItems`，转换过程
 * 由应用进程自绑定 `RemoteViewsService`，最多等 20 秒；重启解锁后的系统繁忙期若绑定
 * 超时/失败，框架会把集合替换成空列表（且没有回退到旧 RemoteViews），桌面就只剩
 * 透明初始布局。打开应用后保存一次会重新触发更新，此时系统已空闲，绑定成功，文字才
 * 出现。直接携带集合项后不再有这条绑定链路；同时保留开机完成后的补刷兜底。
 */
class TextWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        try {
            updateWidgets(context, appWidgetIds)
        } catch (e: Exception) {
            Log.e(TAG, "立即刷新小组件失败，等待延迟补刷", e)
        } finally {
            // 解锁/桌面恢复的窗口可能没过完；固定 id 的一次性任务在 8 秒后再补一次。
            WidgetRefreshJobService.schedule(context)
        }
    }

    // 不再重写 onAppWidgetOptionsChanged：v8.5.0 起小组件内容的高度与宿主报告尺寸无关，
    // 缩放由桌面重新布局（ListView wrap_content 自动重排），不需要我们再重建 RemoteViews。

    companion object {

        private const val TAG = "TextWidgetProvider"

        /** 根容器点击（打开应用）与列表项模板点击用不同 requestCode，避免两个 PendingIntent 互相复用 */
        private const val REQUEST_OPEN_APP_ROOT = 0
        private const val REQUEST_OPEN_APP_ITEM = 1

        /**
         * 刷新所有已添加的桌面小组件。
         * 可从 [MainActivity.saveContent]、[SettingsActivity.persist]、
         * [WidgetUpdateReceiver]（包更新 / 开机完成）与系统 `APPWIDGET_UPDATE` 调用。
         *
         * API 31+ 在更新前只读一次内容，把列表项直接塞进 RemoteViews；
         * API 24–30 仍只更新 RemoteViews，然后通知框架重新读取 [TextWidgetService]。
         */
        fun updateWidgets(context: Context, appWidgetIds: IntArray? = null) {
            // 解锁前 AppWidgetManager 会抛 "User 0 must be unlocked for widgets to be
            // available"；此时不能硬调，排一次解锁后的延迟刷新。
            if (!isUserUnlocked(context)) {
                Log.i(TAG, "用户尚未解锁，跳过立即刷新并排期补刷")
                WidgetRefreshJobService.schedule(context)
                return
            }

            val manager = AppWidgetManager.getInstance(context)
            val ids = appWidgetIds
                ?: manager.getAppWidgetIds(
                    ComponentName(context, TextWidgetProvider::class.java)
                )

            if (ids.isEmpty()) {
                Log.i(TAG, "没有已添加的小组件，跳过刷新")
                return
            }

            Log.i(
                TAG,
                "刷新小组件：ids=${ids.size} direct=${Build.VERSION.SDK_INT >= Build.VERSION_CODES.S}"
            )

            val directContent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                loadWidgetDisplayText(context)
            } else {
                null
            }

            ids.forEach { id ->
                manager.updateAppWidget(id, buildWidgetViews(context, id, directContent))
            }

            // API 31+ 的文字已经在 RemoteViews 里，不再走已弃用的
            // notifyAppWidgetViewDataChanged（Android 17 转换路径还会额外自绑定服务）。
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                manager.notifyAppWidgetViewDataChanged(ids, R.id.widget_list)
            }
        }

        /**
         * 组装一个小组件的 RemoteViews。
         *
         * `internal` 是给 Robolectric 用例用的：CI 里没有能力创建真正的桌面宿主
         * （`AppWidgetHost.allocateAppWidgetId` 需要系统级签名权限），所以「根容器可点」
         * 这条只能通过 apply 后的视图树来钉住，见 `WidgetBehaviourTest`。
         *
         * @param content 仅 API 31+ 使用；由 [updateWidgets] 批量读一次后传入。
         *   测试或旧调用点不传时，API 31+ 会自行读一次；API 24–30 不读（内容由服务提供）。
         */
        @VisibleForTesting
        internal fun buildWidgetViews(
            context: Context,
            appWidgetId: Int,
            content: String? = null
        ): RemoteViews =
            RemoteViews(context.packageName, R.layout.widget_layout).apply {
                // 背景画在根容器上：列表只有内容那么高，其余面积由根绘制（颜色含透明度）
                setInt(
                    R.id.widget_root,
                    "setBackgroundColor",
                    WidgetSettings.effectiveBgColor(context)
                )

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val displayText = content ?: loadWidgetDisplayText(context)
                    setRemoteAdapter(
                        R.id.widget_list,
                        buildRemoteCollectionItems(context, displayText)
                    )
                } else {
                    // API 24–30：保留 RemoteViewsService（旧桌面只认 Intent 适配器）。
                    // 官方 Collection widgets 文档仍记录这条路径；它要求宿主按需绑定服务。
                    val serviceIntent = Intent(context, TextWidgetService::class.java).apply {
                        data = Uri.parse("widget://${context.packageName}/$appWidgetId")
                    }
                    setRemoteAdapter(R.id.widget_list, serviceIntent)
                }

                // 短内容时列表下方的空白属于根容器 —— 点它同样打开应用
                setOnClickPendingIntent(
                    R.id.widget_root,
                    openAppPendingIntent(context, REQUEST_OPEN_APP_ROOT)
                )

                // 列表项（文字）点击：template + fill-in（官方支持，安全）
                setPendingIntentTemplate(
                    R.id.widget_list,
                    openAppPendingIntent(context, REQUEST_OPEN_APP_ITEM)
                )
            }

        private fun isUserUnlocked(context: Context): Boolean {
            val userManager = context.getSystemService(UserManager::class.java) ?: return true
            return userManager.isUserUnlocked
        }

        /**
         * API 31+：把唯一一条列表项直接放进 RemoteCollectionItems。
         *
         * 官方 Collection widgets 文档明确推荐这种小集合用直接传递，优点不只是省去
         * RemoteViewsService：它还避开 Android 17 在更新时对旧 Intent 适配器的转换，
         * 后者在开机解锁的系统繁忙期可能超时并静默提交空集合（见类注释）。
         */
        @RequiresApi(Build.VERSION_CODES.S)
        private fun buildRemoteCollectionItems(
            context: Context,
            content: String
        ): RemoteCollectionItems =
            RemoteCollectionItems.Builder()
                .addItem(0L, buildWidgetItemViews(context, content))
                .setViewTypeCount(1)
                .build()

        private fun openAppPendingIntent(context: Context, requestCode: Int): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            // minSdk 24 起 FLAG_IMMUTABLE（API 23+）恒可用
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            return PendingIntent.getActivity(context, requestCode, intent, flags)
        }
    }
}
