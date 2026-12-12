package business.alaya.sanad.core

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** صوت سند (حالياً صوت الجهاز المجاني — منبدله بعدين بصوت أماني) */
object Voice {
    private var tts: TextToSpeech? = null
    @Volatile private var ready = false
    private val waiters = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

    fun init(c: Context) {
        if (tts != null) return
        tts = TextToSpeech(c.applicationContext) { status ->
            ready = status == TextToSpeech.SUCCESS
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    utteranceId?.let { waiters.remove(it)?.complete(Unit) }
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    utteranceId?.let { waiters.remove(it)?.complete(Unit) }
                }
            })
        }
    }

    suspend fun say(text: String) {
        val t = tts ?: return
        if (text.isBlank()) return
        var tries = 0
        while (!ready && tries++ < 30) delay(100)
        if (!ready) return
        val arabic = text.any { it in '؀'..'ۿ' }
        t.setLanguage(if (arabic) Locale("ar") else Locale("tr", "TR"))
        pickFemale(t, if (arabic) "ar" else "tr")
        val id = UUID.randomUUID().toString()
        val d = CompletableDeferred<Unit>()
        waiters[id] = d
        t.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
        withTimeoutOrNull(30000) { d.await() }
    }

    fun stop() {
        tts?.stop()
    }

    private fun pickFemale(t: TextToSpeech, lang: String) {
        try {
            val vs = t.voices?.filter { it.locale.language == lang && !it.isNetworkConnectionRequired }
                ?: return
            val fem = vs.firstOrNull { v -> v.features?.any { it.contains("female", true) } == true }
                ?: vs.firstOrNull { it.name.contains("female", true) }
            if (fem != null) t.voice = fem
        } catch (_: Exception) {
        }
    }
}
