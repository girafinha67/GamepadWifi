package com.gamepadwifi

import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import java.lang.reflect.Method
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer

/**
 * Servidor que roda NO TV STICK com permissão de "shell" (iniciado via ADB local pelo
 * ReceiverActivity, usando: app_process / com.gamepadwifi.InputServer <PIN>).
 *
 * Ele recebe o estado do controle por UDP e injeta eventos de gamepad (botões + analógicos)
 * no sistema Android, do mesmo jeito que o scrcpy injeta toques e teclas.
 */
object InputServer {

    private lateinit var manager: Any
    private lateinit var injectMethod: Method
    private var pin = 0
    private var prev = PadState()

    /** bit do botão -> keycode Android */
    private val KEYS = arrayOf(
        intArrayOf(Protocol.CROSS, KeyEvent.KEYCODE_BUTTON_A),
        intArrayOf(Protocol.CIRCLE, KeyEvent.KEYCODE_BUTTON_B),
        intArrayOf(Protocol.SQUARE, KeyEvent.KEYCODE_BUTTON_X),
        intArrayOf(Protocol.TRIANGLE, KeyEvent.KEYCODE_BUTTON_Y),
        intArrayOf(Protocol.L1, KeyEvent.KEYCODE_BUTTON_L1),
        intArrayOf(Protocol.R1, KeyEvent.KEYCODE_BUTTON_R1),
        intArrayOf(Protocol.L2, KeyEvent.KEYCODE_BUTTON_L2),
        intArrayOf(Protocol.R2, KeyEvent.KEYCODE_BUTTON_R2),
        intArrayOf(Protocol.L3, KeyEvent.KEYCODE_BUTTON_THUMBL),
        intArrayOf(Protocol.R3, KeyEvent.KEYCODE_BUTTON_THUMBR),
        intArrayOf(Protocol.SHARE, KeyEvent.KEYCODE_BUTTON_SELECT),
        intArrayOf(Protocol.OPTIONS, KeyEvent.KEYCODE_BUTTON_START),
        intArrayOf(Protocol.PS, KeyEvent.KEYCODE_BUTTON_MODE),
        intArrayOf(Protocol.UP, KeyEvent.KEYCODE_DPAD_UP),
        intArrayOf(Protocol.DOWN, KeyEvent.KEYCODE_DPAD_DOWN),
        intArrayOf(Protocol.LEFT, KeyEvent.KEYCODE_DPAD_LEFT),
        intArrayOf(Protocol.RIGHT, KeyEvent.KEYCODE_DPAD_RIGHT)
    )

    @JvmStatic
    fun main(args: Array<String>) {
        val p = args.getOrNull(0)?.toIntOrNull()
        if (p == null) {
            println("uso: InputServer <pin>")
            return
        }
        pin = p

        try {
            setupInjector()
        } catch (t: Throwable) {
            println("Nao foi possivel preparar o injetor de eventos: $t")
            return
        }

        val socket: DatagramSocket
        try {
            socket = DatagramSocket(Protocol.PORT)
        } catch (t: Throwable) {
            println("Porta ${Protocol.PORT} ocupada (ja existe um servidor rodando?): $t")
            return
        }
        socket.soTimeout = 500
        println("InputServer ativo na porta ${Protocol.PORT}")

        val buf = ByteArray(64)
        val pkt = DatagramPacket(buf, buf.size)
        var lastSeq = 0
        var lastRx = SystemClock.uptimeMillis()

        while (true) {
            try {
                pkt.length = buf.size
                socket.receive(pkt)
                if (pkt.length < Protocol.SHORT_SIZE) continue

                val bb = ByteBuffer.wrap(buf, 0, pkt.length)
                val magic = bb.int
                if (bb.int != pin) continue

                val now = SystemClock.uptimeMillis()
                if (magic == Protocol.MAGIC_PING) {
                    val reply = Protocol.encodeShort(Protocol.MAGIC_PONG, pin)
                    socket.send(DatagramPacket(reply, reply.size, pkt.address, pkt.port))
                } else if (magic == Protocol.MAGIC_QUIT) {
                    release()
                    socket.close()
                    println("InputServer encerrado")
                    System.exit(0)
                } else if (magic == Protocol.MAGIC_STATE && pkt.length >= Protocol.STATE_SIZE) {
                    val seq = bb.int
                    // descarta pacotes velhos/fora de ordem (mas aceita se ficou >1s sem receber)
                    if (now - lastRx < 1000 && seq - lastSeq <= 0) continue
                    lastSeq = seq
                    val buttons = bb.int
                    val lx = bb.get().toInt()
                    val ly = bb.get().toInt()
                    val rx = bb.get().toInt()
                    val ry = bb.get().toInt()
                    val l2 = bb.get().toInt() and 0xFF
                    val r2 = bb.get().toInt() and 0xFF
                    apply(PadState(buttons, lx, ly, rx, ry, l2, r2))
                }
                lastRx = now
            } catch (e: SocketTimeoutException) {
                // Segurança: se o celular sumiu, solta tudo para nada ficar "preso"
                if (SystemClock.uptimeMillis() - lastRx > 1500 && prev != PadState()) {
                    release()
                }
            } catch (t: Throwable) {
                println("Erro: $t")
            }
        }
    }

