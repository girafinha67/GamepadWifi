package com.gamepadwifi

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Converte eventos do controle FÍSICO (Bluetooth) em estado do gamepad e do ponteiro.
 * Usado pela tela do controle (primeiro plano) e pelo serviço de acessibilidade (botões em segundo plano).
 */
object PhysicalInput {

    private var keyBits = 0
    private var hatBits = 0
    private var lx = 0
    private var ly = 0
    private var rx = 0
    private var ry = 0
    private var l2 = 0
    private var r2 = 0

    // touchpad
    private var tpActive = false
    private var tpLastX = 0f
    private var tpLastY = 0f
    private var tpDownTime = 0L
    private var tpMoved = 0f

    @Synchronized
    fun reset() {
        keyBits = 0; hatBits = 0
        lx = 0; ly = 0; rx = 0; ry = 0; l2 = 0; r2 = 0
        tpActive = false
        Bridge.setPhysicalClick(false)
        publish()
    }

    private fun publish() {
        var b = keyBits or hatBits
        var a2 = l2
        var b2 = r2
        if ((keyBits and Protocol.L2) != 0) a2 = 255
        if ((keyBits and Protocol.R2) != 0) b2 = 255
        if (a2 > 128) b = b or Protocol.L2
        if (b2 > 128) b = b or Protocol.R2
        Bridge.setPhysical(PadState(b, lx, ly, rx, ry, a2, b2))
    }

    private fun bitFor(code: Int): Int = when (code) {
        KeyEvent.KEYCODE_BUTTON_A -> Protocol.CROSS
        KeyEvent.KEYCODE_BUTTON_B -> Protocol.CIRCLE
        KeyEvent.KEYCODE_BUTTON_X -> Protocol.SQUARE
        KeyEvent.KEYCODE_BUTTON_Y -> Protocol.TRIANGLE
        KeyEvent.KEYCODE_BUTTON_L1 -> Protocol.L1
        KeyEvent.KEYCODE_BUTTON_R1 -> Protocol.R1
        KeyEvent.KEYCODE_BUTTON_L2 -> Protocol.L2
        KeyEvent.KEYCODE_BUTTON_R2 -> Protocol.R2
        KeyEvent.KEYCODE_BUTTON_THUMBL -> Protocol.L3
        KeyEvent.KEYCODE_BUTTON_THUMBR -> Protocol.R3
        KeyEvent.KEYCODE_BUTTON_SELECT -> Protocol.SHARE
        KeyEvent.KEYCODE_BUTTON_START -> Protocol.OPTIONS
        KeyEvent.KEYCODE_BUTTON_MODE -> Protocol.PS
        KeyEvent.KEYCODE_DPAD_UP -> Protocol.UP
        KeyEvent.KEYCODE_DPAD_DOWN -> Protocol.DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> Protocol.LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> Protocol.RIGHT
        else -> 0
    }

