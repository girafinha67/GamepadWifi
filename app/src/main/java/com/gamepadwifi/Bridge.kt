package com.gamepadwifi

import android.os.SystemClock
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Lado do CELULAR. Junta o controle virtual (tela) e o controle físico (Bluetooth),
 * e envia o estado por UDP ao TV Stick. Só envia quando há alguma fonte ativa.
 */
object Bridge {

    @Volatile var running = false
    @Volatile var virtualOpen = false
    @Volatile var physicalName: String? = null
    @Volatile var lastPong = 0L
    @Volatile var debug = ""
    @Volatile var ip = ""

    private var pin = 0
    private var virtual = PadState()
    private var physical = PadState()
    private var physClick = false
    private var clickUntil = 0L
    private var pdx = 0f
    private var pdy = 0f

    private var socket: DatagramSocket? = null
    private var target: InetAddress? = null
    private var exec: ScheduledExecutorService? = null
    private val seq = AtomicInteger(0)
    private var tickCount = 0
    private var wasActive = false

    fun connected(): Boolean = SystemClock.uptimeMillis() - lastPong < 2500

    private fun active(): Boolean = virtualOpen || physicalName != null

    @Synchronized
    fun start(ip: String, pin: Int) {
        if (running && this.ip == ip && this.pin == pin) return
        stop()
        this.ip = ip
        this.pin = pin
        running = true
        val ex = Executors.newScheduledThreadPool(1)
        exec = ex
        ex.execute {
            try {
                target = InetAddress.getByName(ip)
                val s = DatagramSocket()
                s.soTimeout = 1000
                socket = s
                startReceiver(s)
            } catch (e: Exception) {
                debug = "erro de rede: ${e.message}"
            }
        }
        ex.scheduleWithFixedDelay({ tick() }, 100, 100, TimeUnit.MILLISECONDS)
    }

    @Synchronized
    fun stop() {
        if (!running) return
        running = false
        val ex = exec
        val s = socket
        exec = null
        socket = null
        if (ex != null) {
            try {
                ex.execute {
                    try {
                        val t = target
                        if (s != null && t != null) {
                            val d = Protocol.encodeState(pin, seq.incrementAndGet(), PadState())
                            s.send(DatagramPacket(d, d.size, t, Protocol.PORT))
                        }
                    } catch (e: Exception) {
                        // ignora
                    }
                    try {
                        s?.close()
                    } catch (e: Exception) {
                        // ignora
                    }
                }
                ex.shutdown()
            } catch (e: Exception) {
                // ignora
            }
        }
        wasActive = false
    }

    // ------------------------------------------------------------ entradas

    fun setVirtual(s: PadState) {
        virtual = s
        push()
    }

    fun setPhysical(s: PadState) {
        physical = s
        push()
    }

    fun setPhysicalClick(down: Boolean) {
        if (physClick != down) {
            physClick = down
            push()
        }
    }

    @Synchronized
    fun addPointer(dx: Float, dy: Float) {
        pdx += dx
        pdy += dy
        push()
    }

    fun pulseClick() {
        clickUntil = SystemClock.uptimeMillis() + 90
        push()
    }

    fun push() {
        try {
            exec?.execute {
                if (active()) sendState()
            }
        } catch (e: Exception) {
            // encerrando
        }
    }

    // --------------------------------------------------------------- envio

    private fun tick() {
        try {
            tickCount++
            if (tickCount % 10 == 0) {
                sendBytes(Protocol.encodeShort(Protocol.MAGIC_PING, pin))
            }
            val a = active()
            if (a) {
                sendState()
                wasActive = true
            } else if (wasActive) {
                sendBytes(Protocol.encodeState(pin, seq.incrementAndGet(), PadState()))
                wasActive = false
            }
        } catch (e: Throwable) {
            // continua no próximo tick
        }
    }

    private fun merged(): PadState {
        val v = virtual
        val p = physical
        var buttons = v.buttons or p.buttons
        if (physClick || SystemClock.uptimeMillis() < clickUntil) buttons = buttons or Protocol.CLICK
        // para cada eixo, vale o que estiver mais deslocado (físico ganha em empate)
        fun pick(a: Int, b: Int) = if (abs(b) >= abs(a)) b else a
        return PadState(
            buttons,
            pick(v.lx, p.lx), pick(v.ly, p.ly),
            pick(v.rx, p.rx), pick(v.ry, p.ry),
            max(v.l2, p.l2), max(v.r2, p.r2)
        )
    }

    private fun sendState() {
        var dx = 0
        var dy = 0
        synchronized(this) {
            dx = pdx.roundToInt().coerceIn(-32000, 32000)
            dy = pdy.roundToInt().coerceIn(-32000, 32000)
            pdx -= dx
            pdy -= dy
        }
        sendBytes(Protocol.encodeState(pin, seq.incrementAndGet(), merged(), dx, dy))
    }

    private fun sendBytes(data: ByteArray) {
        val s = socket ?: return
        val t = target ?: return
        try {
            s.send(DatagramPacket(data, data.size, t, Protocol.PORT))
        } catch (e: Exception) {
            // rede indisponível por um instante
        }
    }

    private fun startReceiver(s: DatagramSocket) {
        Thread {
            val buf = ByteArray(32)
            val p = DatagramPacket(buf, buf.size)
            while (running && !s.isClosed) {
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
                    return@Thread
                }
            }
        }.start()
    }
}
