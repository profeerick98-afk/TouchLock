package com.locktouch.app

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent

// Solo sirve para dibujar el bloqueo por encima de la barra de navegación.
// No lee la pantalla ni registra eventos.
class LockAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: LockAccessibilityService? = null
            private set

        var onDisconnected: (() -> Unit)? = null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        onDisconnected?.invoke()
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        onDisconnected?.invoke()
        instance = null
        super.onDestroy()
    }
}