    private fun isPadSource(deviceId: Int, source: Int): Boolean {
        if (deviceId < 0) return false
        return (source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
    }

    /** @return true se o evento foi consumido (era do controle). */
    @Synchronized
    fun handleKey(ev: KeyEvent): Boolean {
        if (!isPadSource(ev.deviceId, ev.source)) return false
        Bridge.debug = "tecla: ${KeyEvent.keyCodeToString(ev.keyCode)}"
        val bit = bitFor(ev.keyCode)
        if (bit == 0) return false
        keyBits = if (ev.action == KeyEvent.ACTION_DOWN) keyBits or bit else keyBits and bit.inv()
        publish()
        return true
    }

    @Synchronized
    fun handleMotion(ev: MotionEvent): Boolean {
        if (ev.deviceId < 0 || ev.actionMasked != MotionEvent.ACTION_MOVE) return false
        if ((ev.source and InputDevice.SOURCE_JOYSTICK) != InputDevice.SOURCE_JOYSTICK) return false

        val dev = ev.device
        fun has(axis: Int) = dev?.getMotionRange(axis, InputDevice.SOURCE_JOYSTICK) != null
        fun trig(axis: Int): Boolean {
            val r = dev?.getMotionRange(axis, InputDevice.SOURCE_JOYSTICK)
            return r != null && r.min >= 0f
        }
        fun v(axis: Int) = ev.getAxisValue(axis)

        // gatilhos: LTRIGGER/BRAKE e também eixos "tipo gatilho" (comuns em controles de PS4)
        var t1 = max(v(MotionEvent.AXIS_LTRIGGER), v(MotionEvent.AXIS_BRAKE))
        var t2 = max(v(MotionEvent.AXIS_RTRIGGER), v(MotionEvent.AXIS_GAS))
        val zTrig = trig(MotionEvent.AXIS_Z)
        val rzTrig = trig(MotionEvent.AXIS_RZ)
        if (trig(MotionEvent.AXIS_RX)) t1 = max(t1, v(MotionEvent.AXIS_RX))
        if (zTrig) t1 = max(t1, v(MotionEvent.AXIS_Z))
        if (trig(MotionEvent.AXIS_RY)) t2 = max(t2, v(MotionEvent.AXIS_RY))
        if (rzTrig) t2 = max(t2, v(MotionEvent.AXIS_RZ))

        // analógico direito: Z/RZ (PS4) ou RX/RY (estilo Xbox)
        val useZ = has(MotionEvent.AXIS_Z) && !zTrig && !rzTrig
        val sx = if (useZ) v(MotionEvent.AXIS_Z) else v(MotionEvent.AXIS_RX)
        val sy = if (useZ) v(MotionEvent.AXIS_RZ) else v(MotionEvent.AXIS_RY)

        lx = stick(v(MotionEvent.AXIS_X))
        ly = stick(v(MotionEvent.AXIS_Y))
        rx = stick(sx)
        ry = stick(sy)
        l2 = trigger(t1)
        r2 = trigger(t2)

        val hx = v(MotionEvent.AXIS_HAT_X)
        val hy = v(MotionEvent.AXIS_HAT_Y)
        var h = 0
        if (hx > 0.5f) h = h or Protocol.RIGHT
        if (hx < -0.5f) h = h or Protocol.LEFT
        if (hy > 0.5f) h = h or Protocol.DOWN
        if (hy < -0.5f) h = h or Protocol.UP
        hatBits = h

        publish()
        return true
    }

    /**
     * Eventos capturados (View.requestPointerCapture) — é por aqui que o touchpad do controle chega.
     * Só chegam com a tela do controle aberta e em primeiro plano.
     */
    @Synchronized
    fun handleCaptured(ev: MotionEvent): Boolean {
        val src = ev.source
        Bridge.setPhysicalClick((ev.buttonState and MotionEvent.BUTTON_PRIMARY) != 0)

        if ((src and InputDevice.SOURCE_MOUSE_RELATIVE) == InputDevice.SOURCE_MOUSE_RELATIVE) {
            if (ev.actionMasked == MotionEvent.ACTION_MOVE || ev.actionMasked == MotionEvent.ACTION_HOVER_MOVE) {
                Bridge.addPointer(ev.x, ev.y)
            }
            Bridge.debug = "ponteiro relativo"
            return true
        }

        if ((src and InputDevice.SOURCE_TOUCHPAD) == InputDevice.SOURCE_TOUCHPAD) {
            val padW = ev.device?.getMotionRange(MotionEvent.AXIS_X)?.max ?: 1920f
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    tpActive = true
                    tpLastX = ev.x
                    tpLastY = ev.y
                    tpDownTime = ev.eventTime
                    tpMoved = 0f
                }
                MotionEvent.ACTION_MOVE -> {
                    if (tpActive && ev.pointerCount == 1) {
                        val ddx = ev.x - tpLastX
                        val ddy = ev.y - tpLastY
                        tpLastX = ev.x
                        tpLastY = ev.y
                        tpMoved += abs(ddx) + abs(ddy)
                        Bridge.addPointer(ddx / padW * 1000f, ddy / padW * 1000f)
                    } else {
                        tpLastX = ev.x
                        tpLastY = ev.y
                    }
                }
                MotionEvent.ACTION_UP -> {
                    // toque rápido e curto no touchpad = clique
                    if (tpActive && ev.eventTime - tpDownTime < 220 && tpMoved < padW * 0.02f) {
                        Bridge.pulseClick()
                    }
                    tpActive = false
                }
                MotionEvent.ACTION_CANCEL -> tpActive = false
            }
            Bridge.debug = "touchpad"
            return true
        }
        return false
    }

    private fun stick(f: Float): Int {
        val d = if (abs(f) < 0.12f) 0f else f
        return (d * 127f).roundToInt().coerceIn(-127, 127)
    }

    private fun trigger(f: Float): Int {
        val d = if (f < 0.05f) 0f else f
        return (d * 255f).roundToInt().coerceIn(0, 255)
    }
}
