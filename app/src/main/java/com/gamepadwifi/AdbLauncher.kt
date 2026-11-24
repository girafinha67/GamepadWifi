package com.gamepadwifi

import android.content.Context
import dadb.AdbKeyPair
import dadb.Dadb
import java.io.File

/**
 * Roda no TV Stick: conecta no ADB do próprio aparelho (127.0.0.1:5555) e inicia o
 * InputServer em segundo plano com permissão de shell.
 */
object AdbLauncher {

    const val ADB_PORT = 5555

    fun startServer(ctx: Context, pin: Int, width: Int, height: Int, log: (String) -> Unit) {
        val priv = File(ctx.filesDir, "adbkey")
        val pub = File(ctx.filesDir, "adbkey.pub")
        if (!priv.exists() || !pub.exists()) {
            log("Gerando chave de ADB...")
            AdbKeyPair.generate(priv, pub)
        }
        val keys = AdbKeyPair.read(priv, pub)

        log("Conectando ao ADB local (porta $ADB_PORT). Se aparecer um aviso na TV, marque \"Sempre permitir\" e confirme.")
        val dadb = Dadb.create("127.0.0.1", ADB_PORT, keys)
        try {
            // permite desenhar o ponteiro do mouse por cima dos outros apps
            val perm = dadb.shell("appops set ${ctx.packageName} SYSTEM_ALERT_WINDOW allow")
            log("Permissão do ponteiro (código ${perm.exitCode}).")

            val apk = ctx.applicationInfo.sourceDir
            val cmd = "CLASSPATH=$apk nohup app_process / com.gamepadwifi.InputServer $pin $width $height " +
                "> /data/local/tmp/gamepadwifi.log 2>&1 < /dev/null &"
            val r = dadb.shell(cmd)
            log("Servidor iniciado (código ${r.exitCode}).")
        } finally {
            try {
                dadb.close()
            } catch (e: Exception) {
                // ignora
            }
        }
    }
}
