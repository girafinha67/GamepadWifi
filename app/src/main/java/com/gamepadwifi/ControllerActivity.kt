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
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast

/**
 * Tela do celular: controle virtual + captura do controle físico (analógicos, botões e touchpad).
 * O envio de rede fica no Bridge/BridgeService.
 */
class ControllerActivity : Activity() {

    private lateinit var pad: GamepadView
    private lateinit var statusView: TextView
    private lateinit var blackView: View
    private val handler = Handler(Looper.getMainLooper())

    private var blackout = false
    private var taps = 0
    private var lastTap = 0L

    private val refresh = object : Runnable {
        override fun run() {
            val ok = Bridge.connected()
            val pn = Bridge.physicalName
            var t = if (ok) "● Conectado a ${Bridge.ip}" else "○ Sem resposta de ${Bridge.ip} — receptor ativo no stick?"
            if (pn != null) t += "  •  🎮 $pn"
            if (Bridge.debug.isNotEmpty()) t += "  •  ${Bridge.debug}"
            statusView.text = t
            statusView.setTextColor(if (ok) Color.parseColor("#5BE3A0") else Color.parseColor("#FFB86B"))
            handler.postDelayed(this, 300)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ip = intent.getStringExtra("ip") ?: ""
        val pin = intent.getIntExtra("pin", 0)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 28) {
            val lp = window.attributes
            lp.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = lp
        }

        pad = GamepadView(this)
        pad.isFocusable = true
        pad.isFocusableInTouchMode = true
        pad.onChange = { s -> Bridge.setVirtual(s) }
        // touchpad / mouse do controle físico (só chega com captura de ponteiro)
        pad.setOnCapturedPointerListener { _, ev -> PhysicalInput.handleCaptured(ev) }

        statusView = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#FFB86B"))
            text = "Conectando…"
            gravity = Gravity.CENTER
        }

        val moon = TextView(this).apply {
            text = "🌙 Tela apagada"
            textSize = 12f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#2A2F3A"))
            val p = (8 * resources.displayMetrics.density).toInt()
            setPadding(p * 2, p, p * 2, p)
            setOnClickListener { enterBlackout() }
        }

        blackView = View(this).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
            setOnTouchListener { _, e ->
                if (e.action == MotionEvent.ACTION_DOWN) {
                    val now = SystemClock.uptimeMillis()
                    taps = if (now - lastTap < 600) taps + 1 else 1
                    lastTap = now
                    if (taps >= 3) exitBlackout()
                }
                true
            }
        }

        val root = FrameLayout(this)
        root.addView(pad, FrameLayout.LayoutParams(-1, -1))
        root.addView(
            statusView,
            FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = 4 }
        )
        root.addView(
            moon,
            FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = 12 }
        )
        root.addView(blackView, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        hideBars()

        Bridge.virtualOpen = true
        BridgeService.start(this, ip, pin)
        handler.post(refresh)
    }

    // ------------------------------------------------ controle físico (1º plano)

    override fun dispatchKeyEvent(ev: KeyEvent): Boolean {
        if (PhysicalInput.handleKey(ev)) return true
        return super.dispatchKeyEvent(ev)
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (PhysicalInput.handleMotion(ev)) return true
        return super.dispatchGenericMotionEvent(ev)
    }

    // ------------------------------------------------------------ tela apagada

    private fun enterBlackout() {
        blackout = true
        taps = 0
        blackView.visibility = View.VISIBLE
        val lp = window.attributes
        lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_OFF
        window.attributes = lp
        Toast.makeText(this, "Toque 3 vezes na tela para sair", Toast.LENGTH_LONG).show()
    }

    private fun exitBlackout() {
        blackout = false
        blackView.visibility = View.GONE
        val lp = window.attributes
        lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        window.attributes = lp
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (blackout) exitBlackout() else super.onBackPressed()
    }

    // ------------------------------------------------------------------- janela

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
        if (hasFocus) {
            hideBars()
            pad.requestFocus()
            pad.requestPointerCapture()
        }
    }

    override fun onPause() {
        try {
            pad.releasePointerCapture()
        } catch (e: Exception) {
            // ignora
        }
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacks(refresh)
        Bridge.virtualOpen = false
        Bridge.setVirtual(PadState())
        // se o modo automático estiver desligado, encerra o serviço junto com a tela
        val auto = getSharedPreferences("gamepadwifi", MODE_PRIVATE).getBoolean("auto", false)
        if (!auto) BridgeService.stop(this)
        super.onDestroy()
    }
}
