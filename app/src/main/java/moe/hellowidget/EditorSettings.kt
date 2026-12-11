package moe.hellowidget

import android.content.Context
import android.graphics.Color

/**
 * 编辑器（编辑页）设置：字号、浅色 / 深色模式各自的背景色与文字色。
 * 与小组件颜色 / 字号（[WidgetSettings]）相互独立，互不影响。
 *
 * v8.8.0 起 [KEY_FONT_SIZE] 是编辑器自己的字号。
 * 旧版本编辑器与小组件共用一个 `widget_font_size`，因此新键缺失时
 * [fontSp] 回退到 [WidgetSettings.fontSp]，避免升级后编辑器字号被重置。
 */
object EditorSettings {

    const val KEY_FONT_SIZE = "editor_font_size"   // Float，单位 sp
    const val KEY_LIGHT_BG = "editor_light_bg"     // Int，ARGB
    const val KEY_LIGHT_TEXT = "editor_light_text" // Int，ARGB
    const val KEY_DARK_BG = "editor_dark_bg"       // Int，ARGB
    const val KEY_DARK_TEXT = "editor_dark_text"   // Int，ARGB

    // 默认值与系统主题一致：浅色=白底黑字，深色=黑底白字
    const val DEFAULT_FONT_SP = 14f
    const val DEFAULT_LIGHT_BG = Color.WHITE
    const val DEFAULT_LIGHT_TEXT = Color.BLACK
    const val DEFAULT_DARK_BG = Color.BLACK
    const val DEFAULT_DARK_TEXT = Color.WHITE

    /**
     * 编辑器字号。
     *
     * 新键缺失时回退到小组件字号：这是 v8.7.0 及更早「两者同步」的现状，
     * 升级用户第一次打开编辑页看到的仍是原来的大小。设置页一旦保存，
     * 新键就存在，之后两组字号彻底独立。
     */
    fun fontSp(context: Context): Float {
        val prefs = context.prefs
        if (prefs.contains(KEY_FONT_SIZE)) {
            return prefs.getFloat(KEY_FONT_SIZE, DEFAULT_FONT_SP)
        }
        return WidgetSettings.fontSp(context)
    }

    fun lightBg(context: Context): Int =
        context.prefs.getInt(KEY_LIGHT_BG, DEFAULT_LIGHT_BG)

    fun lightText(context: Context): Int =
        context.prefs.getInt(KEY_LIGHT_TEXT, DEFAULT_LIGHT_TEXT)

    fun darkBg(context: Context): Int =
        context.prefs.getInt(KEY_DARK_BG, DEFAULT_DARK_BG)

    fun darkText(context: Context): Int =
        context.prefs.getInt(KEY_DARK_TEXT, DEFAULT_DARK_TEXT)

    /**
     * 当前模式下的编辑器背景色。
     * [Color.TRANSPARENT]（「无背景」）= 跟随系统主题背景（浅色=白，深色=黑）。
     * v8.8.0 起也允许半透明背景；半透明时编辑页会透出窗口底色，顶栏用
     * [compositeOver] 合成出不透明等价色，保证顶栏与编辑区看起来仍是同一块。
     */
    fun bg(context: Context, nightMode: Boolean): Int =
        if (nightMode) darkBg(context) else lightBg(context)

    /** 当前模式下的编辑器文字色 */
    fun textColor(context: Context, nightMode: Boolean): Int =
        if (nightMode) darkText(context) else lightText(context)

    /**
     * 把可能半透明的 [color] 合成到不透明的 [background] 上，返回不透明 ARGB。
     *
     * 用于顶栏 / 状态栏：编辑区背景允许 RGBA 半透明，但 Toolbar 的底色若保留 alpha，
     * 会与编辑区透出的窗口底色混合出不同的结果。这里按同一个窗口底色预合成，
     * 视觉上顶栏与编辑区仍是同色。
     */
    fun compositeOver(color: Int, background: Int): Int {
        val alpha = Color.alpha(color)
        if (alpha == 255) return color
        val inverse = 255 - alpha
        fun channel(fg: Int, bg: Int): Int =
            (fg * alpha + bg * inverse + 127) / 255
        return Color.argb(
            255,
            channel(Color.red(color), Color.red(background)),
            channel(Color.green(color), Color.green(background)),
            channel(Color.blue(color), Color.blue(background))
        )
    }
}
