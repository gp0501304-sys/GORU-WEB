package com.example.whitetabs

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent

class GoruAccessibilityService : AccessibilityService() {
    @Volatile var onRecordedTap: ((Float, Float) -> Unit)? = null
    private var lastEventAt = 0L
    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_VIEW_CLICKED) return
        if (event.packageName?.toString() != packageName) return
        val source = event.source ?: return
        val className = event.className?.toString().orEmpty()
        if (className.contains("WebView", ignoreCase = true) || className.startsWith("android.webkit")) return
        val bounds = Rect()
        source.getBoundsInScreen(bounds)
        if (bounds.isEmpty) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastEventAt < 90L) return
        lastEventAt = now
        onRecordedTap?.invoke(bounds.exactCenterX(), bounds.exactCenterY())
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun tap(x: Float, y: Float, callback: (Boolean) -> Unit): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 90))
            .build()
        return dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                callback(true)
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                callback(false)
            }
        }, null)
    }

    companion object {
        @Volatile
        var instance: GoruAccessibilityService? = null
            private set
    }
}
