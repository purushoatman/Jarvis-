package com.example.jarvis

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

object Pending { var armed = false }

class SendClickService : AccessibilityService() {
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (!Pending.armed) return
        val root = rootInActiveWindow ?: return
        val btn = root.findAccessibilityNodeInfosByViewId("com.whatsapp:id/send").firstOrNull()
        if (btn != null) {
            btn.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            Pending.armed = false
        }
    }
    override fun onInterrupt() {}
}
