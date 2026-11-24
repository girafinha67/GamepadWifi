package com.gamepadwifi

import android.accessibilityservice.AccessibilityService
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/**
 * Opcional. Permite que os BOTÕES do controle físico cheguem ao app mesmo com outro app aberto
 * ou com a tela apagada. (Analógicos e touchpad só funcionam com a tela do controle aberta.)
 */
class GamepadAccessibilityService : AccessibilityService() {

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // não usamos eventos de acessibilidade, só o filtro de teclas
    }

    override fun onInterrupt() {}

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (!Bridge.running) return false
        return PhysicalInput.handleKey(event)
    }
}
