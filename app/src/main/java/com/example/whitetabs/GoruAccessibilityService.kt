package com.example.whitetabs

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class GoruAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    /**
     * Reads the accessibility tree of the currently visible screen. This works with
     * browser page content and native app controls, regardless of which browser tab is selected.
     * Image matching uses accessible image descriptions/content descriptions exposed by the UI.
     */
    fun matchesVisibleContent(textCondition: String, imageCondition: String, logic: String): Boolean {
        val textNeedle = textCondition.trim().lowercase()
        val imageNeedle = imageCondition.trim().lowercase()
        if (textNeedle.isEmpty() && imageNeedle.isEmpty()) return true
        val root = rootInActiveWindow ?: return false
        val visibleText = StringBuilder()
        val imageDescriptions = StringBuilder()
        val queue = java.util.ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 2500) {
            val node = queue.removeFirst()
            visited++
            node.text?.let { visibleText.append(it).append(' ') }
            val description = node.contentDescription?.toString().orEmpty()
            val className = node.className?.toString().orEmpty()
            if (description.isNotBlank() && (className.contains("Image", true) || node.isClickable || node.isFocusable)) {
                imageDescriptions.append(description).append(' ')
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        val textMatch = textNeedle.isNotEmpty() && visibleText.toString().lowercase().contains(textNeedle)
        val imageMatch = imageNeedle.isNotEmpty() && imageDescriptions.toString().lowercase().contains(imageNeedle)
        if (textNeedle.isNotEmpty() && imageNeedle.isNotEmpty()) {
            return if (logic.equals("OR", true)) textMatch || imageMatch else textMatch && imageMatch
        }
        return if (textNeedle.isNotEmpty()) textMatch else imageMatch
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

    fun swipe(x: Float, y: Float, direction: String, callback: (Boolean) -> Unit): Boolean {
        val distance = 520f
        val startY = if (direction == "up") y + distance / 2f else y - distance / 2f
        val endY = if (direction == "up") y - distance / 2f else y + distance / 2f
        val path = Path().apply {
            moveTo(x, startY.coerceAtLeast(1f))
            lineTo(x, endY.coerceAtLeast(1f))
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 350))
            .build()
        return dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) { callback(true) }
            override fun onCancelled(gestureDescription: GestureDescription?) { callback(false) }
        }, null)
    }

    companion object {
        @Volatile
        var instance: GoruAccessibilityService? = null
            private set
    }
}
