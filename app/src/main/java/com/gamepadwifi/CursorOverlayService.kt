package com.gamepadwifi

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import java.net.DatagramPacket
import java.net.DatagramSocket

/**
 * Roda no TV STICK: desenha o ponteiro do mouse por cima de tudo, na posição que o
 * InputServer informa (UDP local). Precisa da permissão "Exibir sobre outros apps",
 * concedida automaticamente pelo ADB ao ativar o receptor.
 */
class CursorOverlayService : Service() {

    private lateinit var wm: WindowManager
    private var cursor: CursorView? = null
    private var params: WindowManager.LayoutParams? = null
    private val ui = Handler(Looper.getMainLooper())

    @Volatile private var socket: DatagramSocket? = null
    @Volatile private var stopped = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel("cursor", "Cursor do controle", NotificationManager.IMPORTANCE_LOW)
        )
        startForeground(
            2,
            Notification.Builder(this, "cursor")
                .setContentTitle("Cursor do controle ativo")
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .build()
        )

        setupView()
        startListener()
    }

    private fun setupView() {
        val size = (40 * resources.displayMetrics.density).toInt()
        val v = CursorView(this)
        v.visibility = View.GONE
        val lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        try {
            wm.addView(v, lp)
            cursor = v
            params = lp
        } catch (e: Exception) {
            // sem permissão de sobreposição: o mouse funciona, mas sem desenho do ponteiro
        }
    }

    private fun startListener() {
        Thread {
            try {
                val s = DatagramSocket(null)
                s.reuseAddress = true
                s.bind(java.net.InetSocketAddress(Protocol.CURSOR_PORT))
                socket = s
                val buf = ByteArray(64)
                val p = DatagramPacket(buf, buf.size)
                while (!stopped) {
                    p.length = buf.size
                    s.receive(p)
                    val parts = String(p.data, 0, p.length).trim().split(" ")
                    if (parts.size >= 3) {
                        val x = parts[0].toIntOrNull() ?: continue
                        val y = parts[1].toIntOrNull() ?: continue
                        val vis = parts[2] == "1"
                        ui.post { update(x, y, vis) }
                    }
                }
            } catch (e: Exception) {
                // socket fechado ao encerrar
            }
        }.start()
    }

    private fun update(x: Int, y: Int, visible: Boolean) {
        val v = cursor ?: return
        val lp = params ?: return
        lp.x = x
        lp.y = y
        try {
            wm.updateViewLayout(v, lp)
        } catch (e: Exception) {
            // ignora
        }
        v.visibility = if (visible) View.VISIBLE else View.GONE
    }

    override fun onDestroy() {
        stopped = true
        try {
            socket?.close()
        } catch (e: Exception) {
            // ignora
        }
        try {
            cursor?.let { wm.removeView(it) }
        } catch (e: Exception) {
            // ignora
        }
        super.onDestroy()
    }

    /** Seta branca com borda preta; a ponta fica no canto superior esquerdo da view. */
    private class CursorView(ctx: Context) : View(ctx) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            style = Paint.Style.FILL
        }
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF000000.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        private val path = Path()

        override fun onDraw(c: Canvas) {
            val s = width / 40f
            path.reset()
            path.moveTo(2f * s, 2f * s)
            path.lineTo(2f * s, 30f * s)
            path.lineTo(10f * s, 23f * s)
            path.lineTo(16f * s, 36f * s)
            path.lineTo(22f * s, 33f * s)
            path.lineTo(16f * s, 21f * s)
            path.lineTo(27f * s, 21f * s)
            path.close()
            c.drawPath(path, fill)
            c.drawPath(path, edge)
        }
    }
}
