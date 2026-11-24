package com.gamepadwifi

import android.app.Activity
import android.content.Intent
import android.os.Bundle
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

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(32), dp(24), dp(32), dp(24))
        }

        col.addView(TextView(this).apply {
            text = "GamePad Wi-Fi"
            textSize = 28f
        })
        col.addView(TextView(this).apply {
            text = "Use o celular como controle estilo PS4 para o TV Stick, via Wi-Fi."
            textSize = 15f
            setPadding(0, dp(4), 0, dp(20))
        })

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
            setText(prefs.getString("ip", ""))
            setSingleLine()
        }
        col.addView(ipEdit)

        val pinEdit = EditText(this).apply {
            hint = "PIN mostrado na TV"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(prefs.getString("pin", ""))
            setSingleLine()
        }
        col.addView(pinEdit)

        col.addView(Button(this).apply {
            text = "Abrir controle"
            setOnClickListener {
                val ip = ipEdit.text.toString().trim()
                val pin = pinEdit.text.toString().trim().toIntOrNull()
                if (ip.isEmpty() || pin == null) {
                    Toast.makeText(this@MainActivity, "Preencha o IP e o PIN que aparecem na TV.", Toast.LENGTH_LONG).show()
                } else {
                    prefs.edit().putString("ip", ip).putString("pin", pin.toString()).apply()
                    startActivity(
                        Intent(this@MainActivity, ControllerActivity::class.java)
                            .putExtra("ip", ip)
                            .putExtra("pin", pin)
                    )
                }
            }
        })

        setContentView(ScrollView(this).apply { addView(col) })
    }
}
