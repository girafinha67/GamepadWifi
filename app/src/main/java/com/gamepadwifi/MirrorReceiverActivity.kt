package com.gamepadwifi

import android.animation.ObjectAnimator
import android.app.Activity
import android.graphics.Color
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.Surface
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.min

/**
 * TV: recebe o espelhamento do celular. O vídeo H.264 vai direto do decodificador de hardware
 * para a tela (sem cópias) e o áudio PCM toca num AudioTrack de baixa latência.
 * Aberta automaticamente pelo celular (via receptor) ou pelo botão no app da TV.
 */
class MirrorReceiverActivity : Activity(), SurfaceHolder.Callback {

    private lateinit var ui: Ui
    private lateinit var root: FrameLayout
    private lateinit var surfaceView: SurfaceView
    private lateinit var waiting: LinearLayout
    private lateinit var hud: TextView
    private lateinit var pulse: View
    private val handler = Handler(Looper.getMainLooper())

    @Volatile private var surface: Surface? = null
    @Volatile private var destroyed = false
    private var server: ServerSocket? = null
    @Volatile private var client: Socket? = null
    @Volatile private var out: DataOutputStream? = null

    private val lock = Any()
    private var decoder: MediaCodec? = null
    @Volatile private var waitKey = false
    private var lastW = 0
    private var lastH = 0
    private var lastCsd: ByteArray? = null
    @Volatile private var streaming = false

    private var track: AudioTrack? = null
    private var audioThread: Thread? = null
    private val audioQ = LinkedBlockingQueue<ByteArray>()

    private val bytesIn = AtomicLong(0)
    private val framesShown = AtomicInteger(0)
    private var lastBytes = 0L
    private var lastFrames = 0
    private var hudUntil = 0L

    private fun pin(): Int = getSharedPreferences("gamepadwifi", MODE_PRIVATE).getInt("receiver_pin", 0)

