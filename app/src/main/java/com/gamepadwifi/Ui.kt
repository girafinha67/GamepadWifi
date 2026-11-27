package com.gamepadwifi

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Paleta única do app (celular e TV). */
object Theme {
    const val BG = 0xFF090B10.toInt()
    const val BG2 = 0xFF0F1220.toInt()
    const val SURFACE = 0xFF141824.toInt()
    const val SURFACE2 = 0xFF1B2030.toInt()
    const val SURFACE_PRESSED = 0xFF232A3F.toInt()
    const val STROKE = 0xFF262D40.toInt()
    const val TEXT = 0xFFF1F4FA.toInt()
    const val MUTED = 0xFF8D97AE.toInt()
    const val ACCENT = 0xFF7C8CFF.toInt()
    const val ACCENT2 = 0xFF3FD8F6.toInt()
    const val OK = 0xFF3EE6A5.toInt()
    const val WARN = 0xFFFFB454.toInt()
    const val DANGER = 0xFFFF5C7A.toInt()
    const val ON_ACCENT = 0xFF06080C.toInt()

    fun alpha(color: Int, a: Int): Int = (color and 0x00FFFFFF) or (a shl 24)
}

/** Fontes embutidas: Poppins (texto) e Chakra Petch (títulos, números e botões). */
object Fonts {
    var body: Typeface = Typeface.DEFAULT
    var medium: Typeface = Typeface.DEFAULT
    var semi: Typeface = Typeface.DEFAULT_BOLD
    var display: Typeface = Typeface.DEFAULT_BOLD
    var displaySemi: Typeface = Typeface.DEFAULT_BOLD

    fun init(ctx: Context) {
        try {
            body = ctx.resources.getFont(R.font.poppins_regular)
            medium = ctx.resources.getFont(R.font.poppins_medium)
            semi = ctx.resources.getFont(R.font.poppins_semibold)
            display = ctx.resources.getFont(R.font.chakra_bold)
            displaySemi = ctx.resources.getFont(R.font.chakra_semibold)
        } catch (t: Throwable) {
            // fica com as fontes do sistema
        }
    }
}

/** Fábrica de componentes visuais (o app inteiro é montado em código, sem XML de layout). */
class Ui(val ctx: Context) {

    companion object {
        const val MATCH = -1
        const val WRAP = -2
    }

    private val density = ctx.resources.displayMetrics.density

    fun dp(v: Int): Int = (v * density).toInt()
    fun dpf(v: Float): Float = v * density

    fun lp(
        w: Int, h: Int,
        l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0,
        weight: Float = 0f
    ): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(w, h, weight).apply { setMargins(dp(l), dp(t), dp(r), dp(b)) }

    // ------------------------------------------------------------- formas

