package com.gamepadwifi

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Display
import android.view.Surface
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.min

/**
 * CELULAR: captura a tela (MediaProjection) e o áudio interno (AudioPlaybackCapture),
 * codifica o vídeo em H.264 por hardware e manda tudo por Wi-Fi (TCP, sem buffer) para a TV.
 *
 * Baixa latência:
 *  - codificador em modo "tempo real", sem quadros B, CBR e com prioridade máxima;
 *  - áudio em PCM bruto de 10 ms (nenhum codec no meio);
 *  - se a rede engasgar, quadros velhos são descartados e a TV pede um quadro completo,
 *    em vez de acumular atraso.
 */
class MirrorService : Service() {

    companion object {
        const val ACTION_STOP = "com.gamepadwifi.MIRROR_STOP"
        private const val CHANNEL = "mirror"
        private const val NOTIF_ID = 3
        private const val SAMPLE_RATE = 48000
        private const val AUDIO_CHUNK = 1920 // 10 ms de áudio estéreo 16 bits a 48 kHz
        private const val MAX_VIDEO_PENDING = 5

        fun start(ctx: Context, code: Int, data: Intent, ip: String, pin: Int, preset: Int, audio: Boolean) {
            val i = Intent(ctx, MirrorService::class.java)
                .putExtra("code", code)
                .putExtra("data", data)
                .putExtra("ip", ip)
                .putExtra("pin", pin)
                .putExtra("preset", preset)
                .putExtra("audio", audio)
            ctx.startForegroundService(i)
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, MirrorService::class.java))
        }
    }

    private class Pkt(val type: Int, val pts: Long, val data: ByteArray)

    private val main = Handler(Looper.getMainLooper())
    private val queue = LinkedBlockingQueue<Pkt>()
    private val videoPending = AtomicInteger(0)
    private val bytesOut = AtomicLong(0)
    private val framesOut = AtomicInteger(0)

    @Volatile private var stopping = false
    @Volatile private var epoch = 0
    @Volatile private var waitKey = false
    private var started = false

    private var projection: MediaProjection? = null
    private var vdisplay: VirtualDisplay? = null
    private var codec: MediaCodec? = null
    private var codecSurface: Surface? = null
    private var drain: Thread? = null
    private var sock: Socket? = null
    private var audioRec: AudioRecord? = null
    private var dispListener: DisplayManager.DisplayListener? = null
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    private var wantAudio = true
    private var preset = MirrorPresets.ALL[MirrorPresets.DEFAULT]
    private var tvMaxLong = 1920
    private var tvMaxFps = 60
    private var effMaxLong = 1920
    private var effFps = 60
    private var effBitrate = 18_000_000
    private var curW = 0
    private var curH = 0
    private var dpi = 320

    override fun onBind(intent: Intent?): IBinder? = null

    // ---------------------------------------------------------------- início

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (started) return START_NOT_STICKY
        started = true

        startInForeground()

        val code = intent.getIntExtra("code", 0)
        @Suppress("DEPRECATION")
        val data: Intent? = intent.getParcelableExtra("data")
        val ip = intent.getStringExtra("ip") ?: ""
        val pin = intent.getIntExtra("pin", 0)
        val idx = intent.getIntExtra("preset", MirrorPresets.DEFAULT).coerceIn(0, MirrorPresets.ALL.size - 1)
        preset = MirrorPresets.ALL[idx]
        wantAudio = intent.getBooleanExtra("audio", true)

        MirrorState.reset()
        MirrorState.running = true
        MirrorState.phase = "Preparando…"

        acquireLocks()

        try {
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val p = mpm.getMediaProjection(code, data ?: throw IOException("sem permissão de captura"))
            p.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    main.post { stopSelf() }
                }
            }, main)
            projection = p
        } catch (t: Throwable) {
            fail("Não foi possível iniciar a captura de tela: ${t.message}")
            return START_NOT_STICKY
        }

        Thread { session(ip, pin) }.apply { name = "mirror-session"; start() }
        return START_NOT_STICKY
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Espelhamento de tela", NotificationManager.IMPORTANCE_LOW)
        )
        val stopIntent = PendingIntent.getService(
            this, 0,
            Intent(this, MirrorService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val open = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val action = Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_stop), "Parar", stopIntent
        ).build()
        val n = Notification.Builder(this, CHANNEL)
            .setContentTitle("Espelhando a tela na TV")
            .setContentText("Toque para abrir o GamePad Wi-Fi")
            .setSmallIcon(R.drawable.ic_cast)
            .setContentIntent(open)
            .addAction(action)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun acquireLocks() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "gamepadwifi:mirror").also { it.acquire() }
        @Suppress("DEPRECATION")
        val w = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        else @Suppress("DEPRECATION") WifiManager.WIFI_MODE_FULL_HIGH_PERF
        wifi = w.createWifiLock(mode, "gamepadwifi:mirrorwifi").also { it.acquire() }
    }

    // ---------------------------------------------------------------- sessão

    private fun session(ip: String, pin: Int) {
        try {
            MirrorState.phase = "Procurando a TV…"
            val s = connect(ip, pin)
                ?: throw IOException("Não encontrei a TV. Ative o receptor na TV (ou abra \"Tela de espelhamento\" nela).")
            sock = s

            val dout = DataOutputStream(s.getOutputStream())
            val din = DataInputStream(s.getInputStream())
            dout.writeInt(Protocol.MAGIC_MIRROR_HELLO)
            dout.writeInt(pin)
            dout.writeInt(Protocol.MIRROR_VERSION)
            dout.flush()
            s.soTimeout = 5000
            if (din.readUnsignedByte() != 1) throw IOException("A TV recusou a conexão: PIN incorreto.")
            tvMaxLong = din.readInt()
            tvMaxFps = din.readInt()
            s.soTimeout = 0

            effMaxLong = min(preset.maxLong, max(tvMaxLong, 1280))
            effFps = min(preset.fps, max(tvMaxFps, 30))
            effBitrate = preset.bitrate
            // 30 fps precisa de menos taxa para a mesma qualidade
            if (effFps <= 30) effBitrate = (effBitrate * 0.7f).toInt()

            MirrorState.phase = "Iniciando captura…"
            startWriter(s)
            startReader(din)
            if (!startVideo()) throw IOException("O codificador de vídeo do celular não iniciou.")
            MirrorState.audio = startAudio()
            startTicker()
            MirrorState.phase = "Transmitindo"
        } catch (t: Throwable) {
            if (!stopping) fail(t.message ?: "Erro desconhecido")
        }
    }

    /** Acorda a tela de espelhamento da TV (via receptor) e conecta no TCP, tentando por até 12 s. */
    private fun connect(ip: String, pin: Int): Socket? {
        val end = SystemClock.uptimeMillis() + 12000
        var n = 0
        while (!stopping && SystemClock.uptimeMillis() < end) {
            if (n % 8 == 0) wakeTv(ip, pin)
            n++
            val s = Socket()
            try {
                s.tcpNoDelay = true
                s.sendBufferSize = 256 * 1024
                try {
                    s.trafficClass = 0x10 // baixo atraso
                } catch (e: Exception) {
                    // ignora
                }
                s.connect(InetSocketAddress(ip, Protocol.MIRROR_PORT), 1200)
                return s
            } catch (e: IOException) {
                try {
                    s.close()
                } catch (x: Exception) {
                    // ignora
                }
                try {
                    Thread.sleep(350)
                } catch (x: InterruptedException) {
                    return null
                }
            }
        }
        return null
    }

    private fun wakeTv(ip: String, pin: Int) {
        try {
            val s = DatagramSocket()
            try {
                val b = Protocol.encodeShort(Protocol.MAGIC_MIRROR_OPEN, pin)
                s.send(DatagramPacket(b, b.size, InetAddress.getByName(ip), Protocol.PORT))
            } finally {
                s.close()
            }
        } catch (e: Exception) {
            // sem rede por um instante
        }
    }

    // ----------------------------------------------------------------- vídeo

    private fun realSize(): IntArray {
        val dm = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val d = dm.getDisplay(Display.DEFAULT_DISPLAY)
        val m = DisplayMetrics()
        @Suppress("DEPRECATION")
        d.getRealMetrics(m)
        dpi = m.densityDpi
        return intArrayOf(m.widthPixels, m.heightPixels)
    }

    /** Reduz para o limite escolhido mantendo a proporção; múltiplos de 16 (o que os codificadores preferem). */
    private fun fit(w: Int, h: Int, maxLong: Int): IntArray {
        val k = min(1f, maxLong / max(w, h).toFloat())
        fun a16(v: Float): Int = max(16, ((v + 8f) / 16f).toInt() * 16)
        return intArrayOf(a16(w * k), a16(h * k))
    }

    private fun startVideo(): Boolean {
        val real = realSize()
        var ok = false
        var maxLong = effMaxLong
        var bitrate = effBitrate
        for (attempt in 0 until 3) {
            val sz = fit(real[0], real[1], maxLong)
            try {
                buildEncoder(sz[0], sz[1], bitrate)
                effMaxLong = maxLong
                effBitrate = bitrate
                ok = true
                break
            } catch (t: Throwable) {
                releaseCodec()
                maxLong = (maxLong * 0.75f).toInt()
                bitrate = (bitrate * 0.7f).toInt()
            }
        }
        if (!ok) return false

        val p = projection ?: return false
        vdisplay = p.createVirtualDisplay(
            "gamepadwifi-mirror", curW, curH, dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            codecSurface, null, main
        )
        MirrorState.width = curW
        MirrorState.height = curH
        startDrain()
        registerDisplayListener()
        return true
    }

    private fun buildEncoder(w: Int, h: Int, bitrate: Int) {
        var lastErr: Throwable? = null
        // (perfil High + CBR) -> (só CBR) -> (padrão do aparelho)
        val tries = listOf(Pair(true, true), Pair(false, true), Pair(false, false))
        for (t in tries) {
            var cd: MediaCodec? = null
            try {
                val f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h)
                f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                f.setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                f.setInteger(MediaFormat.KEY_FRAME_RATE, effFps)
                f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                if (t.second) {
                    f.setInteger(
                        MediaFormat.KEY_BITRATE_MODE,
                        MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
                    )
                }
                if (t.first) {
                    f.setInteger(
                        MediaFormat.KEY_PROFILE,
                        MediaCodecInfo.CodecProfileLevel.AVCProfileHigh
                    )
                }
                f.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000L)
                f.setInteger(MediaFormat.KEY_PRIORITY, 0) // tempo real
                if (Build.VERSION.SDK_INT >= 30) f.setInteger(MediaFormat.KEY_LATENCY, 1)
                if (Build.VERSION.SDK_INT >= 29) f.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
                try {
                    f.setFloat("max-fps-to-encoder", effFps.toFloat())
                } catch (e: Exception) {
                    // chave opcional
                }
                cd = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                cd.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                val surf = cd.createInputSurface()
                cd.start()
                codec = cd
                codecSurface = surf
                curW = w
                curH = h
                return
            } catch (e: Throwable) {
                lastErr = e
                try {
                    cd?.release()
                } catch (x: Exception) {
                    // ignora
                }
            }
        }
        throw lastErr ?: IOException("codificador indisponível")
    }

    private fun releaseCodec() {
        val c = codec
        codec = null
        if (c != null) {
            try {
                c.stop()
            } catch (e: Exception) {
                // ignora
            }
            try {
                c.release()
            } catch (e: Exception) {
                // ignora
            }
        }
    }

    private fun startDrain() {
        val cd = codec ?: return
        val my = ++epoch
        val w = curW
        val h = curH
        val th = Thread {
            val info = MediaCodec.BufferInfo()
            try {
                while (!stopping && my == epoch) {
                    val i = cd.dequeueOutputBuffer(info, 10_000)
                    if (i < 0) continue
                    val buf = cd.getOutputBuffer(i)
                    if (buf != null && info.size > 0) {
                        val data = ByteArray(info.size)
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        buf.get(data)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                            sendConfig(w, h, data)
                        } else {
                            val key = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                            submitVideo(key, info.presentationTimeUs, data)
                        }
                    }
                    cd.releaseOutputBuffer(i, false)
                }
            } catch (t: Throwable) {
                if (!stopping && my == epoch) fail("O codificador parou: ${t.message}")
            }
        }
        th.name = "mirror-drain"
        th.priority = Thread.MAX_PRIORITY
        drain = th
        th.start()
    }

    private fun sendConfig(w: Int, h: Int, csd: ByteArray) {
        val bb = ByteBuffer.allocate(8 + csd.size)
        bb.putInt(w).putInt(h).put(csd)
        waitKey = false
        queue.put(Pkt(Protocol.F_VCONFIG, 0L, bb.array()))
    }

    private fun submitVideo(key: Boolean, pts: Long, data: ByteArray) {
        if (!key) {
            if (waitKey) return // esperando o quadro completo depois de um descarte
            if (videoPending.get() > MAX_VIDEO_PENDING) {
                // rede/TV não está dando conta: joga fora e pede um quadro completo (sem acumular atraso)
                waitKey = true
                requestSync()
                return
            }
        } else {
            waitKey = false
        }
        videoPending.incrementAndGet()
        framesOut.incrementAndGet()
        queue.put(Pkt(if (key) Protocol.F_VKEY else Protocol.F_VDELTA, pts, data))
    }

    private fun requestSync() {
        try {
            val b = Bundle()
            b.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
            codec?.setParameters(b)
        } catch (e: Exception) {
            // ignora
        }
    }

    // ------------------------------------------------------- girar a tela

    private fun registerDisplayListener() {
        val dm = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val l = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) {}
            override fun onDisplayRemoved(displayId: Int) {}
            override fun onDisplayChanged(displayId: Int) {
                if (displayId == Display.DEFAULT_DISPLAY) onRotate()
            }
        }
        dispListener = l
        dm.registerDisplayListener(l, main)
    }

    /** O celular girou (retrato/paisagem): refaz o codificador no novo tamanho e avisa a TV. */
    private fun onRotate() {
        if (stopping) return
        val real = realSize()
        val sz = fit(real[0], real[1], effMaxLong)
        if (sz[0] == curW && sz[1] == curH) return
        try {
            epoch++
            drain?.join(300)
            releaseCodec()
            val old = codecSurface
            buildEncoder(sz[0], sz[1], effBitrate)
            vdisplay?.setSurface(codecSurface)
            vdisplay?.resize(curW, curH, dpi)
            try {
                old?.release()
            } catch (e: Exception) {
                // ignora
            }
            MirrorState.width = curW
            MirrorState.height = curH
            startDrain()
        } catch (t: Throwable) {
            fail("Falha ao girar a tela: ${t.message}")
        }
    }

    // ------------------------------------------------------------------ áudio

    private fun startAudio(): Boolean {
        if (!wantAudio || Build.VERSION.SDK_INT < 29) return false
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return false
        val p = projection ?: return false
        try {
            val cfg = AudioPlaybackCaptureConfiguration.Builder(p)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()
            val fmt = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build()
            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT
            )
            val rec = AudioRecord.Builder()
                .setAudioFormat(fmt)
                .setBufferSizeInBytes(max(minBuf, AUDIO_CHUNK * 8))
                .setAudioPlaybackCaptureConfig(cfg)
                .build()
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                return false
            }
            audioRec = rec

            val bb = ByteBuffer.allocate(8)
            bb.putInt(SAMPLE_RATE).putInt(2)
            queue.put(Pkt(Protocol.F_ACONFIG, 0L, bb.array()))

            rec.startRecording()
            val th = Thread {
                val buf = ByteArray(AUDIO_CHUNK)
                try {
                    while (!stopping) {
                        var got = 0
                        while (got < AUDIO_CHUNK && !stopping) {
                            val n = rec.read(buf, got, AUDIO_CHUNK - got, AudioRecord.READ_BLOCKING)
                            if (n <= 0) break
                            got += n
                        }
                        if (got < AUDIO_CHUNK) break
                        // se a fila está enorme a rede travou: não deixa o áudio acumular atraso
                        if (queue.size > 400) continue
                        queue.put(Pkt(Protocol.F_APCM, SystemClock.elapsedRealtimeNanos() / 1000L, buf.copyOf()))
                    }
                } catch (t: Throwable) {
                    // gravação encerrada
                }
            }
            th.name = "mirror-audio"
            th.priority = Thread.MAX_PRIORITY
            th.start()
            return true
        } catch (t: Throwable) {
            return false
        }
    }

    // ------------------------------------------------------------------- rede

    private fun startWriter(s: Socket) {
        val os = BufferedOutputStream(s.getOutputStream(), 1 shl 16)
        val th = Thread {
            val hdr = ByteBuffer.allocate(Protocol.FRAME_HEADER)
            try {
                while (!stopping) {
                    val p = queue.poll(250, TimeUnit.MILLISECONDS) ?: continue
                    hdr.clear()
                    hdr.put(p.type.toByte())
                    hdr.putLong(p.pts)
                    hdr.putInt(p.data.size)
                    os.write(hdr.array(), 0, Protocol.FRAME_HEADER)
                    os.write(p.data)
                    os.flush()
                    if (p.type == Protocol.F_VKEY || p.type == Protocol.F_VDELTA) videoPending.decrementAndGet()
                    bytesOut.addAndGet((p.data.size + Protocol.FRAME_HEADER).toLong())
                }
            } catch (t: Throwable) {
                if (!stopping) fail("A conexão com a TV caiu.")
            }
        }
        th.name = "mirror-writer"
        th.priority = Thread.MAX_PRIORITY
        th.start()
    }

    private fun startReader(din: DataInputStream) {
        val th = Thread {
            try {
                while (!stopping) {
                    when (din.readUnsignedByte()) {
                        Protocol.R_KEYREQ -> requestSync()
                        Protocol.R_PONG -> {
                            val ts = din.readLong()
                            MirrorState.rttMs = (SystemClock.elapsedRealtime() - ts).toInt().coerceAtLeast(0)
                        }
                    }
                }
            } catch (t: Throwable) {
                if (!stopping) fail("A TV encerrou o espelhamento.")
            }
        }
        th.name = "mirror-reader"
        th.start()
    }

    private fun startTicker() {
        val th = Thread {
            var lastBytes = 0L
            var lastFrames = 0
            try {
                while (!stopping) {
                    Thread.sleep(1000)
                    val b = bytesOut.get()
                    val f = framesOut.get()
                    MirrorState.kbps = ((b - lastBytes) * 8 / 1000).toInt()
                    MirrorState.fps = f - lastFrames
                    lastBytes = b
                    lastFrames = f
                    queue.put(Pkt(Protocol.F_PING, SystemClock.elapsedRealtime(), ByteArray(0)))
                }
            } catch (t: Throwable) {
                // encerrando
            }
        }
        th.name = "mirror-ticker"
        th.start()
    }

    // -------------------------------------------------------------- encerrar

    private fun fail(msg: String) {
        if (stopping) return
        MirrorState.error = msg
        MirrorState.phase = "Erro"
        main.post { stopSelf() }
    }

    override fun onDestroy() {
        stopping = true
        epoch++
        if (MirrorState.error == null) MirrorState.phase = "Parado"
        MirrorState.running = false
        MirrorState.fps = 0
        MirrorState.kbps = 0

        try {
            val dm = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            dispListener?.let { dm.unregisterDisplayListener(it) }
        } catch (e: Exception) {
            // ignora
        }
        try {
            audioRec?.stop()
        } catch (e: Exception) {
            // ignora
        }
        try {
            audioRec?.release()
        } catch (e: Exception) {
            // ignora
        }
        try {
            sock?.close()
        } catch (e: Exception) {
            // ignora
        }
        try {
            vdisplay?.release()
        } catch (e: Exception) {
            // ignora
        }
        releaseCodec()
        try {
            codecSurface?.release()
        } catch (e: Exception) {
            // ignora
        }
        try {
            projection?.stop()
        } catch (e: Exception) {
            // ignora
        }
        try {
            wake?.release()
        } catch (e: Exception) {
            // ignora
        }
        try {
            wifi?.release()
        } catch (e: Exception) {
            // ignora
        }
        super.onDestroy()
    }
}
