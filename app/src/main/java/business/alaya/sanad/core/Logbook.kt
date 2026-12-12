package business.alaya.sanad.core

import android.os.Handler
import android.os.Looper
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** سجل بسيط بيظهر بشاشة التطبيق */
object Logbook {
    private val lines = ArrayDeque<String>()
    private val listeners = mutableListOf<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    fun add(s: String) {
        Log.i("Sanad", s)
        val t = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        synchronized(this) {
            lines.addFirst("$t  $s")
            while (lines.size > 80) lines.removeLast()
        }
        main.post { listeners.toList().forEach { it() } }
    }

    fun text(): String = synchronized(this) { lines.joinToString("\n") }

    fun listen(l: () -> Unit) { listeners.add(l) }
    fun unlisten(l: () -> Unit) { listeners.remove(l) }
}
