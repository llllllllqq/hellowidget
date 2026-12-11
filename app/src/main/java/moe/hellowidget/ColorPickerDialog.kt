package moe.hellowidget

import android.app.Activity
import android.content.Context
import android.content.DialogInterface
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import java.util.Locale
import kotlin.math.min

/**
 * 设置页的取色器：HSV 色盘 + 可手动输入的 RGBA 四个通道。
 *
 * 为什么不用现成的 Material 取色组件：本仓库 AGENTS.md 明确「不新增依赖」，
 * 所以这里用系统 Canvas 画一个色盘，ARGB 的 A 通道直接以 0..255 输入。
 * 背景透明度的百分比滑杆在 v8.8.0 删除 —— 百分比只有 101 档，手动输入 RGBA
 * 时 A 通道有 256 档；继续用百分比会在「输入 128 再打开」时变成 127/128。
 *
 * 交互：
 * - 拖动上方色盘：横轴饱和度、纵轴明度；
 * - 拖动下方色相条：选色相；
 * - 四个输入框：A / R / G / B，0..255；
 * - 任何变化都会更新预览和 `#AARRGGBB`。
 */
internal object ColorPickerDialog {

    fun show(activity: Activity, title: String, initialColor: Int, onPicked: (Int) -> Unit) {
        val picker = HsvColorPickerView(activity)
        picker.setColor(initialColor)

        val preview = View(activity)
        val checker = CheckerboardDrawable(activity.dp(6))
        val previewLayer = LayerDrawable(
            arrayOf(checker, ColorDrawable(initialColor))
        )
        preview.background = previewLayer
        preview.contentDescription = activity.getString(R.string.color_preview_text)

        val hex = TextView(activity).apply {
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(activity.themeTextColor())
            letterSpacing = 0.08f
        }

        val previewRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                preview,
                LinearLayout.LayoutParams(activity.dp(56), activity.dp(56)).apply {
                    marginEnd = activity.dp(16)
                }
            )
            addView(
                hex,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
        }

        val pickerLayout = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            activity.dp(220)
        ).apply { topMargin = activity.dp(12) }

        val fields = listOf(
            ChannelField(activity, activity.getString(R.string.color_channel_alpha), Color.alpha(initialColor)),
            ChannelField(activity, activity.getString(R.string.color_channel_red), Color.red(initialColor)),
            ChannelField(activity, activity.getString(R.string.color_channel_green), Color.green(initialColor)),
            ChannelField(activity, activity.getString(R.string.color_channel_blue), Color.blue(initialColor)),
        )
        val channelRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            fields.forEachIndexed { index, field ->
                addView(
                    field.root,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (index != fields.lastIndex) marginEnd = activity.dp(8)
                    }
                )
            }
        }

        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(24), activity.dp(8), activity.dp(24), 0)
            addView(previewRow)
            addView(picker, pickerLayout)
            addView(
                channelRow,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = activity.dp(12) }
            )
        }

        var syncing = false

        fun currentColorOrNull(): Int? {
            val a = fields[0].valueOrNull() ?: return null
            val r = fields[1].valueOrNull() ?: return null
            val g = fields[2].valueOrNull() ?: return null
            val b = fields[3].valueOrNull() ?: return null
            return Color.argb(a, r, g, b)
        }

        fun renderPreview() {
            val color = currentColorOrNull() ?: return
            (previewLayer.getDrawable(1) as ColorDrawable).color = color
            hex.text = formatArgb(color)
        }

        fun updateFieldsFromPicker(color: Int) {
            syncing = true
            fields[1].setValue(Color.red(color))
            fields[2].setValue(Color.green(color))
            fields[3].setValue(Color.blue(color))
            syncing = false
        }

        fields.forEach { field ->
            field.editText.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    if (syncing) return
                    field.clearError()
                    val color = currentColorOrNull() ?: return
                    syncing = true
                    picker.setColor(color)
                    syncing = false
                    renderPreview()
                }
            })
        }

        picker.setOnColorChangedListener { color ->
            if (syncing) return@setOnColorChangedListener
            updateFieldsFromPicker(color)
            renderPreview()
        }

        renderPreview()
        picker.contentDescription = activity.getString(R.string.a11y_color_picker)

        val dialog = AlertDialog.Builder(activity)
            .setTitle(title)
            .setView(content)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val color = currentColorOrNull()
                if (color == null) {
                    fields.firstOrNull { it.valueOrNull() == null }?.showError(
                        activity.getString(R.string.color_picker_invalid)
                    )
                    return@setOnClickListener
                }
                onPicked(color)
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private class ChannelField(context: Context, label: String, initial: Int) {
        val editText = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(InputFilter.LengthFilter(3))
            textSize = 16f
            gravity = Gravity.CENTER
            setSelectAllOnFocus(true)
            setText(String.format(Locale.US, "%d", initial))
        }
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(
                TextView(context).apply {
                    text = label
                    textSize = 12f
                    gravity = Gravity.CENTER
                    setTextColor(context.themeTextColorSecondary())
                }
            )
            addView(editText)
        }

        fun valueOrNull(): Int? {
            val text = editText.text.toString()
            if (text.isEmpty()) return null
            return text.toIntOrNull()?.takeIf { it in 0..255 }
        }

        fun setValue(value: Int) {
            editText.setText(String.format(Locale.US, "%d", value))
            editText.setSelection(editText.text.length)
        }

        fun clearError() {
            editText.error = null
        }

        fun showError(message: String) {
            editText.error = message
        }
    }
}

