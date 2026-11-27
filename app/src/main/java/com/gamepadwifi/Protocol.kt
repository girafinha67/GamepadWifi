package com.gamepadwifi

import java.nio.ByteBuffer

/** Estado completo do controle. Sticks vão de -127 a 127, gatilhos de 0 a 255. */
data class PadState(
    val buttons: Int = 0,
    val lx: Int = 0,
    val ly: Int = 0,
    val rx: Int = 0,
    val ry: Int = 0,
    val l2: Int = 0,
    val r2: Int = 0
)

object Protocol {
    const val PORT = 9876
    const val CURSOR_PORT = 9877 // servidor -> overlay do cursor (dentro do stick)

    const val MAGIC_STATE = 0x47504144 // "GPAD"
    const val MAGIC_PING = 0x50494E47  // "PING"
    const val MAGIC_PONG = 0x504F4E47  // "PONG"
    const val MAGIC_QUIT = 0x51554954  // "QUIT"

    // ---- Espelhamento de tela (celular -> TV) ----
    const val MIRROR_PORT = 9878                   // TCP, aberto pela tela de espelhamento da TV
    const val MAGIC_MIRROR_OPEN = 0x4D495252       // "MIRR": UDP 9876 -> InputServer abre a tela na TV
    const val MAGIC_MIRROR_HELLO = 0x4D484C4F      // "MHLO": primeira mensagem do celular no TCP
    const val MIRROR_VERSION = 1
    const val FRAME_HEADER = 13                    // tipo(1) + pts(8) + tamanho(4)

    // pacotes celular -> TV
    const val F_VCONFIG = 1   // largura(4) altura(4) + SPS/PPS do H.264
    const val F_VKEY = 2      // quadro de vídeo completo (IDR)
    const val F_VDELTA = 3    // quadro de vídeo normal
    const val F_ACONFIG = 4   // taxa(4) canais(4)
    const val F_APCM = 5      // áudio PCM 16 bits, sem compressão (zero atraso de codec)
    const val F_PING = 6      // pts = relógio do celular (ms)

    // mensagens TV -> celular
    const val R_KEYREQ = 1    // peça um quadro completo (perda/atraso)
    const val R_PONG = 2      // devolve o relógio do PING (8 bytes)

    // Bits dos botões (layout PS4 -> posições equivalentes do controle Xbox)
    const val CROSS = 1 shl 0     // X  -> A
    const val CIRCLE = 1 shl 1    // O  -> B
    const val SQUARE = 1 shl 2    // [] -> X
    const val TRIANGLE = 1 shl 3  // /\ -> Y
    const val L1 = 1 shl 4
    const val R1 = 1 shl 5
    const val L2 = 1 shl 6
    const val R2 = 1 shl 7
    const val L3 = 1 shl 8
    const val R3 = 1 shl 9
    const val SHARE = 1 shl 10    // -> View/Select
    const val OPTIONS = 1 shl 11  // -> Menu/Start
    const val PS = 1 shl 12       // -> Guide/Mode
    const val UP = 1 shl 13
    const val DOWN = 1 shl 14
    const val LEFT = 1 shl 15
    const val RIGHT = 1 shl 16
    const val CLICK = 1 shl 17    // clique do mouse (touchpad)

    // magic, pin, seq, buttons (4x4) + 6 bytes de eixos + 2 shorts do ponteiro
    const val STATE_SIZE = 26
    const val SHORT_SIZE = 8

    /** dx/dy: movimento do touchpad desde o último envio, em milésimos da largura do touchpad. */
    fun encodeState(pin: Int, seq: Int, s: PadState, dx: Int = 0, dy: Int = 0): ByteArray =
        ByteBuffer.allocate(STATE_SIZE)
            .putInt(MAGIC_STATE)
            .putInt(pin)
            .putInt(seq)
            .putInt(s.buttons)
            .put(s.lx.toByte())
            .put(s.ly.toByte())
            .put(s.rx.toByte())
            .put(s.ry.toByte())
            .put(s.l2.toByte())
            .put(s.r2.toByte())
            .putShort(dx.toShort())
            .putShort(dy.toShort())
            .array()

    fun encodeShort(magic: Int, pin: Int): ByteArray =
        ByteBuffer.allocate(SHORT_SIZE).putInt(magic).putInt(pin).array()
}
