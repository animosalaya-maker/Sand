package business.alaya.sanad.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import business.alaya.sanad.audio.Audio
import business.alaya.sanad.audio.SpeakerVerifier
import business.alaya.sanad.audio.WakeModel
import business.alaya.sanad.audio.WakeWordService
import business.alaya.sanad.core.Prefs
import business.alaya.sanad.ui.Ui.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** تسجيل بصمة الصوت: 8 جمل قصيرة */
class EnrollActivity : AppCompatActivity() {

    private val prompts = listOf(
        "يا سند",
        "يا سند",
        "يا سند",
        "يا سند",
        "يا سند، افتحلي الإعدادات",
        "يا سند، اتصل بأخي",
        "شو الطقس اليوم بإسطنبول؟",
        "سند، شغّلي الكشاف لو سمحتي"
    )
    private val embs = mutableListOf<FloatArray>()
    private val raws = mutableListOf<ShortArray>()
    private var busy = false
    private var testMode = false

    private lateinit var promptView: TextView
    private lateinit var stepView: TextView
    private lateinit var hintView: TextView
    private lateinit var bar: ProgressBar
    private lateinit var btn: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WakeWordService.hold()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(Ui.BG)
            setPadding(dp(this@EnrollActivity, 24), dp(this@EnrollActivity, 48), dp(this@EnrollActivity, 24), dp(this@EnrollActivity, 24))
        }
        root.addView(Ui.text(this, "بصمة صوتك", 26f, Ui.GOLD, true))
        root.addView(Ui.text(this, "احكي بصوتك العادي، بمكان هادي، والتليفون قريب منك", 14f, Ui.MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(this@EnrollActivity, 8), 0, dp(this@EnrollActivity, 30))
        })
        stepView = Ui.text(this, "", 15f, Ui.MUTED)
        root.addView(stepView)
        root.addView(Ui.text(this, "قول:", 15f, Ui.MUTED).apply { setPadding(0, dp(this@EnrollActivity, 16), 0, 0) })
        promptView = Ui.text(this, "", 30f, Ui.TEXT, true).apply { gravity = Gravity.CENTER }
        root.addView(promptView)
        bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = Ui.goldTint()
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this@EnrollActivity, 10)).apply {
                topMargin = dp(this@EnrollActivity, 30)
            }
        }
        root.addView(bar)
        hintView = Ui.text(this, "", 15f, Ui.GOLD).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(this@EnrollActivity, 16), 0, dp(this@EnrollActivity, 16))
        }
        root.addView(hintView)
        btn = Ui.button(this, "🎙️  اكبس واحكي") { onButton() }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        root.addView(btn)
        setContentView(root)
        showStep()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 2)
        }
        lifecycleScope.launch(Dispatchers.IO) {
            try { SpeakerVerifier.get(applicationContext) } catch (e: Exception) {
                withContext(Dispatchers.Main) { hintView.text = "مشكلة بموديل الصوت: ${e.message}" }
            }
        }
    }

    override fun onDestroy() {
        WakeWordService.release()
        super.onDestroy()
    }

    private fun showStep() {
        if (testMode) {
            stepView.text = "خلصنا ✅ هلق جرّب"
            promptView.text = "يا سند"
            btn.text = "🎙️  جرّب"
        } else {
            stepView.text = "${embs.size + 1} من ${prompts.size}"
            promptView.text = prompts[embs.size]
        }
    }

    private suspend fun recordOnce(): ShortArray? = withContext(Dispatchers.IO) {
        val ar = Audio.newRecord()
        try {
            ar.startRecording()
            Audio.recordUtterance(ar, waitMs = 6000, maxMs = 7000, level = { l ->
                runOnUiThread { bar.progress = (l * 100).toInt() }
            })
        } finally {
            try { ar.stop() } catch (_: Exception) {}
            ar.release()
        }
    }

    private fun onButton() {
        if (busy) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 2)
            return
        }
        busy = true
        btn.text = "عم إسمعك…"
        hintView.text = ""
        lifecycleScope.launch {
            val audio = recordOnce()
            bar.progress = 0
            if (audio == null) {
                hintView.text = "ما سمعتك، جرّب كمان مرة"
                done()
                return@launch
            }
            val emb = withContext(Dispatchers.Default) {
                try { SpeakerVerifier.get(applicationContext).embed(Audio.trim(audio)) } catch (_: Exception) { null }
            }
            if (emb == null) {
                hintView.text = "التسجيل قصير كتير، عيدها"
                done()
                return@launch
            }
            if (testMode) {
                val w = SpeakerVerifier.cosine(emb, Prefs.emb(this@EnrollActivity, Prefs.WAKE_EMB)!!)
                val ok = w >= Prefs.wakeThreshold(this@EnrollActivity)
                val wake = withContext(Dispatchers.Default) {
                    try {
                        val q = WakeModel.get(applicationContext).clip(audio)
                        WakeModel.loadTemplates(applicationContext)?.let { (ts, thr) ->
                            (ts.minOfOrNull { WakeModel.dtw(it, q) } ?: 9f) <= thr
                        }
                    } catch (_: Exception) { null }
                }
                business.alaya.sanad.core.Logbook.add("تجربة: النداء=${wake} تطابق=${String.format("%.2f", w)} الحد=${String.format("%.2f", Prefs.wakeThreshold(this@EnrollActivity))}")
                hintView.text = (if (wake == true) "✅ سمعت «يا سند»" else "⚠️ ما التقطت «يا سند» منيح، قولها متل وقت التسجيل") + "\n" +
                    (if (ok) "✅ عرفت صوتك" else "⚠️ ما عرفت صوتك، جرّب كمان مرة أو عيد التسجيل")
            } else {
                embs.add(emb)
                raws.add(audio)
                if (embs.size == prompts.size) {
                    hintView.text = "عم علّم سند كلمة «يا سند»…"
                    val ok = withContext(Dispatchers.Default) {
                        try {
                            val wm = WakeModel.get(applicationContext)
                            val tpl = raws.take(4).map { wm.clip(it) }
                            val neg = listOf(wm.clip(raws[6]))
                            val thr = WakeModel.calibrate(tpl, neg)
                            WakeModel.save(applicationContext, tpl, thr)
                            true
                        } catch (e: Exception) {
                            runOnUiThread { hintView.text = "مشكلة: ${e.message}" }
                            false
                        }
                    }
                    if (!ok) { done(); return@launch }
                    Prefs.setEmb(this@EnrollActivity, Prefs.WAKE_EMB, SpeakerVerifier.mean(embs.take(4)))
                    Prefs.setEmb(this@EnrollActivity, Prefs.VOICE_EMB, SpeakerVerifier.mean(embs))
                    Prefs.setFloat(this@EnrollActivity, "thr_wake", personalThr(embs.take(4), 0.20f, 0.55f))
                    Prefs.setFloat(this@EnrollActivity, "thr_voice", personalThr(embs, 0.15f, 0.50f))
                    testMode = true
                    hintView.text = "✅ حفظت صوتك وصرت استعمله\nإذا بدك جرّب: اكبس «جرّب» وقول «يا سند»"
                } else {
                    hintView.text = "تمام 👍"
                }
            }
            showStep()
            done()
        }
    }

    /** حد القبول حسب صوتك: أقل تشابه بين تسجيلاتك ناقص هامش */
    private fun personalThr(list: List<FloatArray>, lo: Float, hi: Float): Float {
        val sims = list.indices.map { i ->
            val others = list.filterIndexed { j, _ -> j != i }
            SpeakerVerifier.cosine(list[i], SpeakerVerifier.mean(others))
        }
        return ((sims.minOrNull() ?: 0.5f) - 0.15f).coerceIn(lo, hi)
    }

    private fun done() {
        busy = false
        if (!testMode) btn.text = "🎙️  اكبس واحكي" else btn.text = "🎙️  جرّب"
    }
}
