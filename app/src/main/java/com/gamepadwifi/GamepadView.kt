package com.gamepadwifi

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Controle virtual estilo PS4, com multitoque. */
class GamepadView(context: Context) : View(context) {

    var onChange: ((PadState) -> Unit)? = null
    var state = PadState()
        private set

    private companion object {
        const val FACE = 0
        const val RECT = 1
        const val ROUND = 2

        const val COL_BG_TOP = 0xFF0E1220.toInt()
        const val COL_BG_BOT = 0xFF06070B.toInt()
        const val COL_KEY_TOP = 0xFF2C3348.toInt()
        const val COL_KEY_BOT = 0xFF1A1F2E.toInt()
        const val COL_ON_TOP = 0xFF9AA6FF.toInt()
        const val COL_ON_BOT = 0xFF5B6CF0.toInt()
        const val COL_TEXT = 0xFFE9ECF5.toInt()
        const val COL_DIM = 0xFF7D879E.toInt()
        const val COL_GLOW = 0xFF7C8CFF.toInt()
        const val COL_CROSS = 0xFF6AA9FF.toInt()
        const val COL_CIRCLE = 0xFFFF6B6B.toInt()
        const val COL_SQUARE = 0xFFE58BD6.toInt()
        const val COL_TRIANGLE = 0xFF3EE6A5.toInt()
    }

    private class Btn(val bit: Int, val label: String, val kind: Int) {
        val rect = RectF()
        var cx = 0f
        var cy = 0f
        var rad = 0f
    }

    private val btns = listOf(
        Btn(Protocol.L2, "L2", RECT),
        Btn(Protocol.L1, "L1", RECT),
        Btn(Protocol.R2, "R2", RECT),
        Btn(Protocol.R1, "R1", RECT),
        Btn(Protocol.SHARE, "SHARE", RECT),
        Btn(Protocol.OPTIONS, "OPTIONS", RECT),
        Btn(Protocol.PS, "PS", ROUND),
        Btn(Protocol.L3, "L3", ROUND),
        Btn(Protocol.R3, "R3", ROUND),
        Btn(Protocol.TRIANGLE, "", FACE),
        Btn(Protocol.CROSS, "", FACE),
        Btn(Protocol.SQUARE, "", FACE),
        Btn(Protocol.CIRCLE, "", FACE)
    )

    private fun btn(bit: Int): Btn = btns.first { it.bit == bit }

    // Geometria (preenchida em onSizeChanged)
    private var dpadX = 0f
    private var dpadY = 0f
    private var dpadR = 0f
    private var lsX = 0f
    private var lsY = 0f
    private var rsX = 0f
    private var rsY = 0f
    private var stickR = 0f

