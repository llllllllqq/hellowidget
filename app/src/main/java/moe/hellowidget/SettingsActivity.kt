package moe.hellowidget

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import moe.hellowidget.databinding.ActivitySettingsBinding

/**
 * 设置页：小组件外观（字号 / 颜色 / 背景）与编辑器（字号 + 浅色 / 深色配色）。
 *
 * v8.8.0 的三处交互变化：
 *  - 小组件字号与编辑器字号彻底分开，并且都从滑杆改成「点按 → 列表选择」；
 *  - 颜色 / 背景 / 编辑器配色不再用一行固定色板 + 透明度滑杆，改成可点整行，
 *    打开 [ColorPickerDialog]（HSV 色盘 + 手动 RGBA）。背景的 A 直接取 0..255，
 *    不再被百分比量化；新值存 [WidgetSettings.KEY_BG_ARGB]，旧值由 [WidgetSettings.bgArgb] 迁移；
 *  - 底部两个按钮改成 Material 3 外观（outlined / tonal），但没有新增 material 依赖。
 *
 * 仍然保持的历史约束：
 *  - 设置页只写外观，不碰正文、WebDAV 配置与通知权限；
 *  - 拖动 / 输入只更新预览，确认后才落盘并刷新桌面小组件；
 *  - 恢复默认只重置外观。
 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding

    private var widgetFontSp = WidgetSettings.DEFAULT_FONT_SP
    private var editorFontSp = EditorSettings.DEFAULT_FONT_SP
    private var textColor = WidgetSettings.DEFAULT_TEXT_COLOR
    private var bgArgb = WidgetSettings.DEFAULT_BG_ARGB

    // 编辑器颜色（浅色/深色模式各自的背景色与文字色，与小组件颜色独立）
    private var editorLightBg = EditorSettings.DEFAULT_LIGHT_BG
    private var editorLightText = EditorSettings.DEFAULT_LIGHT_TEXT
    private var editorDarkBg = EditorSettings.DEFAULT_DARK_BG
    private var editorDarkText = EditorSettings.DEFAULT_DARK_TEXT

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applySystemBarInsets(binding.root)
        title = getString(R.string.settings_title)

        loadSettings()
        binding.previewBox.background = GradientDrawable().apply { cornerRadius = dp(8).toFloat() }
        setupFontSizeRows()
        setupColorRows()
        renderAll()
        updatePreview()

        binding.btnReset.setOnClickListener { resetSettings() }
        // v8.6.0：设置页最底部的关于 / 帮助入口；AboutActivity 不导出，只从这里进入。
        binding.helpButton.setOnClickListener {
            startActivity(Intent(this, AboutActivity::class.java))
        }
    }

    /** 消费系统栏 insets，避免内容被状态栏/导航栏遮挡（targetSdk 35 边到边必需） */
    private fun applySystemBarInsets(root: View) {
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.updatePadding(
                left = bars.left,
                top = bars.top,
                right = bars.right,
                bottom = bars.bottom
            )
            WindowInsetsCompat.CONSUMED
        }
    }

    // ---------- 读取 / 保存 ----------

    private fun loadSettings() {
        widgetFontSp = WidgetSettings.fontSp(this)
        editorFontSp = EditorSettings.fontSp(this)
        textColor = WidgetSettings.textColor(this)
        bgArgb = WidgetSettings.bgArgb(this)
        editorLightBg = EditorSettings.lightBg(this)
        editorLightText = EditorSettings.lightText(this)
        editorDarkBg = EditorSettings.darkBg(this)
        editorDarkText = EditorSettings.darkText(this)
    }

    /** 保存全部外观设置并立即刷新桌面小组件（只在交互确认后调用） */
    private fun persist() {
        prefs.edit()
            .putFloat(WidgetSettings.KEY_FONT_SIZE, widgetFontSp)
            .putFloat(EditorSettings.KEY_FONT_SIZE, editorFontSp)
            .putInt(WidgetSettings.KEY_TEXT_COLOR, textColor)
            .putInt(WidgetSettings.KEY_BG_ARGB, bgArgb)
            .putInt(EditorSettings.KEY_LIGHT_BG, editorLightBg)
            .putInt(EditorSettings.KEY_LIGHT_TEXT, editorLightText)
            .putInt(EditorSettings.KEY_DARK_BG, editorDarkBg)
            .putInt(EditorSettings.KEY_DARK_TEXT, editorDarkText)
            .apply()
        // 异步刷新：API 31+ 的刷新要读 DataStore，不能在设置页交互的主线程里同步读盘。
        TextWidgetProvider.updateWidgetsAsync(this)
        // 与保存路径同样的兜底：桌面宿主若漏收立即刷新，约 8 秒后再提交一次。
        WidgetRefreshJobService.schedule(this)
    }

    // ---------- 字号：点选列表 ----------

    private fun setupFontSizeRows() {
        binding.fontSizeRow.setOnClickListener {
            showFontSizeDialog(
                title = getString(R.string.settings_font_size),
                current = widgetFontSp
            ) { chosen ->
                widgetFontSp = chosen
                renderFontSizeRows()
                updatePreview()
                persist()
            }
        }
        binding.editorFontSizeRow.setOnClickListener {
            showFontSizeDialog(
                title = getString(R.string.settings_editor_font_size),
                current = editorFontSp
            ) { chosen ->
                editorFontSp = chosen
                renderFontSizeRows()
                updatePreview()
                persist()
            }
        }
    }

    /**
     * 字号从「10..34sp 每个整数」里点选。没有用 Spinner / 滑杆：
     * - 滑杆在窄屏上手指抖动就会改值，点选列表每次只落一个明确的值；
     * - 每个整数都保留，避免旧用户的 17sp / 23sp 被吸到最近的偶数档。
     */
    private fun showFontSizeDialog(title: String, current: Float, onPicked: (Float) -> Unit) {
        val values = (10..34).toList()
        val labels = values
            .map { getString(R.string.settings_font_size_value, it) }
            .toTypedArray()
        val checked = values.indexOf(current.toInt()).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(title)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                onPicked(values[which].toFloat())
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun renderFontSizeRows() {
        val widgetText = getString(
            R.string.a11y_font_size_row,
            getString(R.string.settings_font_size),
            widgetFontSp.toInt()
        )
        binding.fontSizeValue.text =
            getString(R.string.settings_font_size_value, widgetFontSp.toInt())
        binding.fontSizeRow.contentDescription = widgetText

        val editorText = getString(
            R.string.a11y_font_size_row,
            getString(R.string.settings_editor_font_size),
            editorFontSp.toInt()
        )
        binding.editorFontSizeValue.text =
            getString(R.string.settings_font_size_value, editorFontSp.toInt())
        binding.editorFontSizeRow.contentDescription = editorText
    }

    // ---------- 颜色：整行可点 → RGBA 取色器 ----------

    private fun setupColorRows() {
        bindColorRow(
            row = binding.textColorRow,
            swatch = binding.textColorSwatch,
            value = binding.textColorValue,
            titleRes = R.string.settings_text_color,
            get = { textColor },
            set = { textColor = it; updatePreview() }
        )
        bindColorRow(
            row = binding.bgColorRow,
            swatch = binding.bgColorSwatch,
            value = binding.bgColorValue,
            titleRes = R.string.settings_bg_color,
            get = { bgArgb },
            set = { bgArgb = it; updatePreview() }
        )
        bindColorRow(
            row = binding.editorLightBgRow,
            swatch = binding.editorLightBgSwatch,
            value = binding.editorLightBgValue,
            titleRes = R.string.settings_section_editor_light,
            extra = R.string.settings_bg_color,
            get = { editorLightBg },
            set = { editorLightBg = it }
        )
        bindColorRow(
            row = binding.editorLightTextRow,
            swatch = binding.editorLightTextSwatch,
            value = binding.editorLightTextValue,
            titleRes = R.string.settings_section_editor_light,
            extra = R.string.settings_editor_text_color,
            get = { editorLightText },
            set = { editorLightText = it }
        )
        bindColorRow(
            row = binding.editorDarkBgRow,
            swatch = binding.editorDarkBgSwatch,
            value = binding.editorDarkBgValue,
            titleRes = R.string.settings_section_editor_dark,
            extra = R.string.settings_bg_color,
            get = { editorDarkBg },
            set = { editorDarkBg = it }
        )
        bindColorRow(
            row = binding.editorDarkTextRow,
            swatch = binding.editorDarkTextSwatch,
            value = binding.editorDarkTextValue,
            titleRes = R.string.settings_section_editor_dark,
            extra = R.string.settings_editor_text_color,
            get = { editorDarkText },
            set = { editorDarkText = it }
        )
    }

    private fun bindColorRow(
        row: LinearLayout,
        swatch: View,
        value: TextView,
        titleRes: Int,
        extra: Int? = null,
        get: () -> Int,
        set: (Int) -> Unit
    ) {
        row.setOnClickListener {
            val initial = get()
            ColorPickerDialog.show(this, colorRowLabel(titleRes, extra), initial) { picked ->
                set(picked)
                renderColorRow(row, swatch, value, titleRes, extra, picked)
                persist()
            }
        }
    }

    private fun colorRowLabel(titleRes: Int, extra: Int?): String =
        if (extra == null) getString(titleRes)
        else getString(titleRes) + " " + getString(extra)

    private fun renderAll() {
        renderFontSizeRows()
        renderColorRow(
            binding.textColorRow, binding.textColorSwatch, binding.textColorValue,
            R.string.settings_text_color, null, textColor
        )
        renderColorRow(
            binding.bgColorRow, binding.bgColorSwatch, binding.bgColorValue,
            R.string.settings_bg_color, null, bgArgb
        )
        renderColorRow(
            binding.editorLightBgRow, binding.editorLightBgSwatch, binding.editorLightBgValue,
            R.string.settings_section_editor_light, R.string.settings_bg_color, editorLightBg
        )
        renderColorRow(
            binding.editorLightTextRow, binding.editorLightTextSwatch, binding.editorLightTextValue,
            R.string.settings_section_editor_light, R.string.settings_editor_text_color, editorLightText
        )
        renderColorRow(
            binding.editorDarkBgRow, binding.editorDarkBgSwatch, binding.editorDarkBgValue,
            R.string.settings_section_editor_dark, R.string.settings_bg_color, editorDarkBg
        )
        renderColorRow(
            binding.editorDarkTextRow, binding.editorDarkTextSwatch, binding.editorDarkTextValue,
            R.string.settings_section_editor_dark, R.string.settings_editor_text_color, editorDarkText
        )
    }

    private fun renderColorRow(
        row: LinearLayout,
        swatch: View,
        value: TextView,
        titleRes: Int,
        extra: Int?,
        color: Int
    ) {
        val hex = formatArgb(color)
        value.text = hex
        row.contentDescription = getString(
            R.string.a11y_color_row,
            colorRowLabel(titleRes, extra),
            hex
        )

        swatch.background = GradientDrawable().apply {
            cornerRadius = dp(8).toFloat()
            if (Color.alpha(color) == 0) {
                // 全透明：给一个浅灰底，避免用户看到「什么都没有」。
                setColor(Color.parseColor("#EEEEEE"))
                setStroke(dp(2), Color.parseColor("#999999"))
            } else {
                setColor(color)
                setStroke(dp(1), Color.parseColor("#DDDDDD"))
            }
        }
    }

    // ---------- 预览 / 重置 ----------

    private fun updatePreview() {
        binding.previewText.textSize = widgetFontSp
        binding.previewText.setTextColor(textColor)
        (binding.previewBox.background as? GradientDrawable)?.setColor(
            if (Color.alpha(bgArgb) == 0) Color.TRANSPARENT else bgArgb
        )
    }

    private fun resetSettings() {
        widgetFontSp = WidgetSettings.DEFAULT_FONT_SP
        editorFontSp = EditorSettings.DEFAULT_FONT_SP
        textColor = WidgetSettings.DEFAULT_TEXT_COLOR
        bgArgb = WidgetSettings.DEFAULT_BG_ARGB
        editorLightBg = EditorSettings.DEFAULT_LIGHT_BG
        editorLightText = EditorSettings.DEFAULT_LIGHT_TEXT
        editorDarkBg = EditorSettings.DEFAULT_DARK_BG
        editorDarkText = EditorSettings.DEFAULT_DARK_TEXT
        persist()
        renderAll()
        updatePreview()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
