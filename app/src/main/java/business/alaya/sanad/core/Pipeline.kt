package business.alaya.sanad.core

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import business.alaya.sanad.audio.SpeakerVerifier
import business.alaya.sanad.audio.Transcriber
import business.alaya.sanad.brain.Actions
import business.alaya.sanad.brain.Brain
import business.alaya.sanad.audio.WakeWordService
import business.alaya.sanad.ui.AssistActivity
import business.alaya.sanad.ui.ConfirmActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** المسار: «يا سند» ← تأكد من صوتك (لحظة) ← تيت ← جوجل بيسمع مباشرة ← فهم ← تنفيذ ← رد */
object Pipeline {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun onWake(c: Context, wake: ShortArray, @Suppress("UNUSED_PARAMETER") cmd: ShortArray?, done: () -> Unit) {
        scope.launch {
            try {
                wakeFlow(c, wake)
            } catch (e: Exception) {
                Logbook.add("خطأ: ${e.message}")
            } finally {
                done()
            }
        }
    }

    private fun fmt(f: Float) = String.format("%.2f", f)

    private suspend fun wakeFlow(c: Context, wake: ShortArray) {
        if (!Prefs.enrolled(c)) {
            Voice.say("لازم تسجّل بصمة صوتك بالأول من تطبيق سند")
            return
        }
        val s = withContext(Dispatchers.Default) {
            SpeakerVerifier.get(c).score(wake, Prefs.emb(c, Prefs.WAKE_EMB)!!)
        }
        Logbook.add("نداء — تطابق الصوت ${fmt(s)}")
        if (s < Prefs.wakeThreshold(c)) {
            reject(c)
            return
        }
        // منفتح شاشة سند الصغيرة لتكتب شو طلبت وجاري التنفيذ
        WakeWordService.hold()
        AssistActivity.fromWake(c)
        delay(1500)
        if (AssistActivity.alive) return
        // ما قدر يفتح الشاشة (أندرويد منعها) — منكمّل بالخلفية
        WakeWordService.release()
        Logbook.add("ما قدرت افتح شاشة سند — فعّل «الظهور فوق التطبيقات»")
        val text = listen(c) ?: return
        execute(c, text)
    }

    suspend fun reject(c: Context) {
        Logbook.add("🚫 صوت غريب — ما نفذت شي")
        if (Prefs.announceReject(c)) Voice.say("عذراً، بسمع أوامر صاحب الجهاز بس")
    }

    /** تيت قصيرة يعني «احكي هلق» */
    suspend fun beep() {
        try {
            val tg = ToneGenerator(AudioManager.STREAM_MUSIC, 70)
            tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 120)
            delay(170)
            tg.release()
        } catch (_: Exception) {
        }
    }

    /** بيسمع الأمر مباشرة وبيكتبه وانت عم تحكي */
    suspend fun listen(c: Context, status: ((String) -> Unit)? = null): String? {
        Voice.stop()
        beep()
        status?.invoke("احكي…")
        val t = Transcriber.live(c, Prefs.lang(c)) { status?.invoke(it) }
        if (t.isNullOrBlank()) {
            status?.invoke("ما سمعتك")
            Logbook.add("ما التقط كلام")
        }
        return t
    }

    private val sensitive = setOf("sms", "whatsapp")

    suspend fun execute(c: Context, text: String, show: ((String) -> Unit)? = null): String {
        Logbook.add("👤 $text")
        val plan = Brain.think(c, text)
        if (plan.say.isNotBlank()) show?.invoke(plan.say)
        val extra = StringBuilder()
        for (a in plan.actions) {
            if (Prefs.fingerprint(c) && a.optString("type") in sensitive) {
                val ok = ConfirmActivity.ask(c, describe(a))
                if (!ok) {
                    Logbook.add("لغيت الأمر (ما تأكدت البصمة)")
                    Voice.say("لغيت الأمر")
                    return "لغيت الأمر"
                }
            }
            Actions.run(c, a)?.let { extra.append(' ').append(it) }
        }
        val say = (plan.say + extra).trim()
        Logbook.add("🤖 $say")
        show?.invoke(say)
        Voice.say(say)
        return say
    }

    private fun describe(a: JSONObject): String = when (a.optString("type")) {
        "sms" -> "رسالة لـ ${a.optString("to")}: ${a.optString("text")}"
        "whatsapp" -> "واتساب لـ ${a.optString("to")}: ${a.optString("text")}"
        else -> a.optString("type")
    }
}