    private fun setupInjector() {
        // Android 14+ moveu a lógica para InputManagerGlobal
        val cls = try {
            Class.forName("android.hardware.input.InputManagerGlobal")
        } catch (e: ClassNotFoundException) {
            Class.forName("android.hardware.input.InputManager")
        }
        val getInstance = cls.getDeclaredMethod("getInstance")
        getInstance.isAccessible = true
        manager = getInstance.invoke(null)!!
        injectMethod = manager.javaClass.getMethod(
            "injectInputEvent",
            InputEvent::class.java,
            Int::class.javaPrimitiveType
        )
    }

    private fun inject(ev: InputEvent) {
        try {
            injectMethod.invoke(manager, ev, 0) // 0 = INJECT_INPUT_EVENT_MODE_ASYNC
        } catch (t: Throwable) {
            println("Falha ao injetar: $t")
        }
    }

    private fun release() {
        apply(PadState())
    }

    private fun apply(s: PadState) {
        val changed = s.buttons xor prev.buttons
        if (changed != 0) {
            for (m in KEYS) {
                if ((changed and m[0]) != 0) {
                    sendKey(m[1], (s.buttons and m[0]) != 0)
                }
            }
        }
        if (s.lx != prev.lx || s.ly != prev.ly || s.rx != prev.rx || s.ry != prev.ry ||
            s.l2 != prev.l2 || s.r2 != prev.r2
        ) {
            sendAxes(s)
        }
        prev = s
    }

    private fun sendKey(code: Int, down: Boolean) {
        val now = SystemClock.uptimeMillis()
        var source = InputDevice.SOURCE_GAMEPAD
        if (code >= KeyEvent.KEYCODE_DPAD_UP && code <= KeyEvent.KEYCODE_DPAD_RIGHT) {
            source = source or InputDevice.SOURCE_DPAD
        }
        val ev = KeyEvent(
            now, now,
            if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP,
            code, 0, 0, -1, 0, 0, source
        )
        inject(ev)
    }

    private fun sendAxes(s: PadState) {
        val now = SystemClock.uptimeMillis()
        val props = MotionEvent.PointerProperties()
        props.id = 0
        props.toolType = MotionEvent.TOOL_TYPE_UNKNOWN

        val c = MotionEvent.PointerCoords()
        c.clear()
        c.setAxisValue(MotionEvent.AXIS_X, s.lx / 127f)
        c.setAxisValue(MotionEvent.AXIS_Y, s.ly / 127f)
        c.setAxisValue(MotionEvent.AXIS_Z, s.rx / 127f)
        c.setAxisValue(MotionEvent.AXIS_RZ, s.ry / 127f)
        val lt = s.l2 / 255f
        val rt = s.r2 / 255f
        c.setAxisValue(MotionEvent.AXIS_LTRIGGER, lt)
        c.setAxisValue(MotionEvent.AXIS_RTRIGGER, rt)
        c.setAxisValue(MotionEvent.AXIS_BRAKE, lt)
        c.setAxisValue(MotionEvent.AXIS_GAS, rt)

        val ev = MotionEvent.obtain(
            now, now, MotionEvent.ACTION_MOVE, 1,
            arrayOf(props), arrayOf(c),
            0, 0, 1f, 1f, -1, 0, InputDevice.SOURCE_JOYSTICK, 0
        )
        inject(ev)
        ev.recycle()
    }
}
