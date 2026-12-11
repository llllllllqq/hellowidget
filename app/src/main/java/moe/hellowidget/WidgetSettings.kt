package moe.hellowidget

import android.content.Context
import android.graphics.Color

/**
 * 桌面小组件外观设置：字体大小、字体颜色、背景颜色（含透明度）。
 * 所有设置存入 SharedPreferences，由设置页写入，
 * 由 TextWidgetProvider / TextWidgetService 读取并应用到小组件。
 *
 * v8.8.0：小组件字号与编辑器字号**分开**。
 * - 本对象的 [KEY_FONT_SIZE] 只服务桌面小组件；
 * - 编辑器字号改由 [EditorSettings.KEY_FONT_SIZE] 保存；
 * - 旧版本两者共用一个值，因此 [EditorSettings.fontSp] 在新键缺失时会回退读本键，
 *   保证升级后编辑器不会突然变回 14sp。
 *
 * 背景色 v8.8.0 起保存完整 ARGB（[KEY_BG_ARGB]），透明度不再单独存百分比：
 * 取色器允许手动输入 RGBA 的 A 通道，存成百分比会丢掉 1/255 的精度。
 * 旧版本的 `widget_bg_color` + `widget_bg_alpha` 仍然会被读取一次用于迁移，
 * 但新版本不再写这两个键。
 */
object WidgetSettings {

    const val KEY_FONT_SIZE = "widget_font_size"   // Float，单位 sp，只服务小组件
    const val KEY_TEXT_COLOR = "widget_text_color" // Int，ARGB
    const val KEY_BG_ARGB = "widget_bg_argb"       // Int，含 alpha 的背景色（新格式）

    // 旧格式，仅用于迁移读取；不要再写入。
    const val KEY_BG_COLOR = "widget_bg_color"     // Int，旧版 RGB（alpha 恒为 FF）
    const val KEY_BG_ALPHA = "widget_bg_alpha"     // Int，旧版 0..100 百分比

    const val DEFAULT_FONT_SP = 14f
    const val DEFAULT_TEXT_COLOR = Color.WHITE
    const val DEFAULT_BG_ARGB = Color.TRANSPARENT

    // v8.5.0 删除了 `KEY_FILL_MARGIN_DP` / `DEFAULT_FILL_MARGIN_DP`（防误触余量）：
    // 小组件改成"列表按内容高度、空白由根容器接住点击"之后不再按宿主尺寸撑高列表项，
    // 余量这个补偿参数失去了存在理由。老用户 prefs 里残留的同名键不再被读取，无害。

    fun fontSp(context: Context): Float =
        context.prefs.getFloat(KEY_FONT_SIZE, DEFAULT_FONT_SP)

    fun textColor(context: Context): Int =
        context.prefs.getInt(KEY_TEXT_COLOR, DEFAULT_TEXT_COLOR)

    /**
     * 用户选择的背景颜色，**含 alpha**。
     *
     * 新键存在时直接返回；否则把旧版「RGB + 百分比」合成为 ARGB。
     * 旧版「无背景」写的是 `Color.TRANSPARENT`，合成后仍是全透明，不做特殊分支。
     */
    fun bgArgb(context: Context): Int {
        val prefs = context.prefs
        if (prefs.contains(KEY_BG_ARGB)) {
            return prefs.getInt(KEY_BG_ARGB, DEFAULT_BG_ARGB)
        }
        val legacyColor = prefs.getInt(KEY_BG_COLOR, DEFAULT_BG_ARGB)
        if (legacyColor == Color.TRANSPARENT) return Color.TRANSPARENT
        val legacyAlpha = prefs.getInt(KEY_BG_ALPHA, 100).coerceIn(0, 100)
        return Color.argb(
            legacyAlpha * 255 / 100,
            Color.red(legacyColor),
            Color.green(legacyColor),
            Color.blue(legacyColor)
        )
    }

    /**
     * 小组件最终画在根容器上的背景色。
     * alpha 为 0 时统一返回 [Color.TRANSPARENT]（不铺底色，透出桌面壁纸）。
     */
    fun effectiveBgColor(context: Context): Int {
        val argb = bgArgb(context)
        return if (Color.alpha(argb) == 0) Color.TRANSPARENT else argb
    }
}
