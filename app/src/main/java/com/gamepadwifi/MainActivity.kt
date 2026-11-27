package com.gamepadwifi

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.math.min

class MainActivity : Activity() {

    private companion object {
        const val REQ_CAPTURE = 41
        const val REQ_AUDIO = 42
    }

    private lateinit var ui: Ui
    private lateinit var prefs: android.content.SharedPreferences
    private lateinit var ipEdit: EditText
    private lateinit var pinEdit: EditText
    private lateinit var audioToggle: ToggleView
    private lateinit var startBtn: LinearLayout
    private lateinit var stopBtn: LinearLayout
    private lateinit var statusBox: LinearLayout
    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var statsText: TextView
    private val handler = Handler(Looper.getMainLooper())

    private var qualityIdx = MirrorPresets.DEFAULT

    private val refresh = object : Runnable {
        override fun run() {
            refreshMirror()
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        prefs = getSharedPreferences("gamepadwifi", MODE_PRIVATE)
        qualityIdx = prefs.getInt("mirror_q", MirrorPresets.DEFAULT).coerceIn(0, MirrorPresets.ALL.size - 1)

        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(18), ui.dp(22), ui.dp(18), ui.dp(30))
        }

        col.addView(buildHeader())
        buildCrashBanner()?.let { col.addView(it, ui.lp(Ui.MATCH, Ui.WRAP, t = 16)) }
        col.addView(buildConnection(), ui.lp(Ui.MATCH, Ui.WRAP, t = 18))
        col.addView(buildMirror(), ui.lp(Ui.MATCH, Ui.WRAP, t = 14))
        col.addView(buildController(), ui.lp(Ui.MATCH, Ui.WRAP, t = 14))
        col.addView(buildBackground(), ui.lp(Ui.MATCH, Ui.WRAP, t = 14))
        col.addView(buildTv(), ui.lp(Ui.MATCH, Ui.WRAP, t = 14))