    fun shape(fill: Int, radiusDp: Float, strokeColor: Int = 0, strokeDp: Float = 0f): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dpf(radiusDp)
            if (strokeDp > 0f) setStroke(dpf(strokeDp).toInt().coerceAtLeast(1), strokeColor)
        }

    fun gradient(c1: Int, c2: Int, radiusDp: Float): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(c1, c2)).apply {
            cornerRadius = dpf(radiusDp)
        }

    fun stateful(normal: Drawable, pressed: Drawable, focused: Drawable): StateListDrawable =
        StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressed)
            addState(intArrayOf(android.R.attr.state_focused), focused)
            addState(intArrayOf(), normal)
        }

    /** Fundo de superfície que reage a toque e ao foco do controle remoto da TV. */
    fun surfaceBg(radiusDp: Float, fill: Int = Theme.SURFACE2): StateListDrawable = stateful(
        shape(fill, radiusDp, Theme.STROKE, 1f),
        shape(Theme.SURFACE_PRESSED, radiusDp, Theme.ACCENT, 1f),
        shape(Theme.SURFACE_PRESSED, radiusDp, Theme.ACCENT, 2f)
    )

    // -------------------------------------------------------------- texto

    fun text(
        s: CharSequence,
        sp: Float,
        color: Int = Theme.TEXT,
        font: Typeface = Fonts.body,
        spacing: Float = 0f
    ): TextView = TextView(ctx).apply {
        text = s
        textSize = sp
        setTextColor(color)
        typeface = font
        letterSpacing = spacing
        includeFontPadding = false
        setLineSpacing(0f, 1.15f)
    }

    fun title(s: CharSequence, sp: Float = 24f) = text(s, sp, Theme.TEXT, Fonts.display)
    fun label(s: CharSequence) = text(s.toString().uppercase(), 11f, Theme.MUTED, Fonts.displaySemi, 0.12f)
    fun muted(s: CharSequence, sp: Float = 13f) = text(s, sp, Theme.MUTED, Fonts.body)

    // ------------------------------------------------------------- ícones

    fun icon(res: Int, sizeDp: Int, tint: Int = Theme.TEXT): ImageView = ImageView(ctx).apply {
        setImageResource(res)
        setColorFilter(tint)
        scaleType = ImageView.ScaleType.FIT_CENTER
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    }

    /** Ícone dentro de um quadrado arredondado translúcido. */
    fun iconChip(res: Int, tint: Int, sizeDp: Int = 42): FrameLayout = FrameLayout(ctx).apply {
        background = shape(Theme.alpha(tint, 0x26), 13f)
        val iv = ImageView(ctx).apply {
            setImageResource(res)
            setColorFilter(tint)
        }
        addView(iv, FrameLayout.LayoutParams(dp(sizeDp * 54 / 100), dp(sizeDp * 54 / 100), Gravity.CENTER))
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    }

    fun dot(color: Int, sizeDp: Int = 8): View = View(ctx).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    }

    // ---------------------------------------------------------- contêineres

    fun card(paddingDp: Int = 18, highlight: Boolean = false): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = if (highlight) {
            GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF1A2040.toInt(), Theme.SURFACE)
            ).apply {
                cornerRadius = dpf(22f)
                setStroke(dp(1), Theme.alpha(Theme.ACCENT, 0x88))
            }
        } else {
            shape(Theme.SURFACE, 22f, Theme.STROKE, 1f)
        }
        setPadding(dp(paddingDp), dp(paddingDp), dp(paddingDp), dp(paddingDp))
    }

    fun badge(s: String, color: Int = Theme.ACCENT2): TextView = text(s, 10f, color, Fonts.displaySemi, 0.1f).apply {
        background = shape(Theme.alpha(color, 0x2A), 8f)
        setPadding(dp(8), dp(4), dp(8), dp(4))
    }

    // -------------------------------------------------------------- botões

    /** primary = degradê de destaque; danger = vermelho; senão = botão secundário. */
    fun button(
        label: String,
        iconRes: Int? = null,
        primary: Boolean = true,
        danger: Boolean = false,
        onClick: () -> Unit
    ): LinearLayout {
        val txtColor: Int
        val bg: Drawable
        if (primary || danger) {
            val c1 = if (danger) Theme.DANGER else Theme.ACCENT
            val c2 = if (danger) 0xFFFF8A5C.toInt() else Theme.ACCENT2
            txtColor = if (danger) 0xFFFFFFFF.toInt() else Theme.ON_ACCENT
            bg = stateful(
                gradient(c1, c2, 16f),
                gradient(Theme.alpha(c1, 0xCC), Theme.alpha(c2, 0xCC), 16f),
                GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(c1, c2)).apply {
                    cornerRadius = dpf(16f)
                    setStroke(dp(3), 0xFFFFFFFF.toInt())
                }
            )
        } else {
            txtColor = Theme.TEXT
            bg = surfaceBg(16f)
        }
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = bg
            isClickable = true
            isFocusable = true
            setPadding(dp(18), dp(15), dp(18), dp(15))
            if (iconRes != null) {
                addView(icon(iconRes, 20, txtColor), lp(dp(20), dp(20), r = 10))
            }
            addView(text(label, 15f, txtColor, Fonts.displaySemi, 0.03f))
            setOnClickListener { onClick() }
        }
    }

    /** Linha de lista: ícone, título, subtítulo e item à direita (chevron, toggle…). */
    fun row(
        iconRes: Int,
        tint: Int,
        title: String,
        subtitle: String?,
        trailing: View? = null,
        onClick: (() -> Unit)? = null
    ): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = surfaceBg(16f)
        setPadding(dp(12), dp(12), dp(14), dp(12))
        if (onClick != null) {
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
        addView(iconChip(iconRes, tint, 40))
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        col.addView(text(title, 14f, Theme.TEXT, Fonts.medium))
        if (subtitle != null) col.addView(muted(subtitle, 11.5f), lp(WRAP, WRAP, t = 2))
        addView(col, lp(0, WRAP, l = 12, r = 8, weight = 1f))
        if (trailing != null) {
            addView(trailing)
        } else if (onClick != null) {
            addView(icon(R.drawable.ic_chevron, 20, Theme.MUTED))
        }
    }

    // --------------------------------------------------------------- campos

    fun field(hint: String, value: String, numeric: Boolean): EditText = EditText(ctx).apply {
        setHint(hint)
        setHintTextColor(Theme.MUTED)
        setTextColor(Theme.TEXT)
        typeface = Fonts.displaySemi
        textSize = 17f
        setSingleLine()
        inputType = if (numeric) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT
        setText(value)
        background = stateful(
            shape(Theme.BG2, 14f, Theme.STROKE, 1f),
            shape(Theme.BG2, 14f, Theme.ACCENT, 1f),
            shape(Theme.BG2, 14f, Theme.ACCENT, 2f)
        )
        setPadding(dp(14), dp(13), dp(14), dp(13))
    }
}

