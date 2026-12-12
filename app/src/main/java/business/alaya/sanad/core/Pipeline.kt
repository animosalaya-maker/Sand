package business.alaya.sanad.core

import android.content.Context
import android.os.Build
import business.alaya.sanad.audio.Audio
import business.alaya.sanad.audio.SpeakerVerifier
import business.alaya.sanad.audio.Transcriber
import business.alaya.sanad.brain.Actions
import business.alaya.sanad.brain.Brain
import business.alaya.sanad.ui.ConfirmActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** المسار الكامل: نداء ← تأكد من الصوت ← كتابة ← فهم ← تنفيذ ← رد بالصوت */
object Pipeline {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun onWake(c: Context, wake: ShortArray, cmd: ShortArray?, done: () -> Unit) {
        scope.launch {
            try {
                wakeFlow(c, wake, cmd)
            } catch (e: Exception) {
                Logbook.add("خطأ: ${e.message}")
            } finally {
                done()
            }
        }
    }

    private fun fmt(f: Float) = String.format("%.2f", f)

    private suspend fun wakeFlow(c: Context, wake: ShortArray, cmd: ShortArray?) {
        if (!Prefs.enrolled(c)) {
            Voice.say("لازم تسجّل بصمة صوتك بالأول من تطبيق سند")
            return
        }
        val v = withContext(Dispatchers.IO) { SpeakerVerifier.get(c) }
        val s = withContext(Dispatchers.Default) { v.score(wake, Prefs.emb(c, Prefs.WAKE_EMB)!!) }
        Logbook.add("نداء — تطابق الصوت ${fmt(s)}")
        if (s < Prefs.wakeThreshold(c)) {
            reject(c)
            return
        }
        var text: String? = null
        if (cmd != null && cmd.size > Audio.RATE / 2) {
            val s2 = withContext(Dispatchers.Default) { v.score(cmd, Prefs.emb(c, Prefs.VOICE_EMB)!!) }
            Logbook.add("الأمر — تطابق الصوت ${fmt(s2)}")
            if (s2 < Prefs.voiceThreshold(c)) {
                reject(c)
                return
            }
            if (Build.VERSION.SDK_INT >= 33) text = Transcriber.fromAudio(c, cmd, Prefs.lang(c))
        }
        if (text.isNullOrBlank()) {
            Voice.say("نعم؟")
            text = listenVerified(c)
        }
        if (text.isNullOrBlank()) return
        execute(c, text)
    }

    suspend fun reject(c: Context) {
        Logbook.add("🚫 صوت غريب — ما نفذت شي")
        if (Prefs.announceReject(c)) Voice.say("عذراً، بسمع أوامر صاحب الجهاز بس")
    }

    /**
     * بيسمع أمر وبيتأكد إنو صوت صاحب الجهاز قبل ما يكتبه.
     * (أندرويد 12 ونازل: بيسمع مباشرة بدون فحص الصوت لأنو النظام ما بيسمح)
     */
    suspend fun listenVerified(c: Context, status: ((String) -> Unit)? = null): String? {
        val lang = Prefs.lang(c)
        if (Build.VERSION.SDK_INT < 33) return Transcriber.live(c, lang) { status?.invoke(it) }
        val audio = withContext(Dispatchers.IO) {
            val ar = Audio.newRecord()
            try {
                ar.startRecording()
                Audio.recordUtterance(ar, waitMs = 6000)
            } finally {
                try { ar.stop() } catch (_: Exception) {}
                ar.release()
            }
        }
        if (audio == null) {
            status?.invoke("ما سمعت شي")
            return null
        }
        if (Prefs.enrolled(c)) {
            val s = withContext(Dispatchers.Default) {
                SpeakerVerifier.get(c).score(audio, Prefs.emb(c, Prefs.VOICE_EMB)!!)
            }
            Logbook.add("تطابق الصوت ${fmt(s)}")
            if (s < Prefs.voiceThreshold(c)) {
                status?.invoke("مو صوتك")
                reject(c)
                return null
            }
        }
        status?.invoke("عم افهم…")
        val t = Transcriber.fromAudio(c, audio, lang)
        if (!t.isNullOrBlank()) return t
        Logbook.add("الكتابة من التسجيل ما زبطت — عم اسمع مباشرة")
        Voice.say("عيدها مرة كمان لو سمحت")
        return Transcriber.live(c, lang) { status?.invoke(it) }
    }

    private val sensitive = setOf("sms", "whatsapp")

    suspend fun execute(c: Context, text: String): String {
        Logbook.add("👤 $text")
        val plan = Brain.think(c, text)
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
        Voice.say(say)
        return say
    }

    private fun describe(a: JSONObject): String = when (a.optString("type")) {
        "sms" -> "رسالة لـ ${a.optString("to")}: ${a.optString("text")}"
        "whatsapp" -> "واتساب لـ ${a.optString("to")}: ${a.optString("text")}"
        else -> a.optString("type")
    }
}
