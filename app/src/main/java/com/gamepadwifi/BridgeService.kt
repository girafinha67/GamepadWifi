package com.gamepadwifi

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.hardware.input.InputManager
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.view.InputDevice

/**
 * Serviço em primeiro plano (celular): mantém o app vivo com a tela apagada, mantém o Wi-Fi ativo
 * e fica de olho em controles externos. Quando um controle conecta, a ponte passa a enviar.
 */
class BridgeService : Service() {

    companion object {
        private const val CHANNEL = "bridge"

        fun start(ctx: Context, ip: String, pin: Int) {
            val i = Intent(ctx, BridgeService::class.java)
            i.putExtra("ip", ip)
            i.putExtra("pin", pin)
            ctx.startForegroundService(i)
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, BridgeService::class.java))
        }
    }

    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    private lateinit var im: InputManager
    private val handler = Handler(Looper.getMainLooper())

    private val listener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) = refreshDevices()
        override fun onInputDeviceRemoved(deviceId: Int) = refreshDevices()
        override fun onInputDeviceChanged(deviceId: Int) = refreshDevices()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "GamePad Wi-Fi", NotificationManager.IMPORTANCE_LOW)
        )
        startForeground(1, buildNotification())

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "gamepadwifi:bridge")
        wake?.acquire()

        @Suppress("DEPRECATION")
        val w = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        @Suppress("DEPRECATION")
        wifi = w.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "gamepadwifi:wifi")
        wifi?.acquire()

        im = getSystemService(Context.INPUT_SERVICE) as InputManager
        im.registerInputDeviceListener(listener, handler)
        refreshDevices()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val prefs = getSharedPreferences("gamepadwifi", MODE_PRIVATE)
        val ip = intent?.getStringExtra("ip") ?: prefs.getString("ctl_ip", "") ?: ""
        val pin = if (intent != null && intent.hasExtra("pin")) intent.getIntExtra("pin", 0)
        else (prefs.getString("ctl_pin", "") ?: "").toIntOrNull() ?: 0
        if (ip.isNotEmpty() && pin != 0) {
            Bridge.start(ip, pin)
        }
        updateNotification()
        return START_STICKY
    }

    private fun refreshDevices() {
        var name: String? = null
        for (id in InputDevice.getDeviceIds()) {
            val d = InputDevice.getDevice(id) ?: continue
            if (d.isVirtual) continue
            val s = d.sources
            if ((s and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                (s and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
            ) {
                name = d.name
                break
            }
        }
        if (name != Bridge.physicalName) {
            Bridge.physicalName = name
            if (name == null) PhysicalInput.reset()
            Bridge.push()
            updateNotification()
        }
    }

    private fun buildNotification(): Notification {
        val name = Bridge.physicalName
        val text = if (name != null) "Controle conectado: $name" else "Aguardando um controle conectar…"
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Builder(this, CHANNEL)
            .setContentTitle("GamePad Wi-Fi ativo")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification() {
        getSystemService(NotificationManager::class.java).notify(1, buildNotification())
    }

    override fun onDestroy() {
        try {
            im.unregisterInputDeviceListener(listener)
        } catch (e: Exception) {
            // ignora
        }
        PhysicalInput.reset()
        Bridge.physicalName = null
        Bridge.stop()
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
