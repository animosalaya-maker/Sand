package business.alaya.sanad.audio

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.annotation.RequiresApi
import business.alaya.sanad.core.Logbook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.coroutines.resume

/** تحويل الكلام لكتابة (خدمة جوجل المجانية بالجهاز) */
object Transcriber {

    private fun intent(lang: String) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lang)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, "business.alaya.sanad")
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1000L)
    }

    private fun listener(onDone: (String?) -> Unit, onPartial: ((String) -> Unit)?) =
        object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onError(error: Int) {
                lastError = error
                Logbook.add("التعرف على الكلام: رمز $error")
                onDone(null)
            }
            override fun onResults(results: Bundle?) {
                onDone(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull())
            }
            override fun onPartialResults(partialResults: Bundle?) {
                partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.let { onPartial?.invoke(it) }
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        }

    @Volatile private var lastError = 0

    /** بيسمع مباشرة من المايك — وإذا اللهجة مو مدعومة بيجرّب العربي العام */
    suspend fun live(c: Context, lang: String, onPartial: ((String) -> Unit)? = null): String? {
        lastError = 0
        val r = liveOnce(c, lang, onPartial)
        if (r == null && (lastError == 12 || lastError == 13) && lang != "ar-SA") {
            Logbook.add("اللغة $lang مو مدعومة — عم جرّب ar-SA")
            return liveOnce(c, if (lang.startsWith("tr")) "tr-TR" else "ar-SA", onPartial)
        }
        return r
    }

    private suspend fun liveOnce(c: Context, lang: String, onPartial: ((String) -> Unit)?): String? =
        withContext(Dispatchers.Main) {
            if (!SpeechRecognizer.isRecognitionAvailable(c)) {
                Logbook.add("ما في خدمة تعرّف على الكلام بالجهاز")
                return@withContext null
            }
            val sr = SpeechRecognizer.createSpeechRecognizer(c)
            try {
                withTimeoutOrNull(20000) {
                    suspendCancellableCoroutine<String?> { cont ->
                        sr.setRecognitionListener(listener({ if (cont.isActive) cont.resume(it) }, onPartial))
                        sr.startListening(intent(lang))
                    }
                }
            } finally {
                sr.destroy()
            }
        }

    /** بيحوّل صوت مسجّل (بعد ما تأكدنا إنو صوتك) لكتابة — أندرويد 13 وطالع */
    @RequiresApi(33)
    suspend fun fromAudio(c: Context, audio: ShortArray, lang: String): String? =
        withContext(Dispatchers.Main) {
            if (!SpeechRecognizer.isRecognitionAvailable(c)) return@withContext null
            val pipe = ParcelFileDescriptor.createPipe()
            val sr = SpeechRecognizer.createSpeechRecognizer(c)
            val i = intent(lang).apply {
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe[0])
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, Audio.RATE)
            }
            try {
                withTimeoutOrNull(15000) {
                    suspendCancellableCoroutine<String?> { cont ->
                        sr.setRecognitionListener(listener({ if (cont.isActive) cont.resume(it) }, null))
                        sr.startListening(i)
                        thread(name = "sanad-pipe") {
                            try {
                                ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { os ->
                                    val bb = ByteBuffer.allocate((audio.size + Audio.RATE) * 2)
                                        .order(ByteOrder.LITTLE_ENDIAN)
                                    audio.forEach { bb.putShort(it) }
                                    repeat(Audio.RATE) { bb.putShort(0) }
                                    os.write(bb.array())
                                }
                            } catch (_: Exception) {
                            }
                        }
                    }
                }
            } finally {
                sr.destroy()
                try { pipe[0].close() } catch (_: Exception) {}
            }
        }
}
