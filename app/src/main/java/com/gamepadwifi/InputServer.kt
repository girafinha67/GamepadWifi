package com.gamepadwifi

import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import java.lang.reflect.Method
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.nio.ByteBuffer

/**
 * Servidor que roda NO TV STICK com permissão de "shell" (iniciado via ADB local pelo
 * ReceiverActivity, usando: app_process / com.gamepadwifi.InputServer <PIN> <LARGURA> <ALTURA>).
 *
 * Recebe o estado do controle por UDP e injeta no Android:
 *  - eventos de gamepad (botões + analógicos)
 *  - eventos de mouse (touchpad), com a posição do cursor enviada ao overlay do app
 */
object InputServer {

    private lateinit var manager: Any
    private lateinit var injectMethod: Method
    private var pin = 0
    private var prev = PadState()

    // Ponteiro (mouse)
    private var screenW = 1920f
    private var screenH = 1080f
    private var cx = 960f
    private var cy = 540f
    private var clickHeld = false
    private var mouseDownTime = 0L
    private var lastPointer = 0L
    private var cursorVisible = false
    private var cursorSocket: DatagramSocket? = null
    private var cursorAddr: InetAddress? = null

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
            println("uso: InputServer <pin> [largura] [altura]")
            return
        }
        pin = p
        screenW = (args.getOrNull(1)?.toFloatOrNull() ?: 1920f)
        screenH = (args.getOrNull(2)?.toFloatOrNull() ?: 1080f)
        cx = screenW / 2f
        cy = screenH / 2f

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
        try {
            cursorSocket = DatagramSocket()
            cursorAddr = InetAddress.getByName("127.0.0.1")
        } catch (t: Throwable) {
            println("Sem socket do cursor: $t")
        }
        println("InputServer ativo na porta ${Protocol.PORT} (tela ${screenW.toInt()}x${screenH.toInt()})")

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
                } else if (magic == Protocol.MAGIC_MIRROR_OPEN) {
                    openMirrorScreen()
                } else if (magic == Protocol.MAGIC_QUIT) {
                    release()
                    notifyCursor(false)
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
                    val dx = bb.short.toInt()
                    val dy = bb.short.toInt()
                    if (dx != 0 || dy != 0) movePointer(dx, dy)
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
            // some com o cursor depois de 4s parado
            if (cursorVisible && SystemClock.uptimeMillis() - lastPointer > 4000) {
                notifyCursor(false)
            }
        }
    }

    /** O celular pediu espelhamento: abre a tela de recepção na TV (este processo tem permissão de shell). */
    private fun openMirrorScreen() {
        try {
            Runtime.getRuntime().exec(
                arrayOf("am", "start", "-n", "com.gamepadwifi/com.gamepadwifi.MirrorReceiverActivity")
            )
        } catch (t: Throwable) {
            println("Nao consegui abrir a tela de espelhamento: $t")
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
        setClick(false)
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
            if ((changed and Protocol.CLICK) != 0) {
                setClick((s.buttons and Protocol.CLICK) != 0)
            }
        }
        if (s.lx != prev.lx || s.ly != prev.ly || s.rx != prev.rx || s.ry != prev.ry ||
            s.l2 != prev.l2 || s.r2 != prev.r2
        ) {
            sendAxes(s)
        }
        prev = s
    }

    // ------------------------------------------------------------- gamepad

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

    // --------------------------------------------------------------- mouse

    private fun movePointer(dx: Int, dy: Int) {
        val k = screenW / 1000f * 1.6f
        cx = (cx + dx * k).coerceIn(0f, screenW - 1f)
        cy = (cy + dy * k).coerceIn(0f, screenH - 1f)
        lastPointer = SystemClock.uptimeMillis()
        if (clickHeld) {
            sendMouse(MotionEvent.ACTION_MOVE, MotionEvent.BUTTON_PRIMARY)
        } else {
            sendMouse(MotionEvent.ACTION_HOVER_MOVE, 0)
        }
        notifyCursor(true)
    }

    private fun setClick(down: Boolean) {
        if (down == clickHeld) return
        clickHeld = down
        lastPointer = SystemClock.uptimeMillis()
        if (down) {
            sendMouse(MotionEvent.ACTION_DOWN, MotionEvent.BUTTON_PRIMARY)
            sendMouse(MotionEvent.ACTION_BUTTON_PRESS, MotionEvent.BUTTON_PRIMARY)
        } else {
            sendMouse(MotionEvent.ACTION_BUTTON_RELEASE, 0)
            sendMouse(MotionEvent.ACTION_UP, 0)
        }
        notifyCursor(true)
    }

    private fun sendMouse(action: Int, buttons: Int) {
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) mouseDownTime = now
        val props = MotionEvent.PointerProperties()
        props.id = 0
        props.toolType = MotionEvent.TOOL_TYPE_MOUSE

        val c = MotionEvent.PointerCoords()
        c.clear()
        c.x = cx
        c.y = cy
        c.pressure = if (buttons != 0) 1f else 0f
        c.size = 1f

        val ev = MotionEvent.obtain(
            if (mouseDownTime == 0L) now else mouseDownTime, now, action, 1,
            arrayOf(props), arrayOf(c),
            0, buttons, 1f, 1f, -1, 0, InputDevice.SOURCE_MOUSE, 0
        )
        inject(ev)
        ev.recycle()
    }

    /** Avisa o overlay do app (no stick) onde desenhar o ponteiro. */
    private fun notifyCursor(visible: Boolean) {
        cursorVisible = visible
        val s = cursorSocket ?: return
        val a = cursorAddr ?: return
        try {
            val b = "${cx.toInt()} ${cy.toInt()} ${if (visible) 1 else 0}".toByteArray()
            s.send(DatagramPacket(b, b.size, a, Protocol.CURSOR_PORT))
        } catch (t: Throwable) {
            // sem overlay ouvindo: tudo bem
        }
    }
}
