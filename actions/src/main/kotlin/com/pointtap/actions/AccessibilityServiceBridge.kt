package com.pointtap.actions

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference

/**
 * Shared interface implemented by the overlay controller attached to the AccessibilityService window token.
 */
interface OverlayHost {
    fun attach(service: PointTapAccessibilityService)
    fun detach()
}

/**
 * Process-wide bridge exposing whether [PointTapAccessibilityService] is connected
 * and providing safe access to dispatch gestures and attach/detach the overlay.
 */
object AccessibilityServiceBridge {

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    @Volatile
    private var serviceRef: WeakReference<PointTapAccessibilityService>? = null

    @Volatile
    private var overlayHost: OverlayHost? = null

    @Volatile
    private var onDisconnectedListener: (() -> Unit)? = null

    fun registerOverlayHost(host: OverlayHost) {
        overlayHost = host
        serviceRef?.get()?.let { service ->
            host.attach(service)
        }
    }

    fun setOnDisconnectedListener(listener: (() -> Unit)?) {
        onDisconnectedListener = listener
    }

    fun currentService(): PointTapAccessibilityService? = serviceRef?.get()

    internal fun onServiceConnected(service: PointTapAccessibilityService) {
        serviceRef = WeakReference(service)
        _isConnected.value = true
        overlayHost?.attach(service)
    }

    internal fun onServiceDisconnected(service: PointTapAccessibilityService) {
        if (serviceRef?.get() === service) {
            serviceRef = null
            _isConnected.value = false
            overlayHost?.detach()
            onDisconnectedListener?.invoke()
        }
    }
}
