package com.example.jarvis

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

object Pending {
    var armed = false
    var say: ((String) -> Unit)? = null
}

class SendClickService : AccessibilityService() {
    private val ui = Handler(Looper.getMainLooper())

    companion object {
        var instance: SendClickService? = null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (!Pending.armed) return
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != "com.whatsapp") return
        var btn = root.findAccessibilityNodeInfosByViewId("com.whatsapp:id/send").firstOrNull()
        if (btn == null) {
            btn = findNode(root) { n -> n.contentDescription?.toString()?.lowercase() == "send" }
        }
        if (btn != null) {
            clickNode(btn)
            Pending.armed = false
        }
    }

    override fun onInterrupt() {}

    private fun findNode(n: AccessibilityNodeInfo?, test: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (n == null) return null
        if (test(n)) return n
        for (i in 0 until n.childCount) {
            val r = findNode(n.getChild(i), test)
            if (r != null) return r
        }
        return null
    }

    private fun clickNode(n: AccessibilityNodeInfo) {
        var cur: AccessibilityNodeInfo? = n
        while (cur != null) {
            if (cur.isClickable) {
                cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                return
            }
            cur = cur.parent
        }
    }

    private fun tileText(n: AccessibilityNodeInfo): String {
        var s = (n.text?.toString() ?: "") + " " + (n.contentDescription?.toString() ?: "")
        if (Build.VERSION.SDK_INT >= 30) s += " " + (n.stateDescription?.toString() ?: "")
        return s.lowercase()
    }

    fun setMobileData(want: Boolean) {
        performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
        ui.postDelayed({ tryTile(want, 0) }, 1000)
    }

    private fun tryTile(want: Boolean, attempt: Int) {
        val root = rootInActiveWindow
        val tile = if (root == null) null else findNode(root) { n ->
            val x = tileText(n)
            (x.contains("mobile data") || x.contains("cellular data")) && !x.contains("saver")
        }
        if (tile == null) {
            if (attempt < 2) {
                ui.postDelayed({ tryTile(want, attempt + 1) }, 700)
                return
            }
            performGlobalAction(GLOBAL_ACTION_BACK)
            Pending.say?.invoke("I cannot find the mobile data tile")
            return
        }
        val t = tileText(tile)
        val hasOn = Regex("\\bon\\b").containsMatchIn(t)
        val hasOff = Regex("\\boff\\b").containsMatchIn(t)
        val isOn = hasOn && !hasOff
        if ((want && isOn) || (!want && hasOff)) {
            Pending.say?.invoke(if (want) "Mobile data is already on" else "Mobile data is already off")
        } else {
            clickNode(tile)
            Pending.say?.invoke(if (want) "Turning mobile data on" else "Turning mobile data off")
        }
        ui.postDelayed({ performGlobalAction(GLOBAL_ACTION_BACK) }, 900)
    }
}