/** Interruptor animado (liga/desliga). */
class ToggleView(ctx: Context) : View(ctx) {

    var onToggle: ((Boolean) -> Unit)? = null

    private var t = 0f
    private var checked = false
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val eval = ArgbEvaluator()
    private val d = ctx.resources.displayMetrics.density

    init {
        isClickable = true
        isFocusable = true
        setOnClickListener {
            setChecked(!checked, true)
            onToggle?.invoke(checked)
        }
    }

    fun isOn(): Boolean = checked

    fun setChecked(v: Boolean, animate: Boolean) {
        checked = v
        val target = if (v) 1f else 0f
        if (!animate) {
            t = target
            invalidate()
            return
        }
        ValueAnimator.ofFloat(t, target).apply {
            duration = 160
            addUpdateListener {
                t = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension((48 * d).toInt(), (28 * d).toInt())
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        rect.set(0f, 0f, w, h)
        paint.style = Paint.Style.FILL
        paint.color = eval.evaluate(t, 0xFF2C3348.toInt(), Theme.ACCENT) as Int
        c.drawRoundRect(rect, h / 2f, h / 2f, paint)
        val r = h / 2f - 3f * d
        val cx = h / 2f + (w - h) * t
        paint.color = 0xFFFFFFFF.toInt()
        c.drawCircle(cx, h / 2f, r, paint)
        if (isFocused) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f * d
            paint.color = Theme.ACCENT2
            rect.inset(1f * d, 1f * d)
            c.drawRoundRect(rect, h / 2f, h / 2f, paint)
        }
    }
}

/** Seletor segmentado (ex.: qualidade do espelhamento). */
class Segmented(
    private val ui: Ui,
    labels: List<String>,
    subs: List<String>,
    selected: Int,
    private val onSelect: (Int) -> Unit
) : LinearLayout(ui.ctx) {

    private val items = ArrayList<LinearLayout>()
    private val titles = ArrayList<TextView>()
    private val subtitles = ArrayList<TextView>()
    private var current = selected

    init {
        orientation = HORIZONTAL
        for (i in labels.indices) {
            val box = LinearLayout(ui.ctx).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                setPadding(ui.dp(6), ui.dp(11), ui.dp(6), ui.dp(11))
                setOnClickListener { select(i, true) }
            }
            val a = ui.text(labels[i], 13f, Theme.TEXT, Fonts.displaySemi).apply { gravity = Gravity.CENTER }
            val b = ui.text(subs[i], 10.5f, Theme.MUTED, Fonts.body).apply { gravity = Gravity.CENTER }
            box.addView(a)
            box.addView(b, ui.lp(Ui.WRAP, Ui.WRAP, t = 2))
            titles.add(a)
            subtitles.add(b)
            items.add(box)
            addView(box, ui.lp(0, Ui.WRAP, l = if (i == 0) 0 else 6, weight = 1f))
        }
        paint()
    }

    private fun paint() {
        for (i in items.indices) {
            val on = i == current
            items[i].background = if (on) {
                ui.stateful(
                    ui.shape(Theme.alpha(Theme.ACCENT, 0x33), 14f, Theme.ACCENT, 1.5f),
                    ui.shape(Theme.alpha(Theme.ACCENT, 0x55), 14f, Theme.ACCENT, 1.5f),
                    ui.shape(Theme.alpha(Theme.ACCENT, 0x44), 14f, Theme.ACCENT2, 2f)
                )
            } else {
                ui.surfaceBg(14f, Theme.BG2)
            }
            titles[i].setTextColor(if (on) Theme.TEXT else Theme.MUTED)
            subtitles[i].setTextColor(if (on) Theme.ACCENT2 else Theme.MUTED)
        }
    }

    fun select(i: Int, notify: Boolean) {
        current = i
        paint()
        if (notify) onSelect(i)
    }
}