/**
 * HSV 色盘：上方是饱和度 × 明度方块，下方是色相条。
 *
 * 只负责 RGB；alpha 由对话框的 A 输入框维护。`setColor` 不会触发回调，
 * 避免「输入框 → 色盘 → 输入框」的回环。
 */
internal class HsvColorPickerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val svRect = RectF()
    private val hueRect = RectF()
    private val hueBarHeight = context.dp(24).toFloat()
    private val gap = context.dp(12).toFloat()
    private var hue = 0f
    private var saturation = 1f
    private var value = 1f
    private var listener: ((Int) -> Unit)? = null

    init {
        isClickable = true
        isFocusable = true
    }

    fun setOnColorChangedListener(listener: (Int) -> Unit) {
        this.listener = listener
    }

    fun setColor(color: Int) {
        val hsv = FloatArray(3)
        Color.colorToHSV(color or 0xFF000000.toInt(), hsv)
        hue = hsv[0]
        saturation = hsv[1]
        value = hsv[2]
        invalidate()
    }

    fun currentColor(): Int = Color.HSVToColor(floatArrayOf(hue, saturation, value))

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = resolveSize(suggestedMinimumWidth, widthMeasureSpec)
        val height = resolveSize(context.dp(220), heightMeasureSpec)
        setMeasuredDimension(width, height)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val side = min(w.toFloat(), (h - hueBarHeight - gap).coerceAtLeast(0f))
        val left = (w - side) / 2f
        svRect.set(left, 0f, left + side, side)
        hueRect.set(left, side + gap, left + side, side + gap + hueBarHeight)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (svRect.width() <= 0f || svRect.height() <= 0f) return

        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = Color.HSVToColor(floatArrayOf(hue, 1f, 1f))
        canvas.drawRect(svRect, paint)

        paint.shader = LinearGradient(
            svRect.left, 0f, svRect.right, 0f,
            Color.WHITE, Color.TRANSPARENT, Shader.TileMode.CLAMP
        )
        canvas.drawRect(svRect, paint)

        paint.shader = LinearGradient(
            0f, svRect.top, 0f, svRect.bottom,
            Color.TRANSPARENT, Color.BLACK, Shader.TileMode.CLAMP
        )
        canvas.drawRect(svRect, paint)

        paint.shader = LinearGradient(
            hueRect.left, 0f, hueRect.right, 0f,
            intArrayOf(
                Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN,
                Color.BLUE, Color.MAGENTA, Color.RED
            ),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(hueRect, hueBarHeight / 2f, hueBarHeight / 2f, paint)
        paint.shader = null

        val cx = svRect.left + saturation * svRect.width()
        val cy = svRect.top + (1f - value) * svRect.height()
        drawIndicator(canvas, cx, cy, context.dp(8).toFloat())

        val hx = hueRect.left + (hue.coerceIn(0f, 359.999f) / 360f) * hueRect.width()
        val hy = hueRect.centerY()
        drawIndicator(canvas, hx, hy, hueBarHeight / 2f)
    }

    private fun drawIndicator(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = context.dp(2).toFloat()
        paint.color = Color.WHITE
        canvas.drawCircle(cx, cy, radius, paint)
        paint.strokeWidth = context.dp(1).toFloat()
        paint.color = Color.BLACK
        canvas.drawCircle(cx, cy, radius + context.dp(1).toFloat(), paint)
        paint.style = Paint.Style.FILL
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                if (!updateFromTouch(event.x, event.y)) return false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                updateFromTouch(event.x, event.y)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun updateFromTouch(x: Float, y: Float): Boolean {
        if (svRect.contains(x, y)) {
            saturation = ((x - svRect.left) / svRect.width()).coerceIn(0f, 1f)
            value = (1f - (y - svRect.top) / svRect.height()).coerceIn(0f, 1f)
        } else if (hueRect.contains(x, y)) {
            hue = ((x - hueRect.left) / hueRect.width()).coerceIn(0f, 1f) * 360f
        } else {
            return false
        }
        invalidate()
        listener?.invoke(currentColor())
        return true
    }
}

