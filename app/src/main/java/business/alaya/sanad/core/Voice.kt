package business.alaya.sanad.core

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** صوت سند: أماني (مايكروسوفت المجاني) — وإذا ما في نت، صوت الجهاز */
object Voice {
    private var tts: TextToSpeech? = null
    private var cacheDir: File? = null
    @Volatile private var ready = false
    @Volatile private var player: MediaPlayer? = null
    private val waiters = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

    fun init(c: Context) {
        if (tts != null) return
        cacheDir = c.cacheDir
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
        if (text.isBlank()) return
        val arabic = text.any { it in '؀'..'ۿ' }
        val mp3 = try {
            EdgeTts.synth(text, if (arabic) EdgeTts.AMANY else EdgeTts.EMEL)
        } catch (_: Exception) {
            null
        }
        if (mp3 != null && play(mp3)) return
        deviceSay(text, arabic)
    }

    private suspend fun play(mp3: ByteArray): Boolean {
        val dir = cacheDir ?: return false
        val f = File(dir, "say_${System.nanoTime()}.mp3")
        return try {
            f.writeBytes(mp3)
            val done = CompletableDeferred<Unit>()
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            mp.setDataSource(f.absolutePath)
            mp.setOnCompletionListener { done.complete(Unit) }
            mp.setOnErrorListener { _, _, _ -> done.complete(Unit); true }
            mp.prepare()
            player = mp
            mp.start()
            withTimeoutOrNull(60000) { done.await() }
            true
        } catch (e: Exception) {
            Logbook.add("تشغيل الصوت: ${e.message}")
            false
        } finally {
            player?.let { try { it.release() } catch (_: Exception) {} }
            player = null
            f.delete()
        }
    }

    private suspend fun deviceSay(text: String, arabic: Boolean) {
        val t = tts ?: return
        var tries = 0
        while (!ready && tries++ < 30) delay(100)
        if (!ready) return
        t.setLanguage(if (arabic) Locale("ar") else Locale("tr", "TR"))
        val id = UUID.randomUUID().toString()
        val d = CompletableDeferred<Unit>()
        waiters[id] = d
        t.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
        withTimeoutOrNull(30000) { d.await() }
    }

    fun stop() {
        tts?.stop()
        player?.let { try { it.stop() } catch (_: Exception) {} }
    }
}
