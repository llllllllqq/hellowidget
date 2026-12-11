package moe.hellowidget

import android.app.Application
import android.graphics.Color
import android.os.Looper
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowDialog

/**
 * v8.8.0 设置页的结构回归：
 * - 小组件字号与编辑器字号显示为两个独立的值；
 * - 两个「字号行」都能打开点选列表（不再是滑杆）；
 * - 恢复默认只重置外观，并同时重置两组字号与 ARGB 背景。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@LooperMode(LooperMode.Mode.PAUSED)
class SettingsActivityTest {

    private val app: Application get() = RuntimeEnvironment.getApplication()

    @Before
    fun clearPrefs() {
        app.prefs.edit().clear().commit()
    }

    @Test
    fun fontRows_showIndependentValues_andAreClickable() {
        app.prefs.edit()
            .putFloat(WidgetSettings.KEY_FONT_SIZE, 22f)
            .putFloat(EditorSettings.KEY_FONT_SIZE, 30f)
            .commit()

        val activity = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        assertEquals("22sp", activity.findViewById<TextView>(R.id.font_size_value).text.toString())
        assertEquals(
            "30sp",
            activity.findViewById<TextView>(R.id.editor_font_size_value).text.toString()
        )

        activity.findViewById<android.view.View>(R.id.font_size_row).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val dialog = ShadowDialog.getLatestDialog() as? AlertDialog
        assertNotNull("点小组件字号行必须打开点选列表", dialog)
        assertTrue(dialog!!.isShowing)
        dialog.dismiss()

        activity.findViewById<android.view.View>(R.id.editor_font_size_row).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val editorDialog = ShadowDialog.getLatestDialog() as? AlertDialog
        assertNotNull("点编辑器字号行必须打开点选列表", editorDialog)
        assertTrue(editorDialog!!.isShowing)
    }

    @Test
    fun reset_restoresBothFontSizesAndArgbBackground() {
        app.prefs.edit()
            .putFloat(WidgetSettings.KEY_FONT_SIZE, 28f)
            .putFloat(EditorSettings.KEY_FONT_SIZE, 32f)
            .putInt(WidgetSettings.KEY_BG_ARGB, Color.argb(0x40, 1, 2, 3))
            .putInt(EditorSettings.KEY_LIGHT_BG, Color.RED)
            .commit()

        val activity = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        activity.findViewById<android.view.View>(R.id.btn_reset).performClick()

        assertEquals(
            WidgetSettings.DEFAULT_FONT_SP,
            app.prefs.getFloat(WidgetSettings.KEY_FONT_SIZE, -1f),
            0.01f
        )
        assertEquals(
            EditorSettings.DEFAULT_FONT_SP,
            app.prefs.getFloat(EditorSettings.KEY_FONT_SIZE, -1f),
            0.01f
        )
        assertEquals(
            WidgetSettings.DEFAULT_BG_ARGB,
            app.prefs.getInt(WidgetSettings.KEY_BG_ARGB, 0)
        )
        assertEquals(
            EditorSettings.DEFAULT_LIGHT_BG,
            app.prefs.getInt(EditorSettings.KEY_LIGHT_BG, 0)
        )
    }

    @Test
    fun colorRow_isClickable_andOpensThePickerDialog() {
        val activity = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        activity.findViewById<android.view.View>(R.id.text_color_row).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val dialog = ShadowDialog.getLatestDialog() as? AlertDialog
        assertNotNull("点颜色行必须打开 RGBA 取色器", dialog)
        assertTrue(dialog!!.isShowing)
    }
}
