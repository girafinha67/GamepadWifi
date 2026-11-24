package com.gamepadwifi

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("gamepadwifi", MODE_PRIVATE)

        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(32), dp(24), dp(32), dp(24))
        }

        col.addView(TextView(this).apply {
            text = "GamePad Wi-Fi"
            textSize = 28f
        })
        col.addView(TextView(this).apply {
            text = "Use o celular (e um controle de PS4 por Bluetooth) como controle do TV Stick, via Wi-Fi."
            textSize = 15f
            setPadding(0, dp(4), 0, dp(20))
        })

        // --- Relatório do último erro (se o app fechou sozinho)
        val crash = java.io.File(filesDir, "crash.txt")
        if (crash.exists()) {
            col.addView(TextView(this).apply {
                text = "⚠️ O app fechou por um erro na última vez:\n" + crash.readText().take(1200)
                textSize = 11f
                setTextColor(Color.parseColor("#FFB86B"))
            })
            col.addView(Button(this).apply {
                text = "Apagar este aviso"
                setOnClickListener {
                    crash.delete()
                    recreate()
                }
            })
        }

        // --- Receptor
        col.addView(TextView(this).apply {
            text = "Este aparelho é o TV STICK"
            textSize = 18f
        })
        col.addView(Button(this).apply {
            text = "Modo receptor"
            setOnClickListener { startActivity(Intent(this@MainActivity, ReceiverActivity::class.java)) }
        })

        // --- Controle
        col.addView(TextView(this).apply {
            text = "Este aparelho é o CELULAR"
            textSize = 18f
            setPadding(0, dp(28), 0, 0)
        })

        val ipEdit = EditText(this).apply {
            hint = "IP do TV Stick (ex.: 192.168.0.25)"
            inputType = InputType.TYPE_CLASS_TEXT
            setText(prefs.getString("ctl_ip", ""))
            setSingleLine()
        }
        col.addView(ipEdit)

        val pinEdit = EditText(this).apply {
            hint = "PIN mostrado na TV"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(prefs.getString("ctl_pin", ""))
            setSingleLine()
        }
        col.addView(pinEdit)

        fun readIpPin(): Pair<String, Int>? {
            val ip = ipEdit.text.toString().trim()
            val pin = pinEdit.text.toString().trim().toIntOrNull()
            if (ip.isEmpty() || pin == null) {
                Toast.makeText(this, "Preencha o IP e o PIN que aparecem na TV.", Toast.LENGTH_LONG).show()
                return null
            }
            prefs.edit().putString("ctl_ip", ip).putString("ctl_pin", pin.toString()).apply()
            return Pair(ip, pin)
        }

        col.addView(Button(this).apply {
            text = "Abrir controle (virtual + físico)"
            setOnClickListener {
                val r = readIpPin() ?: return@setOnClickListener
                startActivity(
                    Intent(this@MainActivity, ControllerActivity::class.java)
                        .putExtra("ip", r.first)
                        .putExtra("pin", r.second)
                )
            }
        })

        // --- Segundo plano
        col.addView(TextView(this).apply {
            text = "Segundo plano / tela desligada"
            textSize = 18f
            setPadding(0, dp(28), 0, 0)
        })
        col.addView(TextView(this).apply {
            text = "O modo automático deixa o app vigiando: quando um controle conectar por Bluetooth, ele começa a enviar."
            textSize = 14f
        })

        val autoBtn = Button(this)
        fun refreshAuto() {
            autoBtn.text = if (prefs.getBoolean("auto", false))
                "Modo automático: LIGADO (toque para desligar)"
            else
                "Ligar modo automático"
        }
        autoBtn.setOnClickListener {
            if (prefs.getBoolean("auto", false)) {
                prefs.edit().putBoolean("auto", false).apply()
                BridgeService.stop(this)
            } else {
                val r = readIpPin() ?: return@setOnClickListener
                prefs.edit().putBoolean("auto", true).apply()
                BridgeService.start(this, r.first, r.second)
            }
            refreshAuto()
        }
        refreshAuto()
        col.addView(autoBtn)

        col.addView(Button(this).apply {
            text = "Botões do controle com tela desligada (Acessibilidade)"
            setOnClickListener {
                Toast.makeText(this@MainActivity, "Ative \"GamePad Wi-Fi\" na lista.", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        })
        col.addView(Button(this).apply {
            text = "Desativar economia de bateria do app"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        })

        setContentView(ScrollView(this).apply { addView(col) })
    }
}
