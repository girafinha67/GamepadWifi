package com.gamepadwifi

import android.app.Activity
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import kotlin.math.min

/** Tela do TV Stick: mostra IP/PIN e ativa o servidor de entrada via ADB local. */
class ReceiverActivity : Activity() {

    private lateinit var ui: Ui
    private lateinit var tvIp: TextView
    private lateinit var tvPin: TextView
    private lateinit var tvStatus: TextView
    private lateinit var statusDot: View
    private lateinit var tvLog: TextView
    private lateinit var btnStart: LinearLayout

    private val prefs by lazy { getSharedPreferences("gamepadwifi", MODE_PRIVATE) }

    private fun pin(): Int {
        // chave própria (a antiga "pin" era número aqui e texto na tela do controle: isso derrubava o app ao abrir)
        var p = prefs.getInt("receiver_pin", 0)
        if (p == 0) {
            p = 1000 + java.util.Random().nextInt(9000)
            prefs.edit().putInt("receiver_pin", p).apply()
        }
        return p
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(28), ui.dp(28), ui.dp(28), ui.dp(32))
        }

        // cabeçalho
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(ui.iconChip(R.drawable.ic_tv, Theme.ACCENT, 52))
        val ht = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        ht.addView(ui.title("Receptor (TV Stick)", 26f))
        ht.addView(ui.muted("Recebe o controle, o mouse e o espelhamento do celular", 13f), ui.lp(Ui.WRAP, Ui.WRAP, t = 3))
        head.addView(ht, ui.lp(0, Ui.WRAP, l = 14, weight = 1f))
        col.addView(head)

        // IP e PIN grandes (leitura a distância)
        val info = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun box(label: String, big: TextView): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ui.shape(Theme.SURFACE, 22f, Theme.STROKE, 1f)
            setPadding(ui.dp(22), ui.dp(16), ui.dp(22), ui.dp(16))
            addView(ui.label(label))
            addView(big, ui.lp(Ui.WRAP, Ui.WRAP, t = 6))
        }
        tvIp = ui.text("", 30f, Theme.TEXT, Fonts.display)
        tvPin = ui.text("", 30f, Theme.ACCENT2, Fonts.display)
        info.addView(box("IP da TV", tvIp), ui.lp(0, Ui.WRAP, r = 12, weight = 1.5f))
        info.addView(box("PIN", tvPin), ui.lp(0, Ui.WRAP, weight = 1f))
        col.addView(info, ui.lp(Ui.MATCH, Ui.WRAP, t = 22))

        // estado
        val st = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.shape(Theme.BG2, 16f, Theme.STROKE, 1f)
            setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14))
        }
        statusDot = ui.dot(Theme.MUTED, 10)
        st.addView(statusDot, ui.lp(ui.dp(10), ui.dp(10), r = 10))
        tvStatus = ui.text("", 15f, Theme.TEXT, Fonts.displaySemi)
        st.addView(tvStatus)
        col.addView(st, ui.lp(Ui.MATCH, Ui.WRAP, t = 14))

        // ações
        btnStart = ui.button("ATIVAR RECEPTOR", R.drawable.ic_bolt) { start() }
        col.addView(btnStart, ui.lp(Ui.MATCH, Ui.WRAP, t = 14))
        col.addView(
            ui.button("Verificar se está ativo", R.drawable.ic_check, primary = false) { check() },
            ui.lp(Ui.MATCH, Ui.WRAP, t = 10)
        )
        col.addView(
            ui.button("Abrir tela de espelhamento", R.drawable.ic_cast, primary = false) {
                startActivity(Intent(this, MirrorReceiverActivity::class.java))
            },
            ui.lp(Ui.MATCH, Ui.WRAP, t = 10)
        )

        // passo a passo
        val steps = ui.card(16)
        steps.addView(ui.label("Como ativar"))
        steps.addView(
            ui.text(
                "1  Nas Opções do desenvolvedor da TV, ative \"Depuração USB\" e a depuração ADB por rede (porta 5555).\n\n" +
                    "2  Toque em ATIVAR RECEPTOR. Na primeira vez aparece um aviso na TV: marque \"Sempre permitir\" e confirme.\n\n" +
                    "3  No celular, digite o IP e o PIN acima. Para espelhar, toque em \"Iniciar espelhamento\": a tela abre sozinha aqui.",
                13f, Theme.TEXT, Fonts.body
            ),
            ui.lp(Ui.WRAP, Ui.WRAP, t = 10)
        )
        col.addView(steps, ui.lp(Ui.MATCH, Ui.WRAP, t = 18))

        tvLog = ui.text("", 11.5f, Theme.MUTED, Fonts.body)
        col.addView(tvLog, ui.lp(Ui.WRAP, Ui.WRAP, t = 14))

        val maxW = min(resources.displayMetrics.widthPixels, ui.dp(760))
        val holder = FrameLayout(this)
        holder.addView(col, FrameLayout.LayoutParams(maxW, Ui.WRAP, Gravity.CENTER_HORIZONTAL))
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(holder)
        }
        scroll.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Theme.BG2, Theme.BG)
        )
        setContentView(scroll)
        btnStart.requestFocus()
    }

    override fun onResume() {
        super.onResume()
        tvIp.text = localIp()
        tvPin.text = pin().toString()
        check()
    }

    private fun log(msg: String) {
        runOnUiThread { tvLog.append(msg + "\n") }
    }

    private fun setStatus(msg: String, color: Int) {
        runOnUiThread {
            tvStatus.text = msg
            (statusDot.background as? GradientDrawable)?.setColor(color)
        }
    }

    private fun check() {
        setStatus("Verificando…", Theme.MUTED)
        Thread {
            val ok = pingLocal()
            if (ok) setStatus("Receptor ativo. Já pode usar o celular.", Theme.OK)
            else setStatus("Receptor desligado. Toque em ATIVAR RECEPTOR.", Theme.WARN)
        }.start()
    }

    @Suppress("DEPRECATION")
    private fun start() {
        val dm = android.util.DisplayMetrics()
        windowManager.defaultDisplay.getRealMetrics(dm)
        val sw = dm.widthPixels
        val sh = dm.heightPixels
        btnStart.isEnabled = false
        btnStart.alpha = 0.5f
        tvLog.text = ""
        setStatus("Ativando…", Theme.WARN)
        Thread {
            try {
                quitLocal()
                Thread.sleep(500)
                AdbLauncher.startServer(this, pin(), sw, sh) { m -> log(m) }
                // ponteiro do mouse (overlay) fica ativo junto com o receptor
                runOnUiThread {
                    try {
                        startForegroundService(Intent(this, CursorOverlayService::class.java))
                    } catch (e: Exception) {
                        log("Não consegui iniciar o ponteiro: ${e.message}")
                    }
                }
                Thread.sleep(1500)
                val ok = pingLocal()
                if (ok) {
                    setStatus("Receptor ativo. Já pode usar o celular.", Theme.OK)
                } else {
                    setStatus("O servidor não respondeu. Veja a mensagem abaixo.", Theme.WARN)
                    log("O servidor iniciou mas não respondeu. Tente novamente; se persistir, o seu stick pode não permitir esse método.")
                }
            } catch (t: Throwable) {
                setStatus("Não consegui ativar.", Theme.DANGER)
                log("Erro: ${t.javaClass.simpleName}: ${t.message}")
                log("Verifique se a depuração ADB por rede (porta 5555) está ligada nas Opções do desenvolvedor e tente de novo.")
            } finally {
                runOnUiThread {
                    btnStart.isEnabled = true
                    btnStart.alpha = 1f
                }
            }
        }.start()
    }

    private fun pingLocal(): Boolean {
        return try {
            val s = DatagramSocket()
            try {
                s.soTimeout = 800
                val b = Protocol.encodeShort(Protocol.MAGIC_PING, pin())
                s.send(DatagramPacket(b, b.size, InetAddress.getByName("127.0.0.1"), Protocol.PORT))
                val r = ByteArray(16)
                s.receive(DatagramPacket(r, r.size))
                true
            } finally {
                s.close()
            }
        } catch (e: Exception) {
            false
        }
    }

    private fun quitLocal() {
        try {
            val s = DatagramSocket()
            try {
                val b = Protocol.encodeShort(Protocol.MAGIC_QUIT, pin())
                s.send(DatagramPacket(b, b.size, InetAddress.getByName("127.0.0.1"), Protocol.PORT))
            } finally {
                s.close()
            }
        } catch (e: Exception) {
            // ignora
        }
    }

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
}
