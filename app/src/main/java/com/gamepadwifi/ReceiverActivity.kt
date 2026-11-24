package com.gamepadwifi

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/** Tela do TV Stick: mostra IP/PIN e ativa o servidor de entrada via ADB local. */
class ReceiverActivity : Activity() {

    private lateinit var tvInfo: TextView
    private lateinit var tvStatus: TextView
    private lateinit var tvLog: TextView
    private lateinit var btnStart: Button

    private val prefs by lazy { getSharedPreferences("gamepadwifi", MODE_PRIVATE) }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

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

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(32), dp(24), dp(32), dp(24))
        }

        col.addView(TextView(this).apply {
            text = "Receptor (TV Stick)"
            textSize = 26f
        })

        col.addView(TextView(this).apply {
            textSize = 15f
            setPadding(0, dp(12), 0, dp(12))
            text = "1) Nas Opções do desenvolvedor do stick, ative \"Depuração USB\" e a depuração ADB por rede (porta 5555).\n" +
                "2) Toque em ATIVAR RECEPTOR. Na primeira vez aparece um aviso na TV: marque \"Sempre permitir\" e confirme.\n" +
                "3) No celular, abra o app em \"Modo controle\" e digite o IP e o PIN abaixo."
        })

        tvInfo = TextView(this).apply {
            textSize = 30f
            setPadding(0, dp(8), 0, dp(8))
        }
        col.addView(tvInfo)

        tvStatus = TextView(this).apply {
            textSize = 18f
            setPadding(0, dp(8), 0, dp(8))
        }
        col.addView(tvStatus)

        btnStart = Button(this).apply {
            text = "ATIVAR RECEPTOR"
            setOnClickListener { start() }
        }
        col.addView(btnStart)

        col.addView(Button(this).apply {
            text = "Verificar se está ativo"
            setOnClickListener { check() }
        })

        tvLog = TextView(this).apply {
            textSize = 13f
            setPadding(0, dp(16), 0, 0)
        }
        col.addView(tvLog)

        setContentView(ScrollView(this).apply { addView(col) })
        btnStart.requestFocus()
    }

    override fun onResume() {
        super.onResume()
        tvInfo.text = "IP: ${localIp()}     PIN: ${pin()}"
        check()
    }

    private fun log(msg: String) {
        runOnUiThread { tvLog.append(msg + "\n") }
    }

    private fun setStatus(msg: String) {
        runOnUiThread { tvStatus.text = msg }
    }

    private fun check() {
        setStatus("Verificando…")
        Thread {
            val ok = pingLocal()
            setStatus(
                if (ok) "✅ Receptor ativo. Já pode usar o controle no celular."
                else "⚪ Receptor desligado. Toque em ATIVAR RECEPTOR."
            )
        }.start()
    }

    @Suppress("DEPRECATION")
    private fun start() {
        val dm = android.util.DisplayMetrics()
        windowManager.defaultDisplay.getRealMetrics(dm)
        val sw = dm.widthPixels
        val sh = dm.heightPixels
        btnStart.isEnabled = false
        tvLog.text = ""
        setStatus("Ativando…")
        Thread {
            try {
                quitLocal()
                Thread.sleep(500)
                AdbLauncher.startServer(this, pin(), sw, sh) { m -> log(m) }
                // ponteiro do mouse (overlay) fica ativo junto com o receptor
                runOnUiThread {
                    try {
                        startForegroundService(android.content.Intent(this, CursorOverlayService::class.java))
                    } catch (e: Exception) {
                        log("Não consegui iniciar o ponteiro: ${e.message}")
                    }
                }
                Thread.sleep(1500)
                val ok = pingLocal()
                if (ok) {
                    setStatus("✅ Receptor ativo. Já pode usar o controle no celular.")
                } else {
                    setStatus("⚠️ O servidor não respondeu. Veja a mensagem abaixo.")
                    log("O servidor iniciou mas não respondeu. Tente novamente; se persistir, o seu stick pode não permitir esse método.")
                }
            } catch (t: Throwable) {
                setStatus("❌ Não consegui ativar.")
                log("Erro: ${t.javaClass.simpleName}: ${t.message}")
                log("Verifique se a depuração ADB por rede (porta 5555) está ligada nas Opções do desenvolvedor e tente de novo.")
            } finally {
                runOnUiThread { btnStart.isEnabled = true }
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