    // Estado dos toques
    private var leftId = -1
    private var rightId = -1
    private var lvx = 0f
    private var lvy = 0f
    private var rvx = 0f
    private var rvy = 0f

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = COL_TEXT
        textAlign = Paint.Align.CENTER
        typeface = Fonts.displaySemi
    }
    private val path = Path()
    private val tmp = RectF()
    private var bgPaint = Paint()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val fw = w.toFloat()
        val fh = h.toFloat()

        fun rect(b: Btn, l: Float, t: Float, r: Float, bt: Float) {
            b.rect.set(l * fw, t * fh, r * fw, bt * fh)
        }
        fun circle(b: Btn, x: Float, y: Float, r: Float) {
            b.cx = x; b.cy = y; b.rad = r
            b.rect.set(x - r, y - r, x + r, y + r)
        }

        rect(btn(Protocol.L2), 0.04f, 0.03f, 0.19f, 0.17f)
        rect(btn(Protocol.L1), 0.04f, 0.19f, 0.19f, 0.30f)
        rect(btn(Protocol.R2), 0.81f, 0.03f, 0.96f, 0.17f)
        rect(btn(Protocol.R1), 0.81f, 0.19f, 0.96f, 0.30f)
        rect(btn(Protocol.SHARE), 0.33f, 0.07f, 0.45f, 0.18f)
        rect(btn(Protocol.OPTIONS), 0.55f, 0.07f, 0.67f, 0.18f)

        circle(btn(Protocol.PS), 0.5f * fw, 0.30f * fh, 0.07f * fh)
        circle(btn(Protocol.L3), 0.44f * fw, 0.52f * fh, 0.055f * fh)
        circle(btn(Protocol.R3), 0.56f * fw, 0.52f * fh, 0.055f * fh)

        val fx = 0.84f * fw
        val fy = 0.55f * fh
        val spread = 0.15f * fh
        val fr = 0.085f * fh
        circle(btn(Protocol.TRIANGLE), fx, fy - spread, fr)
        circle(btn(Protocol.CROSS), fx, fy + spread, fr)
        circle(btn(Protocol.SQUARE), fx - spread, fy, fr)
        circle(btn(Protocol.CIRCLE), fx + spread, fy, fr)

        dpadX = 0.16f * fw
        dpadY = 0.48f * fh
        dpadR = 0.17f * fh

        lsX = 0.32f * fw
        lsY = 0.74f * fh
        rsX = 0.68f * fw
        rsY = 0.74f * fh
        stickR = 0.16f * fh

        text.textSize = fh * 0.042f
        stroke.strokeWidth = fh * 0.010f

        bgPaint = Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, fh, COL_BG_TOP, COL_BG_BOT, Shader.TileMode.CLAMP)
        }
    }

    // ---------------------------------------------------------------- desenho

    override fun onDraw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
        drawAmbient(c)
        for (b in btns) drawBtn(c, b)
        drawDpad(c)
        drawStick(c, lsX, lsY, lvx, lvy)
        drawStick(c, rsX, rsY, rvx, rvy)
        // marca discreta
        text.color = 0x33FFFFFF
        text.textSize = height * 0.030f
        c.drawText("GAMEPAD  Wi-Fi", width / 2f, height * 0.955f, text)
        text.color = COL_TEXT
    }

    /** Dois brilhos suaves atrás de cada analógico, para dar profundidade. */
    private fun drawAmbient(c: Canvas) {
        for (p in arrayOf(floatArrayOf(lsX, lsY), floatArrayOf(rsX, rsY))) {
            fill.shader = RadialGradient(
                p[0], p[1], stickR * 2.2f,
                intArrayOf(0x227C8CFF, 0x00000000), null, Shader.TileMode.CLAMP
            )
            c.drawCircle(p[0], p[1], stickR * 2.2f, fill)
        }
        fill.shader = null
    }

    private fun glow(c: Canvas, cx: Float, cy: Float, r: Float, color: Int) {
        for (i in 4 downTo 1) {
            fill.color = (color and 0x00FFFFFF) or ((14 * (5 - i)) shl 24)
            c.drawCircle(cx, cy, r + i * r * 0.10f, fill)
        }
    }

    private fun drawLabel(c: Canvas, label: String, x: Float, y: Float, size: Float, color: Int) {
        text.textSize = size
        text.color = color
        c.drawText(label, x, y - (text.ascent() + text.descent()) / 2f, text)
        text.color = COL_TEXT
    }

    private fun keyShader(top: Float, bottom: Float, on: Boolean): LinearGradient =
        LinearGradient(
            0f, top, 0f, bottom,
            if (on) COL_ON_TOP else COL_KEY_TOP,
            if (on) COL_ON_BOT else COL_KEY_BOT,
            Shader.TileMode.CLAMP
        )

    private fun drawBtn(c: Canvas, b: Btn) {
        val on = (state.buttons and b.bit) != 0
        val fh = height.toFloat()
        when (b.kind) {
            RECT -> {
                val r = b.rect
                val small = b.bit == Protocol.SHARE || b.bit == Protocol.OPTIONS
                val radius = if (small) r.height() / 2f else fh * 0.035f
                if (on) {
                    fill.shader = null
                    fill.color = 0x337C8CFF
                    tmp.set(r.left - 6f, r.top - 6f, r.right + 6f, r.bottom + 6f)
                    c.drawRoundRect(tmp, radius + 6f, radius + 6f, fill)
                }
                fill.shader = keyShader(r.top, r.bottom, on)
                c.drawRoundRect(r, radius, radius, fill)
                fill.shader = null
                stroke.color = if (on) 0xCCFFFFFF.toInt() else 0x33FFFFFF
                stroke.strokeWidth = fh * 0.004f
                c.drawRoundRect(r, radius, radius, stroke)
                drawLabel(
                    c, b.label, r.centerX(), r.centerY(),
                    if (small) fh * 0.030f else fh * 0.045f,
                    if (on) 0xFF06080C.toInt() else COL_TEXT
                )
            }
            ROUND -> {
                if (on) glow(c, b.cx, b.cy, b.rad, COL_GLOW)
                fill.shader = RadialGradient(
                    b.cx - b.rad * 0.3f, b.cy - b.rad * 0.4f, b.rad * 1.5f,
                    if (on) COL_ON_TOP else COL_KEY_TOP, if (on) COL_ON_BOT else COL_KEY_BOT,
                    Shader.TileMode.CLAMP
                )
                c.drawCircle(b.cx, b.cy, b.rad, fill)
                fill.shader = null
                stroke.color = if (on) 0xCCFFFFFF.toInt() else 0x33FFFFFF
                stroke.strokeWidth = fh * 0.004f
                c.drawCircle(b.cx, b.cy, b.rad, stroke)
                drawLabel(c, b.label, b.cx, b.cy, b.rad * 0.62f, if (on) 0xFF06080C.toInt() else COL_TEXT)
            }
            else -> {
                val col = faceColor(b.bit)
                if (on) glow(c, b.cx, b.cy, b.rad, col)
                fill.shader = RadialGradient(
                    b.cx - b.rad * 0.3f, b.cy - b.rad * 0.4f, b.rad * 1.5f,
                    if (on) (col and 0x00FFFFFF) or 0x66000000 else COL_KEY_TOP,
                    if (on) (col and 0x00FFFFFF) or 0x33000000 else COL_KEY_BOT,
                    Shader.TileMode.CLAMP
                )
                c.drawCircle(b.cx, b.cy, b.rad, fill)
                fill.shader = null
                stroke.color = (col and 0x00FFFFFF) or (if (on) 0xFF000000.toInt() else 0x66000000)
                stroke.strokeWidth = fh * 0.006f
                c.drawCircle(b.cx, b.cy, b.rad, stroke)
                drawSymbol(c, b, col)
            }
        }
    }

    private fun faceColor(bit: Int): Int = when (bit) {
        Protocol.CROSS -> COL_CROSS
        Protocol.CIRCLE -> COL_CIRCLE
        Protocol.SQUARE -> COL_SQUARE
        else -> COL_TRIANGLE
    }

    private fun drawSymbol(c: Canvas, b: Btn, col: Int) {
        val r = b.rad
        stroke.strokeWidth = r * 0.15f
        stroke.color = col
        when (b.bit) {
            Protocol.CROSS -> {
                val k = r * 0.38f
                c.drawLine(b.cx - k, b.cy - k, b.cx + k, b.cy + k, stroke)
                c.drawLine(b.cx - k, b.cy + k, b.cx + k, b.cy - k, stroke)
            }
            Protocol.CIRCLE -> c.drawCircle(b.cx, b.cy, r * 0.38f, stroke)
            Protocol.SQUARE -> {
                val k = r * 0.36f
                c.drawRect(b.cx - k, b.cy - k, b.cx + k, b.cy + k, stroke)
            }
            Protocol.TRIANGLE -> {
                path.reset()
                path.moveTo(b.cx, b.cy - r * 0.42f)
                path.lineTo(b.cx + r * 0.44f, b.cy + r * 0.32f)
                path.lineTo(b.cx - r * 0.44f, b.cy + r * 0.32f)
                path.close()
                c.drawPath(path, stroke)
            }
        }
        stroke.strokeWidth = height * 0.010f
    }

    private fun drawDpad(c: Canvas) {
        val half = dpadR * 0.33f
        val fh = height.toFloat()
        val bits = intArrayOf(Protocol.UP, Protocol.DOWN, Protocol.LEFT, Protocol.RIGHT)
        val rects = arrayOf(
            RectF(dpadX - half, dpadY - dpadR, dpadX + half, dpadY - half * 0.2f),
            RectF(dpadX - half, dpadY + half * 0.2f, dpadX + half, dpadY + dpadR),
            RectF(dpadX - dpadR, dpadY - half, dpadX - half * 0.2f, dpadY + half),
            RectF(dpadX + half * 0.2f, dpadY - half, dpadX + dpadR, dpadY + half)
        )
        // base redonda escura
        fill.shader = RadialGradient(
            dpadX, dpadY, dpadR * 1.15f, 0xFF161B28.toInt(), 0xFF0B0E16.toInt(), Shader.TileMode.CLAMP
        )
        c.drawCircle(dpadX, dpadY, dpadR * 1.12f, fill)
        fill.shader = null
        stroke.color = 0x22FFFFFF
        stroke.strokeWidth = fh * 0.004f
        c.drawCircle(dpadX, dpadY, dpadR * 1.12f, stroke)

        for (i in 0 until 4) {
            val on = (state.buttons and bits[i]) != 0
            fill.shader = keyShader(rects[i].top, rects[i].bottom, on)
            c.drawRoundRect(rects[i], fh * 0.02f, fh * 0.02f, fill)
            fill.shader = null
            // seta
            fill.color = if (on) 0xFF06080C.toInt() else COL_DIM
            val r = rects[i]
            val s = half * 0.55f
            path.reset()
            when (i) {
                0 -> { val y = r.top + half * 0.9f; path.moveTo(dpadX, y - s); path.lineTo(dpadX + s, y + s * 0.5f); path.lineTo(dpadX - s, y + s * 0.5f) }
                1 -> { val y = r.bottom - half * 0.9f; path.moveTo(dpadX, y + s); path.lineTo(dpadX + s, y - s * 0.5f); path.lineTo(dpadX - s, y - s * 0.5f) }
                2 -> { val x = r.left + half * 0.9f; path.moveTo(x - s, dpadY); path.lineTo(x + s * 0.5f, dpadY + s); path.lineTo(x + s * 0.5f, dpadY - s) }
                else -> { val x = r.right - half * 0.9f; path.moveTo(x + s, dpadY); path.lineTo(x - s * 0.5f, dpadY + s); path.lineTo(x - s * 0.5f, dpadY - s) }
            }
            path.close()
            c.drawPath(path, fill)
        }
    }

    private fun drawStick(c: Canvas, cx: Float, cy: Float, vx: Float, vy: Float) {
        val fh = height.toFloat()
        // base
        fill.shader = RadialGradient(
            cx, cy, stickR, 0xFF0B0E16.toInt(), 0xFF181D2B.toInt(), Shader.TileMode.CLAMP
        )
        c.drawCircle(cx, cy, stickR, fill)
        fill.shader = null
        stroke.color = 0x33FFFFFF
        stroke.strokeWidth = fh * 0.005f
        c.drawCircle(cx, cy, stickR, stroke)
        // marcas ao redor
        fill.color = 0x33FFFFFF
        for (i in 0 until 12) {
            val a = Math.toRadians(i * 30.0)
            c.drawCircle(
                cx + (Math.cos(a) * stickR * 0.86).toFloat(),
                cy + (Math.sin(a) * stickR * 0.86).toFloat(),
                fh * 0.0045f, fill
            )
        }
        // manete
        val active = vx != 0f || vy != 0f
        val kx = cx + vx * stickR * 0.55f
        val ky = cy + vy * stickR * 0.55f
        val kr = stickR * 0.46f
        if (active) glow(c, kx, ky, kr, COL_GLOW)
        fill.shader = RadialGradient(
            kx - kr * 0.35f, ky - kr * 0.45f, kr * 1.6f,
            if (active) COL_ON_TOP else 0xFF3A4260.toInt(),
            if (active) COL_ON_BOT else 0xFF1C2132.toInt(),
            Shader.TileMode.CLAMP
        )
        c.drawCircle(kx, ky, kr, fill)
        fill.shader = null
        stroke.color = if (active) 0xAAFFFFFF.toInt() else 0x33FFFFFF
        stroke.strokeWidth = fh * 0.004f
        c.drawCircle(kx, ky, kr, stroke)
        stroke.color = 0x22FFFFFF
        c.drawCircle(kx, ky, kr * 0.62f, stroke)
        stroke.strokeWidth = fh * 0.010f
    }

    // ----------------------------------------------------------------- toque

    override fun onTouchEvent(e: MotionEvent): Boolean {
        var skip = -1
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                val id = e.getPointerId(i)
                val x = e.getX(i)
                val y = e.getY(i)
                val hitR = stickR * 1.25f
                if (leftId == -1 && hypot(x - lsX, y - lsY) <= hitR) {
                    leftId = id
                } else if (rightId == -1 && hypot(x - rsX, y - rsY) <= hitR) {
                    rightId = id
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                skip = e.actionIndex
                val id = e.getPointerId(skip)
                if (id == leftId) leftId = -1
                if (id == rightId) rightId = -1
            }
            MotionEvent.ACTION_CANCEL -> {
                leftId = -1
                rightId = -1
                skip = Int.MAX_VALUE // ignora todos
            }
        }
        recompute(e, skip)
        return true
    }

    private fun recompute(e: MotionEvent, skip: Int) {
        var b = 0
        var nlvx = 0f
        var nlvy = 0f
        var nrvx = 0f
        var nrvy = 0f

        for (i in 0 until e.pointerCount) {
            if (skip == Int.MAX_VALUE || i == skip) continue
            val id = e.getPointerId(i)
            val x = e.getX(i)
            val y = e.getY(i)
            if (id == leftId) {
                val v = stickVector(x - lsX, y - lsY)
                nlvx = v[0]; nlvy = v[1]
            } else if (id == rightId) {
                val v = stickVector(x - rsX, y - rsY)
                nrvx = v[0]; nrvy = v[1]
            } else {
                b = b or hit(x, y)
            }
        }

        lvx = nlvx; lvy = nlvy; rvx = nrvx; rvy = nrvy

        val ns = PadState(
            buttons = b,
            lx = (lvx * 127f).roundToInt(),
            ly = (lvy * 127f).roundToInt(),
            rx = (rvx * 127f).roundToInt(),
            ry = (rvy * 127f).roundToInt(),
            l2 = if ((b and Protocol.L2) != 0) 255 else 0,
            r2 = if ((b and Protocol.R2) != 0) 255 else 0
        )

        if (ns != state) {
            val pressedNow = ns.buttons and state.buttons.inv()
            if (pressedNow != 0) {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            }
            state = ns
            invalidate()
            onChange?.invoke(ns)
        }
    }

    /** Normaliza o deslocamento do dedo para -1..1 com zona morta pequena. */
    private fun stickVector(dx: Float, dy: Float): FloatArray {
        val len = hypot(dx, dy)
        if (len < stickR * 0.10f) return floatArrayOf(0f, 0f)
        val k = if (len > stickR) stickR / len else 1f
        return floatArrayOf(dx * k / stickR, dy * k / stickR)
    }

    private fun hit(x: Float, y: Float): Int {
        var bits = 0
        for (b in btns) {
            val inside = if (b.kind == RECT) {
                x >= b.rect.left - 10f && x <= b.rect.right + 10f &&
                    y >= b.rect.top - 10f && y <= b.rect.bottom + 10f
            } else {
                hypot(x - b.cx, y - b.cy) <= b.rad * 1.15f
            }
            if (inside) bits = bits or b.bit
        }

        // D-pad (8 direções)
        val dx = x - dpadX
        val dy = y - dpadY
        if (hypot(dx, dy) <= dpadR * 1.1f) {
            val t = dpadR * 0.2f
            if (dx > t) bits = bits or Protocol.RIGHT
            if (dx < -t) bits = bits or Protocol.LEFT
            if (dy > t) bits = bits or Protocol.DOWN
            if (dy < -t) bits = bits or Protocol.UP
        }
        return bits
    }
}
