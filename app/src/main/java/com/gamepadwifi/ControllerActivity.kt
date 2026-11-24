package com.gamepadwifi

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** Tela do celular: controle virtual que envia o estado por UDP para o TV Stick. */
class ControllerActivity : Activity() {

    private lateinit var pad: GamepadView
    private lateinit var statusView: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val seq = AtomicInteger(0)

    @Volatile private var socket: DatagramSocket? = null
    @Volatile private var target: InetAddress? = null
    @Volatile private var lastPong = 0L
    @Volatile private var closed = false

    private var pin = 0
    private var ip = ""
    private var tick = 0

    private val heartbeat = object : Runnable {
        override fun run() {
            if (closed) return
            sendState(pad.state)
            if (tick % 10 == 0) sendShort(Protocol.MAGIC_PING)
            tick++

            val ok = SystemClock.uptimeMillis() - lastPong < 2500
            statusView.text = if (ok) "● Conectado a $ip" else "○ Sem resposta de $ip — o receptor está ativo no TV Stick?"
            statusView.setTextColor(if (ok) Color.parseColor("#5BE3A0") else Color.parseColor("#FFB86B"))
            handler.postDelayed(this, 100)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ip = intent.getStringExtra("ip") ?: ""
        pin = intent.getIntExtra("pin", 0)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 28) {
            val lp = window.attributes
            lp.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = lp
        }

        pad = GamepadView(this)
        statusView = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#FFB86B"))
            text = "Conectando…"
            gravity = Gravity.CENTER
        }

        val root = FrameLayout(this)
        root.addView(pad, FrameLayout.LayoutParams(-1, -1))
        root.addView(
            statusView,
            FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = 6 }
        )
        setContentView(root)
        hideBars()

        pad.onChange = { s -> sendState(s) }

        io.execute {
            try {
                target = InetAddress.getByName(ip)
                val s = DatagramSocket()
                s.soTimeout = 1000
                socket = s
                startReceiver(s)
            } catch (e: Exception) {
                // o status na tela vai mostrar "sem resposta"
            }
        }
        handler.post(heartbeat)
    }

    private fun startReceiver(s: DatagramSocket) {
        Thread {
            val buf = ByteArray(32)
            val p = DatagramPacket(buf, buf.size)
            while (!closed) {
                try {
                    p.length = buf.size
                    s.receive(p)
                    if (p.length >= Protocol.SHORT_SIZE) {
                        val bb = ByteBuffer.wrap(buf, 0, p.length)
                        if (bb.int == Protocol.MAGIC_PONG && bb.int == pin) {
                            lastPong = SystemClock.uptimeMillis()
                        }
                    }
                } catch (e: java.net.SocketTimeoutException) {
                    // continua
                } catch (e: Exception) {
                    if (closed) return@Thread
                }
            }
        }.start()
    }

    private fun sendState(s: PadState) {
        val data = Protocol.encodeState(pin, seq.incrementAndGet(), s)
        sendBytes(data)
    }

    private fun sendShort(magic: Int) {
        sendBytes(Protocol.encodeShort(magic, pin))
    }

    private fun sendBytes(data: ByteArray) {
        if (closed) return
        io.execute {
            val s = socket
            val t = target
            if (s != null && t != null) {
                try {
                    s.send(DatagramPacket(data, data.size, t, Protocol.PORT))
                } catch (e: Exception) {
                    // rede indisponível por um instante; o heartbeat reenvia
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun hideBars() {
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN
            or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars()
    }

    override fun onDestroy() {
        closed = true
        handler.removeCallbacks(heartbeat)
        // solta todos os botões no receptor antes de sair
        val s = socket
        val t = target
        if (s != null && t != null) {
            val data = Protocol.encodeState(pin, seq.incrementAndGet(), PadState())
            io.execute {
                try {
                    s.send(DatagramPacket(data, data.size, t, Protocol.PORT))
                } catch (e: Exception) {
                    // ignora
                }
                try {
                    s.close()
                } catch (e: Exception) {
                    // ignora
                }
            }
        }
        io.shutdown()
        super.onDestroy()
    }
}