        // largura máxima confortável (tablets/TV) e fundo com brilho suave no topo
        val maxW = min(resources.displayMetrics.widthPixels, ui.dp(560))
        val holder = FrameLayout(this)
        holder.addView(col, FrameLayout.LayoutParams(maxW, Ui.WRAP, Gravity.CENTER_HORIZONTAL))
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(holder)
        }

        val glow = View(this).apply {
            background = GradientDrawable().apply {
                gradientType = GradientDrawable.RADIAL_GRADIENT
                gradientRadius = ui.dpf(260f)
                setGradientCenter(0.5f, 0.5f)
                colors = intArrayOf(Theme.alpha(Theme.ACCENT, 0x44), Theme.alpha(Theme.ACCENT, 0x00))
            }
        }
        val root = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Theme.BG2, Theme.BG)
            )
        }
        root.addView(
            glow,
            FrameLayout.LayoutParams(ui.dp(520), ui.dp(520), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = -ui.dp(300)
            }
        )
        root.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        handler.post(refresh)
    }

    override fun onPause() {
        handler.removeCallbacks(refresh)
        super.onPause()
    }

    // ---------------------------------------------------------------- blocos

    private fun buildHeader(): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val logo = FrameLayout(this).apply {
            background = ui.gradient(Theme.ACCENT, Theme.ACCENT2, 16f)
            addView(
                ui.icon(R.drawable.ic_gamepad, 28, Theme.ON_ACCENT),
                FrameLayout.LayoutParams(ui.dp(28), ui.dp(28), Gravity.CENTER)
            )
        }
        row.addView(logo, ui.lp(ui.dp(50), ui.dp(50)))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(ui.title("GamePad Wi-Fi", 26f))
        col.addView(ui.muted("Controle e espelhamento de tela, sem fio", 12.5f), ui.lp(Ui.WRAP, Ui.WRAP, t = 3))
        row.addView(col, ui.lp(0, Ui.WRAP, l = 14, weight = 1f))
        return row
    }

    private fun buildCrashBanner(): LinearLayout? {
        val crash = java.io.File(filesDir, "crash.txt")
        if (!crash.exists()) return null
        val c = ui.card(14).apply {
            background = ui.shape(Theme.alpha(Theme.WARN, 0x1F), 18f, Theme.alpha(Theme.WARN, 0x88), 1f)
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(ui.icon(R.drawable.ic_warning, 18, Theme.WARN), ui.lp(ui.dp(18), ui.dp(18), r = 8))
        head.addView(ui.text("O app fechou por um erro na última vez", 13f, Theme.WARN, Fonts.displaySemi))
        c.addView(head)
        c.addView(
            ui.text(crash.readText().take(900), 10.5f, Theme.MUTED, Fonts.body),
            ui.lp(Ui.WRAP, Ui.WRAP, t = 8, b = 10)
        )
        c.addView(ui.button("Apagar este aviso", null, primary = false) {
            crash.delete()
            recreate()
        })
        return c
    }

    private fun buildConnection(): LinearLayout {
        val c = ui.card()
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(ui.iconChip(R.drawable.ic_wifi, Theme.ACCENT, 40))
        val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        t.addView(ui.text("Conexão com a TV", 16f, Theme.TEXT, Fonts.displaySemi))
        t.addView(ui.muted("IP e PIN aparecem na tela da TV", 12f), ui.lp(Ui.WRAP, Ui.WRAP, t = 2))
        head.addView(t, ui.lp(0, Ui.WRAP, l = 12, weight = 1f))
        c.addView(head)

        val fields = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        ipEdit = ui.field("IP (192.168.0.25)", prefs.getString("ctl_ip", "") ?: "", false)
        pinEdit = ui.field("PIN", prefs.getString("ctl_pin", "") ?: "", true)
        fields.addView(ipEdit, ui.lp(0, Ui.WRAP, r = 10, weight = 1.6f))
        fields.addView(pinEdit, ui.lp(0, Ui.WRAP, weight = 1f))
        c.addView(fields, ui.lp(Ui.MATCH, Ui.WRAP, t = 16))
        return c
    }

    private fun buildMirror(): LinearLayout {
        val c = ui.card(highlight = true)

        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(ui.iconChip(R.drawable.ic_cast, Theme.ACCENT2, 44))
        val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val tr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tr.addView(ui.text("Espelhar tela na TV", 17f, Theme.TEXT, Fonts.display))
        tr.addView(ui.badge("NOVO"), ui.lp(Ui.WRAP, Ui.WRAP, l = 8))
        t.addView(tr)
        t.addView(ui.muted("Imagem e som do celular na TV, direto pelo Wi-Fi", 12f), ui.lp(Ui.WRAP, Ui.WRAP, t = 3))
        head.addView(t, ui.lp(0, Ui.WRAP, l = 12, weight = 1f))
        c.addView(head)

        c.addView(ui.label("Qualidade"), ui.lp(Ui.WRAP, Ui.WRAP, t = 18, b = 8))
        val labels = MirrorPresets.ALL.map { it.name }
        val subs = MirrorPresets.ALL.map { it.sub }
        c.addView(Segmented(ui, labels, subs, qualityIdx) { i ->
            qualityIdx = i
            prefs.edit().putInt("mirror_q", i).apply()
        })

        audioToggle = ToggleView(this).apply {
            setChecked(prefs.getBoolean("mirror_audio", true), false)
            onToggle = { prefs.edit().putBoolean("mirror_audio", it).apply() }
        }
        val audioRow = ui.row(
            R.drawable.ic_volume, Theme.OK, "Som do celular na TV",
            if (Build.VERSION.SDK_INT >= 29) "Envia o áudio interno sem atraso" else "Precisa do Android 10 ou mais novo",
            audioToggle
        )
        audioRow.isClickable = true
        audioRow.isFocusable = true
        audioRow.setOnClickListener { audioToggle.performClick() }
        c.addView(audioRow, ui.lp(Ui.MATCH, Ui.WRAP, t = 12))

        // estado ao vivo
        statusBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ui.shape(Theme.BG2, 14f, Theme.STROKE, 1f)
            setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
            visibility = View.GONE
        }
        val sr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusDot = ui.dot(Theme.OK, 9)
        sr.addView(statusDot, ui.lp(ui.dp(9), ui.dp(9), r = 9))
        statusText = ui.text("", 13.5f, Theme.TEXT, Fonts.displaySemi)
        sr.addView(statusText)
        statusBox.addView(sr)
        statsText = ui.muted("", 11.5f)
        statusBox.addView(statsText, ui.lp(Ui.WRAP, Ui.WRAP, t = 6))
        c.addView(statusBox, ui.lp(Ui.MATCH, Ui.WRAP, t = 12))

        startBtn = ui.button("Iniciar espelhamento", R.drawable.ic_cast) { startMirror() }
        stopBtn = ui.button("Parar espelhamento", R.drawable.ic_stop, primary = false, danger = true) {
            MirrorService.stop(this)
        }
        stopBtn.visibility = View.GONE
        c.addView(startBtn, ui.lp(Ui.MATCH, Ui.WRAP, t = 14))
        c.addView(stopBtn, ui.lp(Ui.MATCH, Ui.WRAP, t = 14))

        c.addView(
            ui.muted(
                "A tela de espelhamento abre sozinha na TV se o receptor estiver ativo. Apps com proteção (Netflix, bancos) aparecem pretos.",
                11f
            ),
            ui.lp(Ui.WRAP, Ui.WRAP, t = 12)
        )
        return c
    }

    private fun buildController(): LinearLayout {
        val c = ui.card(14)
        c.addView(
            ui.row(
                R.drawable.ic_gamepad, Theme.ACCENT, "Abrir controle",
                "Virtual na tela + controle de PS4 por Bluetooth", null
            ) {
                val r = readIpPin()
                if (r != null) {
                    startActivity(
                        Intent(this, ControllerActivity::class.java)
                            .putExtra("ip", r.first)
                            .putExtra("pin", r.second)
                    )
                }
            }
        )
        return c
    }

    private fun buildBackground(): LinearLayout {
        val c = ui.card(14)
        c.addView(ui.label("Segundo plano"), ui.lp(Ui.WRAP, Ui.WRAP, l = 4, t = 4, b = 10))

        val autoToggle = ToggleView(this)
        autoToggle.setChecked(prefs.getBoolean("auto", false), false)
        autoToggle.onToggle = { on ->
            if (on) {
                val r = readIpPin()
                if (r == null) {
                    autoToggle.setChecked(false, true)
                } else {
                    prefs.edit().putBoolean("auto", true).apply()
                    BridgeService.start(this@MainActivity, r.first, r.second)
                }
            } else {
                prefs.edit().putBoolean("auto", false).apply()
                BridgeService.stop(this@MainActivity)
            }
        }
        val autoRow = ui.row(
            R.drawable.ic_bolt, Theme.WARN, "Modo automático",
            "Começa a enviar quando um controle conectar", autoToggle
        )
        autoRow.isClickable = true
        autoRow.isFocusable = true
        autoRow.setOnClickListener { autoToggle.performClick() }
        c.addView(autoRow)

        c.addView(
            ui.row(
                R.drawable.ic_access, Theme.ACCENT2, "Botões com tela desligada",
                "Ative \"GamePad Wi-Fi\" em Acessibilidade", null
            ) {
                Toast.makeText(this, "Ative \"GamePad Wi-Fi\" na lista.", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            },
            ui.lp(Ui.MATCH, Ui.WRAP, t = 8)
        )
        c.addView(
            ui.row(
                R.drawable.ic_battery, Theme.OK, "Economia de bateria",
                "Desative para o app não ser encerrado", null
            ) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            },
            ui.lp(Ui.MATCH, Ui.WRAP, t = 8)
        )
        return c
    }

    private fun buildTv(): LinearLayout {
        val c = ui.card(14)
        c.addView(ui.label("Este aparelho é a TV"), ui.lp(Ui.WRAP, Ui.WRAP, l = 4, t = 4, b = 10))
        c.addView(
            ui.row(R.drawable.ic_tv, Theme.ACCENT, "Modo receptor", "Ativa controle e mouse na TV", null) {
                startActivity(Intent(this, ReceiverActivity::class.java))
            }
        )
        c.addView(
            ui.row(R.drawable.ic_cast, Theme.ACCENT2, "Tela de espelhamento", "Abre a tela que recebe o celular", null) {
                startActivity(Intent(this, MirrorReceiverActivity::class.java))
            },
            ui.lp(Ui.MATCH, Ui.WRAP, t = 8)
        )
        return c
    }

    // ------------------------------------------------------------ espelhamento

    private fun readIpPin(): Pair<String, Int>? {
        val ip = ipEdit.text.toString().trim()
        val pin = pinEdit.text.toString().trim().toIntOrNull()
        if (ip.isEmpty() || pin == null) {
            Toast.makeText(this, "Preencha o IP e o PIN que aparecem na TV.", Toast.LENGTH_LONG).show()
            return null
        }
        prefs.edit().putString("ctl_ip", ip).putString("ctl_pin", pin.toString()).apply()
        return Pair(ip, pin)
    }

    private fun startMirror() {
        if (readIpPin() == null) return
        if (audioToggle.isOn() && Build.VERSION.SDK_INT >= 29 &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_AUDIO)
            return
        }
        askCapture()
    }

    private fun askCapture() {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        @Suppress("DEPRECATION")
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE)
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_AUDIO) {
            if (grantResults.isEmpty() || grantResults[0] != PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "Sem a permissão de áudio, o espelhamento vai só com imagem.", Toast.LENGTH_LONG).show()
            }
            askCapture()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_CAPTURE) return
        if (resultCode != RESULT_OK || data == null) {
            Toast.makeText(this, "Captura de tela não autorizada.", Toast.LENGTH_SHORT).show()
            return
        }
        val r = readIpPin() ?: return
        val audio = audioToggle.isOn() &&
            (Build.VERSION.SDK_INT < 29 || checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
        MirrorState.reset()
        MirrorState.running = true
        MirrorState.phase = "Preparando…"
        MirrorService.start(this, resultCode, data, r.first, r.second, qualityIdx, audio)
        refreshMirror()
    }

    private fun refreshMirror() {
        if (!::statusBox.isInitialized) return
        val running = MirrorState.running
        val err = MirrorState.error
        startBtn.visibility = if (running) View.GONE else View.VISIBLE
        stopBtn.visibility = if (running) View.VISIBLE else View.GONE

        if (running) {
            statusBox.visibility = View.VISIBLE
            val live = MirrorState.phase == "Transmitindo"
            setDot(if (live) Theme.OK else Theme.WARN)
            statusText.text = if (live) "Transmitindo para a TV" else MirrorState.phase
            if (live) {
                val rtt = if (MirrorState.rttMs >= 0) "  •  rede ${MirrorState.rttMs} ms" else ""
                val snd = if (MirrorState.audio) "  •  com som" else "  •  sem som"
                statsText.text = "${MirrorState.width}×${MirrorState.height}  •  ${MirrorState.fps} fps  •  " +
                    "${"%.1f".format(MirrorState.kbps / 1000f)} Mbps$rtt$snd"
                statsText.visibility = View.VISIBLE
            } else {
                statsText.visibility = View.GONE
            }
        } else if (err != null) {
            statusBox.visibility = View.VISIBLE
            setDot(Theme.DANGER)
            statusText.text = "Espelhamento parou"
            statsText.text = err
            statsText.visibility = View.VISIBLE
        } else {
            statusBox.visibility = View.GONE
        }
    }

    private fun setDot(color: Int) {
        (statusDot.background as? GradientDrawable)?.setColor(color)
        statusText.setTextColor(if (color == Theme.DANGER) Theme.DANGER else Theme.TEXT)
        statsText.setTextColor(if (color == Theme.DANGER) Color.parseColor("#FFB3C0") else Theme.MUTED)
    }
}