/** `#AARRGGBB`，与手动输入的 A/R/G/B 顺序一致（不是 `#RRGGBBAA`）。 */
internal fun formatArgb(color: Int): String =
    String.format(Locale.US, "#%08X", color)

/** 带透明度的预览底：棋盘格，用来让半透明颜色一眼可见。 */
private class CheckerboardDrawable(private val cell: Int) : Drawable() {

    private val paint = Paint()

    override fun draw(canvas: Canvas) {
        paint.color = Color.WHITE
        canvas.drawRect(bounds, paint)
        paint.color = 0xFFCCCCCC.toInt()
        var y = bounds.top
        var row = 0
        while (y < bounds.bottom) {
            var x = bounds.left + if (row % 2 == 0) 0 else cell
            while (x < bounds.right) {
                canvas.drawRect(
                    x.toFloat(),
                    y.toFloat(),
                    (x + cell).toFloat(),
                    (y + cell).toFloat(),
                    paint
                )
                x += cell * 2
            }
            y += cell
            row++
        }
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

internal fun Context.dp(value: Int): Int =
    (value * resources.displayMetrics.density).toInt()

internal fun Context.themeTextColor(): Int = resolveThemeColor(android.R.attr.textColorPrimary)

internal fun Context.themeTextColorSecondary(): Int =
    resolveThemeColor(android.R.attr.textColorSecondary)

private fun Context.resolveThemeColor(attr: Int): Int {
    val typed = android.util.TypedValue()
    if (!theme.resolveAttribute(attr, typed, true)) {
        return if ((resources.configuration.uiMode and
                android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        ) Color.WHITE else Color.BLACK
    }
    return when {
        typed.type >= android.util.TypedValue.TYPE_FIRST_COLOR_INT &&
            typed.type <= android.util.TypedValue.TYPE_LAST_COLOR_INT -> typed.data
        typed.resourceId != 0 -> {
            try {
                androidx.core.content.ContextCompat.getColorStateList(this, typed.resourceId)
                    ?.defaultColor ?: Color.GRAY
            } catch (_: Exception) {
                Color.GRAY
            }
        }
        else -> Color.GRAY
    }
}
