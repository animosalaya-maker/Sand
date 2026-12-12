package business.alaya.sanad.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import business.alaya.sanad.audio.WakeWordService
import business.alaya.sanad.core.Pipeline
import business.alaya.sanad.ui.Ui.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** شاشة سند الصغيرة: بتكتب شو طلبت، وجاري التنفيذ، والرد */
class AssistActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_WAKE = "from_wake"
        @Volatile var alive = false
            private set

        fun fromWake(c: Context) {
            c.startActivity(
                Intent(c, AssistActivity::class.java)
                    .putExtra(EXTRA_WAKE, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            )
        }
    }

    private lateinit var status: TextView
    private lateinit var heard: TextView
    private lateinit var reply: TextView
    private var started = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        alive = true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (android.os.Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        // نداء «يا سند» بيكون مسكّر المايك من قبل
        if (!intent.getBooleanExtra(EXTRA_WAKE, false)) WakeWordService.hold()

        val frame = FrameLayout(this).apply { setOnClickListener { finish() } }
        val sheet = Ui.card(this).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(this@AssistActivity, 20), dp(this@AssistActivity, 22), dp(this@AssistActivity, 20), dp(this@AssistActivity, 30))
            setOnClickListener { }
        }
        sheet.addView(Ui.text(this, "سَنَد", 24f, Ui.GOLD, true).apply { gravity = Gravity.CENTER })
        heard = Ui.text(this, "", 21f, Ui.TEXT, true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(this@AssistActivity, 12), 0, 0)
        }
        status = Ui.text(this, "احكي…", 16f, Ui.MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(this@AssistActivity, 8), 0, 0)
        }
        reply = Ui.text(this, "", 17f, Ui.GOLD).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(this@AssistActivity, 10), 0, 0)
        }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        sheet.addView(heard, lp)
        sheet.addView(status, LinearLayout.LayoutParams(lp))
        sheet.addView(reply, LinearLayout.LayoutParams(lp))
        frame.addView(sheet, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM
        ).apply { setMargins(dp(this@AssistActivity, 10), 0, dp(this@AssistActivity, 10), dp(this@AssistActivity, 10)) })
        frame.layoutDirection = View.LAYOUT_DIRECTION_RTL
        setContentView(frame)
    }

    override fun onStart() {
        super.onStart()
        if (started) return
        started = true
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            status.text = "لازم تعطي سند إذن المايك من التطبيق"
            return
        }
        val app = applicationContext
        lifecycleScope.launch {
            val text = Pipeline.listen(app) { s -> runOnUiThread { heard.text = s } }
            if (text.isNullOrBlank()) {
                status.text = "ما سمعتك"
                delay(900)
                finish()
                return@launch
            }
            heard.text = "«$text»"
            status.text = "جاري التنفيذ…"
            // التنفيذ بيكمّل حتى لو تسكّرت الشاشة
            Pipeline.scope.launch {
                Pipeline.execute(app, text) { s ->
                    runOnUiThread {
                        if (!isFinishing) {
                            status.text = ""
                            reply.text = s
                        }
                    }
                }
                delay(1500)
                runOnUiThread { if (!isFinishing) finish() }
            }
        }
    }

    override fun onDestroy() {
        alive = false
        WakeWordService.release()
        super.onDestroy()
    }
}
