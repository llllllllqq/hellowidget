package moe.hellowidget

import android.content.Context
import android.content.Intent
import android.util.TypedValue
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import androidx.annotation.VisibleForTesting
import kotlinx.coroutines.runBlocking

/**
 * 为桌面小组件提供文本数据的服务。
 *
 * 这是"绑定式"服务（Bound Service）：只有桌面(Launcher)需要渲染小组件内容时
 * 才会被系统临时绑定启动，渲染/滑动结束后即停止。
 * 不需要常驻后台、没有定时轮询、不消耗电量。
 *
 * 渲染策略：整段内容作为【单条】列表项渲染（getCount() = 1）。
 * - TextView 按小组件宽度自动软换行，行高正常，原内容中的 \n 自然保留
 * - 内容长 → 单项自动超高 → ListView 原生上下滚动阅读
 * - 内容短 → 列表只有文字那么高，下方空白由根容器承接点击（见 widget_layout.xml）
 *
 * v8.5.0：**工厂不再接收 widget id，也不再计算任何尺寸** —— 它只负责"把内容放进
 * 一条列表项"，高度完全交给文字自己决定。旧实现要读 `OPTION_APPWIDGET_MIN_HEIGHT`
 * 再算 `setMinimumHeight`，正是"短内容误滚动"与「防误触余量」的来源。
 */
class TextWidgetService : RemoteViewsService() {

    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory =
        TextWidgetFactory(applicationContext)

    /** `internal` 是给 Robolectric 用例直接构造工厂用的（见 WidgetBehaviourTest） */
    @VisibleForTesting
    internal class TextWidgetFactory(private val context: Context) : RemoteViewsFactory {

        /** 待展示的完整内容（单条渲染） */
        private var content: String = ""

        override fun onCreate() {
            reload()
        }

        /** 数据变化（文本保存 / 外观设置变化）时由框架在后台线程调用 */
        override fun onDataSetChanged() {
            reload()
        }

        /**
         * 重新读取要展示的内容。
         *
         * v8.4.0：读盘失败不再当成"空便签"——那会让用户以为内容没了。现在失败时
         * 明确显示「内容读取失败」提示，等下次数据变化（应用里保存成功后
         * `notifyAppWidgetViewDataChanged`）再重试。
         *
         * v8.8.3：`RemoteViewsFactory` 是系统回调的同步接口，这里仍在 binder 线程
         * `runBlocking`；API 31+ 的 Provider 路径已经改在 IO 协程里读取，
         * 不要让这里的阻塞读回到主线程。
         */
        private fun reload() {
            content = runBlocking { loadWidgetDisplayText(context) }
        }

        override fun onDestroy() {
            content = ""
        }

        override fun getCount(): Int = 1

        override fun getViewAt(position: Int): RemoteViews =
            buildWidgetItemViews(context, content)

        override fun getLoadingView(): RemoteViews? = null

        override fun getViewTypeCount(): Int = 1

        override fun hasStableIds(): Boolean = false

        override fun getItemId(position: Int): Long = position.toLong()
    }
}


/**
 * 读取小组件要显示的文字：成功 → 原文（空内容显示「点此编辑」），读失败 → 明确错误文案。
 *
 * 这个 helper 同时服务 API 24–30 的 [TextWidgetService] 与 API 31+ 的直接集合项；
 * 两套路径必须显示完全相同的文案，否则同一份数据会在不同 Android 版本上表现不一致。
 *
 * v8.8.3：改为挂起函数，由 [TextWidgetService] 的 binder 线程（`runBlocking`）和
 * API 31+ 的 IO 协程调用；调用方自己决定线程，避免在保存主线程 / 广播主线程里读盘。
 */
internal suspend fun loadWidgetDisplayText(context: Context): String =
    when (val read = ContentStore.readResult()) {
        is ContentRead.Success -> read.text.ifBlank { context.getString(R.string.widget_empty_hint) }
        is ContentRead.Failed -> context.getString(R.string.widget_read_failed)
    }

/**
 * 组装单条列表项（小组件正文）。
 *
 * v8.6.1：先在本应用进程按 sp 算成 px，再以 COMPLEX_UNIT_PX 下发。
 *
 * 不能把 sp 直接交给桌面：RemoteViews 的 setFloat("setTextSize") 会在**桌面进程**
 * 里按桌面的 scaledDensity/density 解释，桌面与应用的字体缩放/密度不一致时，
 * 同一个“17sp”会显示成不同大小（常见于 HyperOS 等自有桌面）。
 * 用应用自己的 displayMetrics 算好 px 后，小组件拿到的是确定的物理像素。
 *
 * 这段 px 换算同时被 API 24–30 的工厂与 API 31+ 的直接集合项复用，不能只在其中
 * 一条路径上保留 —— 否则升级 Android 版本会重新引入 v8.6.1 的字号 bug。
 */
internal fun buildWidgetItemViews(context: Context, content: String): RemoteViews {
    val item = RemoteViews(context.packageName, R.layout.widget_list_item)
    item.setTextViewText(R.id.widget_item_text, content)

    val fontPx = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        WidgetSettings.fontSp(context),
        context.resources.displayMetrics
    )
    item.setTextViewTextSize(
        R.id.widget_item_text,
        TypedValue.COMPLEX_UNIT_PX,
        fontPx
    )
    item.setInt(R.id.widget_item_text, "setTextColor", WidgetSettings.textColor(context))

    // 点击 → 通过列表模板打开主界面
    item.setOnClickFillInIntent(R.id.widget_item_text, Intent())
    return item
}
