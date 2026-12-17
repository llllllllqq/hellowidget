package moe.hellowidget

import android.app.Application
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetHostView
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Looper
import android.os.UserManager
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.ListView
import android.widget.TextView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import moe.hellowidget.sync.SyncSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference

/**
 * v8.5.0：小组件「整块可点」的新契约。
 *
 * 旧实现（v5.6~v8.4.0）把唯一的列表项撑到「宿主报告的小组件高度 − 防误触余量」，
 * 于是 item 高度是估算值的函数：估算值大于实际可视高度时短内容会多出滚动余量，
 * 点击被吞掉（v5.8「短内容误滚动半行」）。新实现把点击交给**根容器**、列表按内容高度，
 * 估算与余量全部删除。
 *
 * CI 里没有能力创建真正的桌面宿主（`AppWidgetHost.allocateAppWidgetId` 需要系统级签名
 * 权限），所以「点文字下方空白能打开应用」这条只能拆成两半来钉：
 *  1. 布局几何：短内容时列表只占文字那么高，且文字下方那片区域由根容器接收触摸；
 *  2. 组装结果：Provider 产出的 RemoteViews 里，点击确实挂在根容器上、背景也画在根上。
 * 真正的桌面行为（系统把点击投递给 PendingIntent）仍由用户真机验收。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@LooperMode(LooperMode.Mode.PAUSED)
class WidgetBehaviourTest {

    private val app: Application get() = RuntimeEnvironment.getApplication()

    @After
    fun tearDown() {
        ContentStore.readOverride = null
        ContentStore.writeOverride = null
        app.prefs.edit().clear().commit()
    }

    // ---------- 布局几何 ----------

    @Test
    fun widgetLayout_listIsContentHeight_soBlankAreaBelongsToTheRoot() {
        val (root, list) = inflateWidget()

        assertTrue(
            "根布局必须是普通容器（可挂 PendingIntent），不能是 ListView 本身",
            root is FrameLayout
        )
        assertEquals(
            "列表必须 wrap_content：写成 match_parent 会把文字下方的空白也圈进列表，" +
                "根容器就收不到那片区域的点击（旧方案由此才需要把列表项撑高）",
            ViewGroup.LayoutParams.WRAP_CONTENT,
            list.layoutParams.height
        )

        list.adapter = linesAdapter("只有一行短内容")
        layoutWidget(root)
        assertTrue("短内容时列表只应占文字那么高，下方必须留出空白", list.height < root.height)
    }

    @Test
    fun tapOnBlankAreaBelowText_isReceivedByTheRoot() {
        val (root, list) = inflateWidget()
        list.adapter = linesAdapter("一行")

        // 必须挂到真实的窗口上再点：View 的点击是在 ACTION_UP 时把 PerformClick **post 到主线程**的，
        // 未 attach 的 View 会把它排进 RunQueue 且永远不执行 —— 第一版用例因此误判成"空白没接住点击"。
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        activity.setContentView(root)
        shadowOf(Looper.getMainLooper()).idle() // 让窗口 attach 与首帧布局跑完
        layoutWidget(root)                     // 再按"桌面给的小组件尺寸"强制布局一次

        assertTrue("前置条件：短内容下方必须有空白", list.bottom < root.height)

        var rootClicked = false
        root.setOnClickListener { rootClicked = true }

        val blankY = (list.bottom + (root.height - list.bottom) / 2).toFloat()
        dispatchTap(root, x = 20f, y = blankY)
        shadowOf(Looper.getMainLooper()).idle() // 执行 ACTION_UP 时 post 出来的 PerformClick

        assertTrue("文字下方的空白必须由根容器接住点击（短内容也能点开应用）", rootClicked)
    }

    @Test
    fun longContent_scrollsInsideTheWidget_andNeverOverflowsTheRoot() {
        val (root, list) = inflateWidget()
        val manyLines = (1..200).map {
            "第 $it 行：用来撑满小组件高度，验证长内容仍然可以在桌面上下滚动阅读"
        }
        list.adapter = ArrayAdapter(app, R.layout.widget_list_item, manyLines)
        layoutWidget(root)

        assertTrue(
            "列表高度不得超过小组件高度（超出会被父布局裁掉、且自身不再有滚动余量）",
            list.height <= root.height
        )
        assertTrue("长内容必须能在小组件内滚动", list.canScrollVertically(1))
        assertTrue(
            "可见的最后一项目前不应该是列表末尾（否则根本滚不动）",
            list.lastVisiblePosition < list.count - 1
        )
    }

    // ---------- 组装结果（Provider） ----------

    @Test
    fun provider_putsClickAndBackgroundOnTheRootContainer() {
        app.prefs.edit()
            .putInt(WidgetSettings.KEY_BG_COLOR, Color.RED)
            .putInt(WidgetSettings.KEY_BG_ALPHA, 100)
            .commit()

        val root = TextWidgetProvider.buildWidgetViews(app, appWidgetId = 7, content = "")
            .apply(app, null)
        val list = root.findViewById<ListView>(R.id.widget_list)

        assertTrue("Provider 产出的根必须是 FrameLayout（widget_layout 的根）", root is FrameLayout)
        assertEquals(
            "列表仍必须是 wrap_content（高度交给内容）",
            ViewGroup.LayoutParams.WRAP_CONTENT,
            list.layoutParams.height
        )
        assertTrue(
            "点击必须挂在根容器上：列表之外的空白由它接收（列表项点击走 template + fill-in）",
            root.hasOnClickListeners()
        )
        assertEquals(
            "背景色必须画在根容器上（列表只有内容那么高，其余面积由根绘制）",
            Color.RED,
            (root.background as ColorDrawable).color
        )
    }

    // ---------- 列表数据（RemoteViewsFactory） ----------

    @Test
    fun factory_rendersSavedContentAsOneItem_withoutStretchingIt() {
        assertTrue("前置条件：写入内容", runBlocking { ContentStore.write("第一行\n第二行") })

        val factory = TextWidgetService.TextWidgetFactory(app)
        factory.onCreate()

        assertEquals("整段内容仍作为单条列表项渲染", 1, factory.getCount())
        val item = factory.getViewAt(0).apply(app, null) as TextView
        assertEquals("第一行\n第二行", item.text.toString())
        assertEquals(
            "列表项不能再被撑高（旧实现会按宿主报告的高度 setMinimumHeight）",
            0,
            item.minimumHeight
        )
    }

    @Test
    fun factory_appliesConfiguredFontSizeAsExactPixels() {
        // v8.6.1：字体大小必须按应用自己的 scaledDensity 算成 px 下发。
        // 旧实现把 17 交给桌面进程的 setTextSize(float)，桌面与应用字体缩放/密度不一致时
        // 会渲染成不同大小；这里钉住“设置 17sp → 实际 px 正好是应用算出来的值”。
        app.prefs.edit().putFloat(WidgetSettings.KEY_FONT_SIZE, 17f).commit()
        val factory = TextWidgetService.TextWidgetFactory(app)
        factory.onCreate()

        val item = factory.getViewAt(0).apply(app, null) as TextView
        val expectedPx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            17f,
            app.resources.displayMetrics
        )
        assertEquals(expectedPx, item.textSize, 0.01f)
    }

    @Test
    fun factory_widgetFontSize_isIndependentFromEditorFontSize() {
        // v8.8.0：两组字号分开后，编辑器设置不能偷偷改变桌面小组件。
        app.prefs.edit()
            .putFloat(WidgetSettings.KEY_FONT_SIZE, 14f)
            .putFloat(EditorSettings.KEY_FONT_SIZE, 30f)
            .commit()
        val factory = TextWidgetService.TextWidgetFactory(app)
        factory.onCreate()

        val item = factory.getViewAt(0).apply(app, null) as TextView
        val expectedPx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            14f,
            app.resources.displayMetrics
        )
        assertEquals(
            "小组件字号必须仍然是 14sp（不能读成编辑器字号）",
            expectedPx,
            item.textSize,
            0.01f
        )
    }

    @Test
    fun provider_sdk31_embedsSavedContentDirectly_withoutRemoteViewsService() {
        // v8.8.1：Android 17 会把旧 Intent 适配器在更新时自绑定 RemoteViewsService；
        // 重启解锁期绑定超时就会提交空集合。API 31+ 改为直接携带 RemoteCollectionItems，
        // 这里验证列表已经包含内容，不依赖任何服务绑定。
        assertTrue("前置条件：写入内容", runBlocking { ContentStore.write("重启后仍显示") })
        app.prefs.edit().putFloat(WidgetSettings.KEY_FONT_SIZE, 17f).commit()

        // RemoteViews 的集合适配器动作只对 AppWidgetHostView 生效（真实桌面就是这种父容器）。
        val hostView = AppWidgetHostView(app)
        val displayText = runBlocking { loadWidgetDisplayText(app) }
        val root = TextWidgetProvider.buildWidgetViews(
            app,
            appWidgetId = 12,
            content = displayText
        ).apply(app, hostView)
        val list = root.findViewById<ListView>(R.id.widget_list)
        val adapter = list.adapter
        assertNotNull("API 31+ 的列表必须直接带上集合项", adapter)
        assertEquals("整段内容仍作为单条列表项", 1, adapter!!.count)

        val item = adapter.getView(0, null, list) as TextView
        assertEquals("重启后仍显示", item.text.toString())
        val expectedPx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            17f,
            app.resources.displayMetrics
        )
        assertEquals(
            "直接集合项仍必须按应用进程算出的 px 下发（v8.6.1 的回归锚点）",
            expectedPx,
            item.textSize,
            0.01f
        )
    }

    @Test
    fun provider_usesArgbBackground_includingAlpha() {
        val argb = Color.argb(128, 0x12, 0x34, 0x56)
        app.prefs.edit()
            .putInt(WidgetSettings.KEY_BG_ARGB, argb)
            .commit()

        val root = TextWidgetProvider.buildWidgetViews(app, appWidgetId = 9, content = "")
            .apply(app, null)
        assertEquals(
            "根容器必须拿到完整的 ARGB（v8.8.0 手动 RGBA 的 A 通道不能被丢掉）",
            argb,
            (root.background as ColorDrawable).color
        )
    }

    @Test
    fun factory_emptyContent_showsEmptyHint() {
        assertTrue("前置条件：写入空内容", runBlocking { ContentStore.write("") })

        val factory = TextWidgetService.TextWidgetFactory(app)
        factory.onCreate()

        val item = factory.getViewAt(0).apply(app, null) as TextView
        assertEquals(app.getString(R.string.widget_empty_hint), item.text.toString())
    }

    @Test
    fun factory_readFailure_showsReadFailedInsteadOfBlank() {
        ContentStore.readOverride = { ContentRead.Failed(IOException("模拟读失败")) }

        val factory = TextWidgetService.TextWidgetFactory(app)
        factory.onCreate()

        val item = factory.getViewAt(0).apply(app, null) as TextView
        assertEquals(
            "读盘失败不能显示成空白/空便签（v8.4.0 审计修复）",
            app.getString(R.string.widget_read_failed),
            item.text.toString()
        )
    }

    @Test
    fun service_buildsFactoryFromIntentWithoutWidgetId() {
        // 新实现不需要 EXTRA_APPWIDGET_ID，也不需要读 OPTION_APPWIDGET_MIN_HEIGHT
        val service = Robolectric.buildService(TextWidgetService::class.java).create().get()
        val factory = service.onGetViewFactory(Intent())
        factory.onCreate()

        assertEquals(1, factory.getCount())
        assertNotNull("列表项视图必须能正常创建", factory.getViewAt(0))
    }

    @Test
    fun asyncRefresh_readsContentOnIoThread_notOnTheCallingThread() {
        // v8.8.3：保存后的 MainActivity 主线程、BroadcastReceiver.onReceive、JobService.onStartJob
        // 都可能调用刷新；API 31+ 会读 DataStore，读盘不能发生在调用线程（主线程）。
        val userManager = app.getSystemService(UserManager::class.java)
        shadowOf(userManager).setUserUnlocked(true)
        val manager = AppWidgetManager.getInstance(app)
        shadowOf(manager).bindAppWidgetId(
            31,
            ComponentName(app, TextWidgetProvider::class.java)
        )

        val callerThread = Thread.currentThread()
        val readThread = AtomicReference<Thread?>(null)
        ContentStore.readOverride = {
            readThread.set(Thread.currentThread())
            ContentRead.Success("异步刷新")
        }

        val job = TextWidgetProvider.updateWidgetsAsync(app, intArrayOf(31))
        runBlocking { job.join() }

        assertNotNull("API 31+ 直接集合项必须读取内容", readThread.get())
        assertNotSame(
            "读盘不得发生在调用线程（主线程保存 / 广播 / JobService 回调）",
            callerThread,
            readThread.get()
        )
    }

    @Test
    fun backExit_waitsForWidgetRefresh_beforeFinish() {
        // v8.8.4：v8.8.3 的 fire-and-forget 会让返回键先 finish，进程进入 cached 后异步刷新
        // 可能被冻结 / 回收，桌面要等下次退出才更新。退出路径必须等刷新提交后再 finish。
        assertTrue("前置条件：写入内容", runBlocking { ContentStore.write("旧内容") })
        shadowOf(app.getSystemService(UserManager::class.java)).setUserUnlocked(true)
        val manager = AppWidgetManager.getInstance(app)
        shadowOf(manager).bindAppWidgetId(
            77,
            ComponentName(app, TextWidgetProvider::class.java)
        )
        SyncSettings.setEnabled(app, false)

        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        awaitEditorEnabled(activity)
        editorOf(activity).setText("新内容")

        val readEntered = CompletableDeferred<Unit>()
        val releaseRead = CompletableDeferred<Unit>()
        ContentStore.readOverride = {
            readEntered.complete(Unit)
            releaseRead.await()
            ContentRead.Success("新内容")
        }

        activity.onBackPressedDispatcher.onBackPressed()
        val deadline = System.currentTimeMillis() + 5_000
        try {
            while (!readEntered.isCompleted && System.currentTimeMillis() < deadline) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }
            assertTrue("返回键退出必须触发小组件刷新（读到内容）", readEntered.isCompleted)

            idleMain()
            assertFalse(
                "小组件刷新完成前不得 finish（退出后进程进入 cached 可能冻结/回收刷新）",
                activity.isFinishing
            )
        } finally {
            releaseRead.complete(Unit)
        }

        awaitMainIdle { activity.isFinishing }
        assertTrue("刷新完成后应正常退出", activity.isFinishing)

        val scheduler = app.getSystemService(JobScheduler::class.java)
        assertNotNull(
            "退出保存必须排一次 8 秒延迟补刷：桌面宿主/进程可能漏收立即刷新",
            scheduler.getPendingJob(WidgetRefreshJobService.JOB_ID)
        )
    }

    // ---------- 工具 ----------

    private fun inflateWidget(): Pair<View, ListView> {
        val root = LayoutInflater.from(app).inflate(R.layout.widget_layout, null)
        return root to root.findViewById(R.id.widget_list)
    }

    private fun linesAdapter(vararg lines: String): ArrayAdapter<String> =
        ArrayAdapter(app, R.layout.widget_list_item, lines.toList())

    /** 按给定的「小组件尺寸」测量并布局，模拟桌面量出来的固定大小 */
    private fun layoutWidget(
        root: View,
        widthPx: Int = 400,
        heightPx: Int = 400
    ) {
        root.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, widthPx, heightPx)
    }

    private fun dispatchTap(target: View, x: Float, y: Float) {
        target.dispatchTouchEvent(
            MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, x, y, 0)
        )
        target.dispatchTouchEvent(
            MotionEvent.obtain(0L, 80L, MotionEvent.ACTION_UP, x, y, 0)
        )
    }
}
