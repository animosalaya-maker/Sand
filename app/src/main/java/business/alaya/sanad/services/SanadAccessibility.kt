package business.alaya.sanad.services

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import business.alaya.sanad.brain.Brain
import business.alaya.sanad.core.Logbook

/** بيخلي سند يكبس ويكتب بدالك عالشاشة */
class SanadAccessibility : AccessibilityService() {

    companion object {
        @Volatile private var inst: SanadAccessibility? = null
        @Volatile var whatsappSendAt = 0L

        fun enabled() = inst != null
        fun click(texts: List<String>): Boolean = inst?.doClick(texts) ?: false
        fun type(t: String): Boolean = inst?.doType(t) ?: false
        fun scroll(forward: Boolean): Boolean = inst?.doScroll(forward) ?: false

        fun global(name: String): Boolean {
            val s = inst ?: return false
            val id = when (name) {
                "back" -> GLOBAL_ACTION_BACK
                "home" -> GLOBAL_ACTION_HOME
                "recents" -> GLOBAL_ACTION_RECENTS
                "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
                "quick_settings" -> GLOBAL_ACTION_QUICK_SETTINGS
                "power_menu" -> GLOBAL_ACTION_POWER_DIALOG
                "lock" -> if (Build.VERSION.SDK_INT >= 28) GLOBAL_ACTION_LOCK_SCREEN else return false
                "screenshot" -> if (Build.VERSION.SDK_INT >= 28) GLOBAL_ACTION_TAKE_SCREENSHOT else return false
                else -> return false
            }
            return s.performGlobalAction(id)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        inst = this
        Logbook.add("إمكانية الوصول شغّالة ✅")
    }

    override fun onDestroy() {
        inst = null
        super.onDestroy()
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val at = whatsappSendAt
        if (at == 0L) return
        if (System.currentTimeMillis() - at > 20000) {
            whatsappSendAt = 0L
            return
        }
        val pkg = event?.packageName?.toString() ?: return
        if (!pkg.startsWith("com.whatsapp")) return
        val root = rootInActiveWindow ?: return
        val btn = root.findAccessibilityNodeInfosByViewId("$pkg:id/send").firstOrNull { it.isEnabled }
            ?: return
        if (btn.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            whatsappSendAt = 0L
            Logbook.add("واتساب: انبعتت الرسالة")
        }
    }

    private fun roots(): List<AccessibilityNodeInfo> {
        val out = mutableListOf<AccessibilityNodeInfo>()
        rootInActiveWindow?.let { out.add(it) }
        try {
            windows?.forEach { w -> w.root?.let { if (it !in out) out.add(it) } }
        } catch (_: Exception) {
        }
        return out
    }

    private fun label(n: AccessibilityNodeInfo) =
        Brain.norm((n.text ?: n.contentDescription ?: "").toString())

    fun doClick(texts: List<String>): Boolean {
        val rs = roots()
        for (t in texts) {
            val q = Brain.norm(t)
            if (q.isBlank()) continue
            for (r in rs) {
                val found = r.findAccessibilityNodeInfosByText(t)
                val node = found.firstOrNull { label(it) == q } ?: found.firstOrNull() ?: continue
                var cur: AccessibilityNodeInfo? = node
                while (cur != null && !cur.isClickable) cur = cur.parent
                if (cur != null && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    Logbook.add("كبست على «$t»")
                    return true
                }
            }
        }
        return false
    }

    fun doType(text: String): Boolean {
        val r = rootInActiveWindow ?: return false
        val target = r.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: findFirst(r) { it.isEditable } ?: return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    fun doScroll(forward: Boolean): Boolean {
        val r = rootInActiveWindow ?: return false
        val n = findFirst(r) { it.isScrollable } ?: return false
        return n.performAction(
            if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        )
    }

    private fun findFirst(n: AccessibilityNodeInfo, pred: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (pred(n)) return n
        for (i in 0 until n.childCount) {
            val ch = n.getChild(i) ?: continue
            findFirst(ch, pred)?.let { return it }
        }
        return null
    }
}
