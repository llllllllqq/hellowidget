package moe.hellowidget

import android.app.Application
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * v8.8.0 外观设置的数据迁移与纯函数：
 * - 旧版「RGB + 百分比」背景迁移到完整 ARGB；
 * - 编辑器字号从旧共享键回退；
 * - RGBA 十六进制格式与半透明合成。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppearanceSettingsTest {

    private val app: Application get() = RuntimeEnvironment.getApplication()

    @Before
    fun clearPrefs() {
        app.prefs.edit().clear().commit()
    }

    @Test
    fun effectiveBgColor_prefersTheNewArgbKey() {
        app.prefs.edit()
            .putInt(WidgetSettings.KEY_BG_ARGB, Color.argb(64, 1, 2, 3))
            // 旧键同时存在时也不能盖过新键。
            .putInt(WidgetSettings.KEY_BG_COLOR, Color.RED)
            .putInt(WidgetSettings.KEY_BG_ALPHA, 100)
            .commit()

        assertEquals(
            Color.argb(64, 1, 2, 3),
            WidgetSettings.effectiveBgColor(app)
        )
    }

    @Test
    fun effectiveBgColor_migratesLegacyRgbAndPercent() {
        app.prefs.edit()
            .putInt(WidgetSettings.KEY_BG_COLOR, Color.RED)
            .putInt(WidgetSettings.KEY_BG_ALPHA, 50)
            .commit()

        assertEquals(
            "旧版 50% 必须迁移成 127/255，而不是丢掉 alpha",
            Color.argb(127, 255, 0, 0),
            WidgetSettings.effectiveBgColor(app)
        )
    }

    @Test
    fun effectiveBgColor_legacyTransparentStaysTransparent() {
        app.prefs.edit()
            .putInt(WidgetSettings.KEY_BG_COLOR, Color.TRANSPARENT)
            .putInt(WidgetSettings.KEY_BG_ALPHA, 100)
            .commit()

        assertEquals(Color.TRANSPARENT, WidgetSettings.effectiveBgColor(app))
    }

    @Test
    fun effectiveBgColor_zeroAlphaIsTransparent_evenWithRgb() {
        app.prefs.edit()
            .putInt(WidgetSettings.KEY_BG_ARGB, Color.argb(0, 0x12, 0x34, 0x56))
            .commit()

        assertEquals(Color.TRANSPARENT, WidgetSettings.effectiveBgColor(app))
    }

    @Test
    fun editorFontSize_fallsBackToLegacySharedKey_thenBecomesIndependent() {
        app.prefs.edit().putFloat(WidgetSettings.KEY_FONT_SIZE, 22f).commit()
        assertEquals(22f, EditorSettings.fontSp(app), 0.01f)

        app.prefs.edit().putFloat(EditorSettings.KEY_FONT_SIZE, 18f).commit()
        assertEquals(18f, EditorSettings.fontSp(app), 0.01f)

        // 之后再改小组件字号，编辑器不应跟着变。
        app.prefs.edit().putFloat(WidgetSettings.KEY_FONT_SIZE, 30f).commit()
        assertEquals(18f, EditorSettings.fontSp(app), 0.01f)
    }

    @Test
    fun formatArgb_usesAarrggbb() {
        assertEquals("#12345678", formatArgb(Color.argb(0x12, 0x34, 0x56, 0x78)))
        assertEquals("#FFFFFFFF", formatArgb(Color.WHITE))
    }

    @Test
    fun compositeOver_precomposesTranslucentColor() {
        assertEquals(
            Color.rgb(255, 127, 127),
            EditorSettings.compositeOver(Color.argb(128, 255, 0, 0), Color.WHITE)
        )
        assertEquals(
            Color.rgb(0x12, 0x34, 0x56),
            EditorSettings.compositeOver(Color.rgb(0x12, 0x34, 0x56), Color.WHITE)
        )
    }
}
