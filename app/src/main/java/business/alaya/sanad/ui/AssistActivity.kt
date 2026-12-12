package business.alaya.sanad.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import business.alaya.sanad.audio.WakeWordService
import business.alaya.sanad.core.Pipeline
import business.alaya.sanad.core.Voice
import business.alaya.sanad.ui.Ui.dp
import kotlinx.coroutines.launch

/** الشاشة الصغيرة اللي بتطلع لما تضغط مطوّل على زر البيت */
class AssistActivity : AppCompatActivity() {
    private lateinit var status: TextView
    private var started = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val frame = FrameLayout(this).apply { setOnClickListener { finish() } }
        val sheet = Ui.card(this).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(this@AssistActivity, 20), dp(this@AssistActivity, 24), dp(this@AssistActivity, 20), dp(this@AssistActivity, 36))
            setOnClickListener { }
        }
        sheet.addView(Ui.text(this, "سَنَد", 26f, Ui.GOLD, true).apply { gravity = Gravity.CENTER })
        status = Ui.text(this, "عم إسمعك…", 18f, Ui.TEXT).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(this@AssistActivity, 12), 0, 0)
        }
        sheet.addView(status, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        frame.addView(sheet, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM
        ).apply { setMargins(dp(this@AssistActivity, 10), 0, dp(this@AssistActivity, 10), dp(this@AssistActivity, 10)) })
        frame.layoutDirection = View.LAYOUT_DIRECTION_RTL
        setContentView(frame)
        WakeWordService.hold()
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
            Voice.stop()
            val text = Pipeline.listenVerified(app) { s -> runOnUiThread { status.text = s } }
            if (text.isNullOrBlank()) {
                finish()
                return@launch
            }
            status.text = text
            // التنفيذ بيكمّل حتى لو تسكّرت الشاشة
            Pipeline.scope.launch { Pipeline.execute(app, text) }
            finish()
        }
    }

    override fun onDestroy() {
        WakeWordService.release()
        super.onDestroy()
    }
}
