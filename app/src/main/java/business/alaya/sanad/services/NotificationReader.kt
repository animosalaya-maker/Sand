package business.alaya.sanad.services

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import business.alaya.sanad.brain.Brain

/** بيحفظ آخر الإشعارات لحتى سند يقرأها إلك */
class NotificationReader : NotificationListenerService() {

    companion object {
        private data class Item(val app: String, val title: String, val text: String)

        private val items = ArrayDeque<Item>()
        @Volatile var connected = false
            private set

        @Synchronized
        private fun add(i: Item) {
            items.removeAll { it.app == i.app && it.title == i.title && it.text == i.text }
            items.addLast(i)
            while (items.size > 30) items.removeFirst()
        }

        @Synchronized
        fun summary(app: String): String {
            if (!connected) return "لازم تسمحلي بقراءة الإشعارات من تطبيق سند"
            val q = Brain.norm(app)
            val list = items.filter { q.isBlank() || Brain.norm(it.app).contains(q) }.takeLast(5)
            if (list.isEmpty()) return "ما في إشعارات جديدة"
            return list.reversed().joinToString("، ") { "من ${it.app}، ${it.title}: ${it.text}" }
        }
    }

    override fun onListenerConnected() { connected = true }
    override fun onListenerDisconnected() { connected = false }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        if (sbn.isOngoing || sbn.packageName == packageName) return
        val ex = sbn.notification.extras
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
        if (title.isBlank() && text.isBlank()) return
        val label = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
        } catch (_: Exception) {
            sbn.packageName
        }
        add(Item(label, title, text.take(200)))
    }
}
