package com.gamepadwifi

import android.app.Application
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/** Guarda o motivo de qualquer fechamento inesperado; aparece no topo da tela inicial. */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Fonts.init(this)
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val sw = StringWriter()
                e.printStackTrace(PrintWriter(sw))
                File(filesDir, "crash.txt").writeText("Thread ${t.name}\n$sw")
            } catch (x: Throwable) {
                // não pode falhar dentro do tratador
            }
            old?.uncaughtException(t, e)
        }
    }
}
