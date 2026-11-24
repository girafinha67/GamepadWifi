package com.gamepadwifi

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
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

        const val COL_BG = 0xFF0E1116.toInt()
        const val COL_OFF = 0xFF2A2F3A.toInt()
        const val COL_ON = 0xFF5C6BC0.toInt()
        const val COL_BASE = 0xFF1B2029.toInt()
        const val COL_RING = 0xFF3A4152.toInt()
        const val COL_TEXT = 0xFFE6E9F0.toInt()
        const val COL_CROSS = 0xFF6AA9FF.toInt()
        const val COL_CIRCLE = 0xFFFF6B6B.toInt()
        const val COL_SQUARE = 0xFFE58BD6.toInt()
        const val COL_TRIANGLE = 0xFF5BE3A0.toInt()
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
        isFakeBoldText = true
    }
    private val path = Path()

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

        text.textSize = fh * 0.045f
        stroke.strokeWidth = fh * 0.012f
    }

    // ---------------------------------------------------------------- desenho

    override fun onDraw(c: Canvas) {
        c.drawColor(COL_BG)
        for (b in btns) drawBtn(c, b)
        drawDpad(c)
        drawStick(c, lsX, lsY, lvx, lvy)
        drawStick(c, rsX, rsY, rvx, rvy)
    }

    private fun drawLabel(c: Canvas, label: String, x: Float, y: Float) {
        c.drawText(label, x, y - (text.ascent() + text.descent()) / 2f, text)
    }

    private fun drawBtn(c: Canvas, b: Btn) {
        val on = (state.buttons and b.bit) != 0
        fill.color = if (on) COL_ON else COL_OFF
        when (b.kind) {
            RECT -> {
                c.drawRoundRect(b.rect, 18f, 18f, fill)
                drawLabel(c, b.label, b.rect.centerX(), b.rect.centerY())
            }
            ROUND -> {
                c.drawCircle(b.cx, b.cy, b.rad, fill)
                drawLabel(c, b.label, b.cx, b.cy)
            }
            else -> {
                c.drawCircle(b.cx, b.cy, b.rad, fill)
                drawSymbol(c, b)
            }
        }
    }

    private fun drawSymbol(c: Canvas, b: Btn) {
        val r = b.rad
        stroke.strokeWidth = r * 0.16f
        when (b.bit) {
            Protocol.CROSS -> {
                stroke.color = COL_CROSS
                val k = r * 0.4f
                c.drawLine(b.cx - k, b.cy - k, b.cx + k, b.cy + k, stroke)
                c.drawLine(b.cx - k, b.cy + k, b.cx + k, b.cy - k, stroke)
            }
            Protocol.CIRCLE -> {
                stroke.color = COL_CIRCLE
                c.drawCircle(b.cx, b.cy, r * 0.4f, stroke)
            }
            Protocol.SQUARE -> {
                stroke.color = COL_SQUARE
                val k = r * 0.38f
                c.drawRect(b.cx - k, b.cy - k, b.cx + k, b.cy + k, stroke)
            }
            Protocol.TRIANGLE -> {
                stroke.color = COL_TRIANGLE
                path.reset()
                path.moveTo(b.cx, b.cy - r * 0.42f)
                path.lineTo(b.cx + r * 0.44f, b.cy + r * 0.32f)
                path.lineTo(b.cx - r * 0.44f, b.cy + r * 0.32f)
                path.close()
                c.drawPath(path, stroke)
            }
        }
        stroke.strokeWidth = height * 0.012f
    }

    private fun drawDpad(c: Canvas) {
        val half = dpadR * 0.31f
        val bits = intArrayOf(Protocol.UP, Protocol.DOWN, Protocol.LEFT, Protocol.RIGHT)
        val rects = arrayOf(
            RectF(dpadX - half, dpadY - dpadR, dpadX + half, dpadY),
            RectF(dpadX - half, dpadY, dpadX + half, dpadY + dpadR),
            RectF(dpadX - dpadR, dpadY - half, dpadX, dpadY + half),
            RectF(dpadX, dpadY - half, dpadX + dpadR, dpadY + half)
        )
        fill.color = COL_OFF
        c.drawRoundRect(dpadX - half, dpadY - half, dpadX + half, dpadY + half, 8f, 8f, fill)
        for (i in 0 until 4) {
            fill.color = if ((state.buttons and bits[i]) != 0) COL_ON else COL_OFF
            c.drawRoundRect(rects[i], 14f, 14f, fill)
        }
    }

    private fun drawStick(c: Canvas, cx: Float, cy: Float, vx: Float, vy: Float) {
        fill.color = COL_BASE
        c.drawCircle(cx, cy, stickR, fill)
        stroke.color = COL_RING
        c.drawCircle(cx, cy, stickR, stroke)
        val active = vx != 0f || vy != 0f
        fill.color = if (active) COL_ON else COL_OFF
        c.drawCircle(cx + vx * stickR * 0.55f, cy + vy * stickR * 0.55f, stickR * 0.45f, fill)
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