    // ------------------------------------------------------------------ tela

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)

        surfaceView = SurfaceView(this)
        surfaceView.holder.addCallback(this)
        root.addView(surfaceView, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))

        waiting = buildWaiting()
        root.addView(waiting, FrameLayout.LayoutParams(-1, -1))

        hud = ui.text("", 13f, Theme.TEXT, Fonts.displaySemi).apply {
            background = ui.shape(0xCC0B0E16.toInt(), 12f, Theme.STROKE, 1f)
            setPadding(ui.dp(14), ui.dp(8), ui.dp(14), ui.dp(8))
            visibility = View.GONE
        }
        root.addView(
            hud,
            FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
                setMargins(ui.dp(24), ui.dp(20), 0, 0)
            }
        )
        setContentView(root)
        hideBars()

        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitSurface() }

        Thread { serverLoop() }.apply { name = "mirror-server"; start() }
        handler.post(statsTick)
    }

    private fun buildWaiting(): LinearLayout {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Theme.BG)
        }
        val chip = ui.iconChip(R.drawable.ic_cast, Theme.ACCENT2, 84)
        pulse = chip
        col.addView(chip, ui.lp(ui.dp(84), ui.dp(84), b = 22))
        col.addView(ui.title("Espelhamento de tela", 30f))
        col.addView(ui.muted("Aguardando o celular…", 16f), ui.lp(Ui.WRAP, Ui.WRAP, t = 8, b = 26))

        val info = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun box(label: String, value: String): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = ui.shape(Theme.SURFACE, 20f, Theme.STROKE, 1f)
            setPadding(ui.dp(28), ui.dp(16), ui.dp(28), ui.dp(16))
            addView(ui.label(label))
            addView(ui.text(value, 30f, Theme.TEXT, Fonts.display), ui.lp(Ui.WRAP, Ui.WRAP, t = 6))
        }
        info.addView(box("IP da TV", localIp()), ui.lp(Ui.WRAP, Ui.WRAP, r = 14))
        info.addView(box("PIN", pin().toString()))
        col.addView(info)

        col.addView(
            ui.muted(
                "No celular: abra o GamePad Wi-Fi, digite esse IP e PIN e toque em \"Iniciar espelhamento\".\nVoltar no controle remoto encerra.",
                13f
            ).apply { gravity = Gravity.CENTER },
            ui.lp(Ui.WRAP, Ui.WRAP, t = 26)
        )

        ObjectAnimator.ofFloat(pulse, "alpha", 1f, 0.35f).apply {
            duration = 900
            repeatCount = ObjectAnimator.INFINITE
            repeatMode = ObjectAnimator.REVERSE
            start()
        }
        return col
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

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            finish()
            return true
        }
        // qualquer outra tecla mostra as estatísticas por alguns segundos
        hudUntil = System.currentTimeMillis() + 5000
        return super.onKeyDown(keyCode, event)
    }

    /** Ajusta o vídeo para caber na tela sem esticar (barras pretas dos lados se for retrato). */
    private fun fitSurface() {
        val w = lastW
        val h = lastH
        val rw = root.width
        val rh = root.height
        if (w <= 0 || h <= 0 || rw <= 0 || rh <= 0) return
        val k = min(rw / w.toFloat(), rh / h.toFloat())
        val nw = (w * k).toInt()
        val nh = (h * k).toInt()
        val lp = surfaceView.layoutParams as FrameLayout.LayoutParams
        if (lp.width != nw || lp.height != nh) {
            lp.width = nw
            lp.height = nh
            lp.gravity = Gravity.CENTER
            surfaceView.layoutParams = lp
        }
    }

    private fun showStreaming(on: Boolean) {
        handler.post {
            waiting.visibility = if (on) View.GONE else View.VISIBLE
            hud.visibility = if (on) View.VISIBLE else View.GONE
            if (on) hudUntil = System.currentTimeMillis() + 6000
        }
    }

    private val statsTick = object : Runnable {
        override fun run() {
            val b = bytesIn.get()
            val f = framesShown.get()
            val mbps = (b - lastBytes) * 8f / 1_000_000f
            val fps = f - lastFrames
            lastBytes = b
            lastFrames = f
            if (streaming) {
                hud.text = "${lastW}×${lastH}  •  $fps fps  •  ${"%.1f".format(mbps)} Mbps"
                hud.visibility = if (System.currentTimeMillis() < hudUntil) View.VISIBLE else View.GONE
            }
            handler.postDelayed(this, 1000)
        }
    }

    // --------------------------------------------------------------- surface

    override fun surfaceCreated(holder: SurfaceHolder) {
        surface = holder.surface
        // voltou do segundo plano no meio de uma sessão: religa o decodificador
        val csd = lastCsd
        if (streaming && csd != null) {
            startDecoder(lastW, lastH, csd)
            requestKey()
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surface = null
        stopDecoder()
    }

    // ------------------------------------------------------------------ rede

    private fun serverLoop() {
        var ss: ServerSocket? = null
        for (i in 0 until 10) {
            try {
                val s = ServerSocket()
                s.reuseAddress = true
                s.bind(InetSocketAddress(Protocol.MIRROR_PORT))
                ss = s
                break
            } catch (e: IOException) {
                try {
                    Thread.sleep(300)
                } catch (x: InterruptedException) {
                    return
                }
            }
        }
        if (ss == null) return
        server = ss
        while (!destroyed) {
            try {
                val c = ss.accept()
                Thread { handleClient(c) }.apply { name = "mirror-client"; start() }
            } catch (e: Exception) {
                if (destroyed) return
            }
        }
    }

    private fun handleClient(s: Socket) {
        // um celular por vez: o novo derruba o anterior
        client?.let {
            try {
                it.close()
            } catch (e: Exception) {
                // ignora
            }
        }
        client = s
        try {
            s.tcpNoDelay = true
            s.receiveBufferSize = 1 shl 20
            s.soTimeout = 4000
            val din = DataInputStream(BufferedInputStream(s.getInputStream(), 1 shl 16))
            val dout = DataOutputStream(BufferedOutputStream(s.getOutputStream()))
            if (din.readInt() != Protocol.MAGIC_MIRROR_HELLO) return
            val p = din.readInt()
            din.readInt() // versão
            if (p != pin()) {
                dout.writeByte(0)
                dout.flush()
                return
            }
            val caps = decoderCaps()
            dout.writeByte(1)
            dout.writeInt(caps[0])
            dout.writeInt(caps[1])
            dout.flush()
            out = dout
            s.soTimeout = 8000 // o celular manda áudio e pings o tempo todo

            bytesIn.set(0)
            lastBytes = 0
            streaming = true
            waitKey = false
            showStreaming(true)
            readLoop(din)
        } catch (e: Exception) {
            // sessão terminou
        } finally {
            if (client === s) {
                streaming = false
                out = null
                stopDecoder()
                stopAudio()
                lastCsd = null
                client = null
                showStreaming(false)
            }
            try {
                s.close()
            } catch (e: Exception) {
                // ignora
            }
        }
    }

    private fun readLoop(din: DataInputStream) {
        val hdr = ByteArray(Protocol.FRAME_HEADER)
        while (!destroyed) {
            din.readFully(hdr)
            val bb = ByteBuffer.wrap(hdr)
            val type = bb.get().toInt() and 0xFF
            val pts = bb.long
            val len = bb.int
            if (len < 0 || len > (16 shl 20)) throw IOException("quadro inválido")
            val data = if (len > 0) ByteArray(len) else ByteArray(0)
            if (len > 0) din.readFully(data)
            bytesIn.addAndGet((len + Protocol.FRAME_HEADER).toLong())

            when (type) {
                Protocol.F_VCONFIG -> {
                    val b = ByteBuffer.wrap(data)
                    val w = b.int
                    val h = b.int
                    val csd = ByteArray(data.size - 8)
                    b.get(csd)
                    lastW = w
                    lastH = h
                    lastCsd = csd
                    handler.post { fitSurface() }
                    startDecoder(w, h, csd)
                    requestKey()
                }
                Protocol.F_VKEY -> feedVideo(true, pts, data)
                Protocol.F_VDELTA -> feedVideo(false, pts, data)
                Protocol.F_ACONFIG -> {
                    val b = ByteBuffer.wrap(data)
                    startAudio(b.int, b.int)
                }
                Protocol.F_APCM -> {
                    audioQ.offer(data)
                    // atraso acumulado (rede em rajada): descarta o mais velho para ficar em tempo real
                    while (audioQ.size > 25) audioQ.poll()
                }
                Protocol.F_PING -> {
                    val o = out
                    if (o != null) {
                        synchronized(o) {
                            o.writeByte(Protocol.R_PONG)
                            o.writeLong(pts)
                            o.flush()
                        }
                    }
                }
            }
        }
    }

    private fun requestKey() {
        val o = out ?: return
        try {
            synchronized(o) {
                o.writeByte(Protocol.R_KEYREQ)
                o.flush()
            }
        } catch (e: Exception) {
            // conexão caindo
        }
    }

    // ---------------------------------------------------------------- vídeo

    private fun startDecoder(w: Int, h: Int, csd: ByteArray) {
        synchronized(lock) {
            stopDecoderLocked()
            val surf = surface ?: return
            try {
                val f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h)
                f.setByteBuffer("csd-0", ByteBuffer.wrap(csd))
                f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 4 * 1024 * 1024)
                f.setInteger(MediaFormat.KEY_PRIORITY, 0)
                if (Build.VERSION.SDK_INT >= 30) f.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                // chaves de baixa latência de alguns fabricantes (ignoradas se não existirem)
                f.setInteger("vendor.qti-ext-dec-low-latency.enable", 1)
                f.setInteger("vendor.rtc-ext-dec-low-latency.enable", 1)
                f.setInteger("vendor.low-latency.enable", 1)
                val d = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                d.configure(f, surf, null, 0)
                d.start()
                decoder = d
                waitKey = false
                val th = Thread {
                    val info = MediaCodec.BufferInfo()
                    try {
                        while (!destroyed && decoder === d) {
                            val i = d.dequeueOutputBuffer(info, 10_000)
                            if (i >= 0) {
                                d.releaseOutputBuffer(i, true) // mostra já: vários quadros no mesmo vsync = fica o último
                                framesShown.incrementAndGet()
                            }
                        }
                    } catch (e: Exception) {
                        // decodificador parado
                    }
                }
                th.name = "mirror-decode-out"
                th.priority = Thread.MAX_PRIORITY
                th.start()
            } catch (e: Exception) {
                decoder = null
                handler.post {
                    hud.text = "A TV não conseguiu decodificar o vídeo (${e.javaClass.simpleName}). Tente a qualidade Equilibrado."
                    hud.visibility = View.VISIBLE
                    hudUntil = System.currentTimeMillis() + 15000
                }
            }
        }
    }

    private fun stopDecoder() {
        synchronized(lock) { stopDecoderLocked() }
    }

    private fun stopDecoderLocked() {
        val d = decoder
        decoder = null
        if (d != null) {
            try {
                d.stop()
            } catch (e: Exception) {
                // ignora
            }
            try {
                d.release()
            } catch (e: Exception) {
                // ignora
            }
        }
    }

    private fun feedVideo(key: Boolean, pts: Long, data: ByteArray) {
        val d = decoder ?: return
        if (waitKey && !key) return
        try {
            val idx = d.dequeueInputBuffer(15_000)
            if (idx < 0) {
                // decodificador atrasado: pula e pede um quadro completo, para não crescer o atraso
                waitKey = true
                requestKey()
                return
            }
            val buf = d.getInputBuffer(idx) ?: return
            buf.clear()
            if (data.size > buf.capacity()) {
                d.queueInputBuffer(idx, 0, 0, pts, 0)
                waitKey = true
                requestKey()
                return
            }
            buf.put(data)
            d.queueInputBuffer(idx, 0, data.size, pts, 0)
            if (key) waitKey = false
        } catch (e: Exception) {
            // decodificador sendo trocado
        }
    }

    /** Maior resolução/FPS que o decodificador H.264 de hardware desta TV aguenta. */
    private fun decoderCaps(): IntArray {
        val cands = arrayOf(
            intArrayOf(2560, 1440, 60), intArrayOf(2560, 1440, 30),
            intArrayOf(1920, 1080, 60), intArrayOf(1920, 1080, 30),
            intArrayOf(1280, 720, 60), intArrayOf(1280, 720, 30)
        )
        var best = cands.size - 1
        try {
            val infos = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { ci ->
                !ci.isEncoder && ci.supportedTypes.any { it.equals("video/avc", true) }
            }
            val hw = if (Build.VERSION.SDK_INT >= 29) infos.filter { it.isHardwareAccelerated } else infos
            val use = if (hw.isNotEmpty()) hw else infos
            var found = cands.size
            for (ci in use) {
                val vc = ci.getCapabilitiesForType("video/avc").videoCapabilities ?: continue
                for (i in cands.indices) {
                    val c = cands[i]
                    if (vc.areSizeAndRateSupported(c[0], c[1], c[2].toDouble())) {
                        found = min(found, i)
                        break
                    }
                }
            }
            if (found < cands.size) best = found
        } catch (e: Exception) {
            // usa o mais conservador
        }
        return intArrayOf(cands[best][0], cands[best][2])
    }

    // ---------------------------------------------------------------- áudio

    private fun startAudio(rate: Int, channels: Int) {
        stopAudio()
        try {
            val mask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
            val minBuf = AudioTrack.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT)
            val bytesPerMs = rate * 2 * channels / 1000
            val size = max(minBuf, bytesPerMs * 50) // ~50 ms: baixo atraso sem falhas
            val t = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate)
                        .setChannelMask(mask)
                        .build()
                )
                .setBufferSizeInBytes(size)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()
            audioQ.clear()
            track = t
            t.play()
            val th = Thread {
                try {
                    while (!destroyed && track === t) {
                        val chunk = audioQ.poll(100, TimeUnit.MILLISECONDS) ?: continue
                        t.write(chunk, 0, chunk.size)
                    }
                } catch (e: Exception) {
                    // áudio encerrado
                }
            }
            th.name = "mirror-audio-out"
            th.priority = Thread.MAX_PRIORITY
            audioThread = th
            th.start()
        } catch (e: Exception) {
            track = null
        }
    }

    private fun stopAudio() {
        val t = track
        track = null
        audioThread = null
        audioQ.clear()
        if (t != null) {
            try {
                t.pause()
                t.flush()
            } catch (e: Exception) {
                // ignora
            }
            try {
                t.release()
            } catch (e: Exception) {
                // ignora
            }
        }
    }

    // ------------------------------------------------------------------ misc

    private fun localIp(): String {
        try {
            for (ni in NetworkInterface.getNetworkInterfaces()) {
                if (!ni.isUp || ni.isLoopback) continue
                for (a in ni.inetAddresses) {
                    if (a is Inet4Address && !a.isLoopbackAddress && a.isSiteLocalAddress) {
                        return a.hostAddress ?: "?"
                    }
                }
            }
        } catch (e: Exception) {
            // ignora
        }
        return "(sem Wi-Fi?)"
    }

    override fun onDestroy() {
        destroyed = true
        handler.removeCallbacksAndMessages(null)
        try {
            client?.close()
        } catch (e: Exception) {
            // ignora
        }
        try {
            server?.close()
        } catch (e: Exception) {
            // ignora
        }
        stopDecoder()
        stopAudio()
        super.onDestroy()
    }
}
