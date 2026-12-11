package moe.hellowidget

import android.app.Application
import android.util.TypedValue
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/**
 * v8.8.0：编辑器字号与小组件字号**分开**。
 *
 * 旧版本两者共用 [WidgetSettings.KEY_FONT_SIZE]；现在编辑器读
 * [EditorSettings.KEY_FONT_SIZE]，新键缺失时回退到旧键以保证升级平滑。
 * 小组件侧仍走 v8.6.1 的「应用进程算 px」路径，见 WidgetBehaviourTest。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@LooperMode(LooperMode.Mode.PAUSED)
class MainActivityEditorFontSizeTest {

    private val app: Application get() = RuntimeEnvironment.getApplication()

    /** sp → px（与 setTextSize 内部用的是同一套度量，避免依赖模拟器密度） */
    private fun px(sp: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, app.resources.displayMetrics)

    @Test
    fun editorFontSize_usesTheEditorSetting_notTheWidgetSetting() {
        app.prefs.edit()
            .putFloat(WidgetSettings.KEY_FONT_SIZE, 28f)
            .putFloat(EditorSettings.KEY_FONT_SIZE, 18f)
            .apply()

        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        awaitEditorEnabled(activity)

        assertEquals(
            "编辑器字号必须读 EditorSettings.KEY_FONT_SIZE，不能继续跟小组件共用",
            px(18f),
            editorOf(activity).textSize,
            0.01f
        )
    }

    @Test
    fun editorFontSize_fallsBackToLegacySharedValue_whenEditorKeyIsMissing() {
        // v8.7.0 及更早只有 widget_font_size；升级后编辑器不能突然变回 14sp。
        app.prefs.edit().putFloat(WidgetSettings.KEY_FONT_SIZE, 22f).apply()

        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        awaitEditorEnabled(activity)

        assertEquals(
            "编辑器新键缺失时应回退到旧版共享字号",
            px(22f),
            editorOf(activity).textSize,
            0.01f
        )
    }

    @Test
    fun editorFontSize_defaultsToFourteen() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        awaitEditorEnabled(activity)

        assertEquals(
            px(EditorSettings.DEFAULT_FONT_SP),
            editorOf(activity).textSize,
            0.01f
        )
    }

    @Test
    fun editorFontSize_isReappliedAfterComingBackFromSettings() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        awaitEditorEnabled(activity)

        // 用户在设置页把编辑器字号改成 30sp，小组件仍是 20sp，然后返回编辑页。
        app.prefs.edit()
            .putFloat(WidgetSettings.KEY_FONT_SIZE, 20f)
            .putFloat(EditorSettings.KEY_FONT_SIZE, 30f)
            .apply()
        controller.pause().resume()

        assertEquals(
            "从设置页返回后编辑器字号必须跟着编辑器设置更新",
            px(30f),
            editorOf(activity).textSize,
            0.01f
        )
    }
}
