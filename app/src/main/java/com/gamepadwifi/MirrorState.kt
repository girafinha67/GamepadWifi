package com.gamepadwifi

/** Qualidade do espelhamento. Valores máximos; o app reduz sozinho se a TV ou o celular não aguentarem. */
class MirrorPreset(val name: String, val sub: String, val maxLong: Int, val fps: Int, val bitrate: Int)

object MirrorPresets {
    val ALL = listOf(
        MirrorPreset("Equilibrado", "720p • 8 Mbps", 1280, 60, 8_000_000),
        MirrorPreset("Alta", "1080p • 18 Mbps", 1920, 60, 18_000_000),
        MirrorPreset("Máxima", "até 1440p • 32 Mbps", 2560, 60, 32_000_000)
    )
    const val DEFAULT = 1
}

/** Estado do espelhamento lido pela tela inicial (atualizado pelo MirrorService). */
object MirrorState {
    @Volatile var running = false
    @Volatile var phase = ""
    @Volatile var error: String? = null
    @Volatile var width = 0
    @Volatile var height = 0
    @Volatile var fps = 0
    @Volatile var kbps = 0
    @Volatile var rttMs = -1
    @Volatile var audio = false

    fun reset() {
        error = null
        phase = ""
        width = 0; height = 0; fps = 0; kbps = 0; rttMs = -1
        audio = false
    }
}
