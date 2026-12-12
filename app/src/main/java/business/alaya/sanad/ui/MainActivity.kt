package business.alaya.sanad.ui

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import business.alaya.sanad.audio.WakeWordService
import business.alaya.sanad.core.Logbook
import business.alaya.sanad.core.Pipeline
import business.alaya.sanad.core.Prefs
import business.alaya.sanad.services.SanadAccessibility
import business.alaya.sanad.ui.Ui.dp
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var setupBox: LinearLayout
    private lateinit var logView: TextView
    private lateinit var listenSwitch: SwitchCompat
    private val logListener: () -> Unit = { logView.text = Logbook.text() }

    private val runtimePerms: Array<String>
        get() = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            add(Manifest.permission.READ_CONTACTS)
            add(Manifest.permission.CALL_PHONE)
            add(Manifest.permission.SEND_SMS)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.toTypedArray()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(this@MainActivity, 18), dp(this@MainActivity, 22), dp(this@MainActivity, 18), dp(this@MainActivity, 40))
        }
        root.addView(Ui.text(this, "سَنَد", 36f, Ui.GOLD, true))
        root.addView(Ui.text(this, "مساعدك الصوتي — بيسمع صوتك انت بس", 15f, Ui.MUTED))

        // التجهيز
        setupBox = Ui.card(this)
        root.addView(setupBox)

        // التشغيل
        val run = Ui.card(this)
        listenSwitch = SwitchCompat(this).apply {
            text = "يسمع «يا سند» دايماً"
            textSize = 17f
            setTextColor(Ui.TEXT)
            thumbTintList = Ui.goldTint()
            setOnCheckedChangeListener { _, on ->
                if (on && !Prefs.enrolled(this@MainActivity)) {
                    isChecked = false
                    Toast.makeText(this@MainActivity, "سجّل بصمة صوتك بالأول", Toast.LENGTH_SHORT).show()
                    return@setOnCheckedChangeListener
                }
                if (on && !hasPerm(Manifest.permission.RECORD_AUDIO)) {
                    isChecked = false
                    requestPermissions(runtimePerms, 1)
                    return@setOnCheckedChangeListener
                }
                Prefs.setBool(this@MainActivity, "listen", on)
                if (on) WakeWordService.start(this@MainActivity) else WakeWordService.stop(this@MainActivity)
            }
        }
        run.addView(listenSwitch)
        run.addView(Ui.button(this, "🎙️  جرّب سند هلق") {
            startActivity(Intent(this, AssistActivity::class.java))
        }.also { it.layoutParams = full(10) })
        root.addView(run)

        // الإعدادات
        val set = Ui.card(this)
        set.addView(Ui.text(this, "لغة الكلام", 16f, Ui.GOLD, true))
        val langs = listOf("ar-SY" to "عربي (سوري)", "ar-SA" to "عربي (فصحى)", "tr-TR" to "Türkçe")
        val rg = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        langs.forEachIndexed { i, (code, label) ->
            rg.addView(RadioButton(this).apply {
                id = 100 + i
                text = label
                setTextColor(Ui.TEXT)
                buttonTintList = Ui.goldTint()
                isChecked = Prefs.lang(this@MainActivity) == code
            })
        }
        rg.setOnCheckedChangeListener { _, id -> Prefs.setStr(this, "lang", langs[id - 100].first) }
        set.addView(rg)

        val strictLabel = Ui.text(this, "", 16f, Ui.GOLD, true)
        fun updStrict() { strictLabel.text = "دقة تمييز صوتك: ${Prefs.strictness(this)}%" }
        updStrict()
        set.addView(strictLabel.also { it.setPadding(0, dp(this, 12), 0, 0) })
        set.addView(Ui.text(this, "إذا رفض صوتك نزّلها، وإذا قبل أصوات غيرك علّيها", 13f, Ui.MUTED))
        set.addView(SeekBar(this).apply {
            max = 100
            progress = Prefs.strictness(this@MainActivity)
            progressTintList = Ui.goldTint()
            thumbTintList = Ui.goldTint()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    Prefs.setInt(this@MainActivity, "strict", p); updStrict()
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        })
        set.addView(check("بصمة الإصبع قبل إرسال الرسائل والواتساب", Prefs.fingerprint(this)) {
            Prefs.setBool(this, "fp", it)
        })
        set.addView(check("يحكي «عذراً» إذا حدا غيرك حكى معه", Prefs.announceReject(this)) {
            Prefs.setBool(this, "announce", it)
        })
        set.addView(Ui.text(this, "أسماء خاصة (كل سطر: الكلمة = الاسم بجهات الاتصال)", 16f, Ui.GOLD, true).also {
            it.setPadding(0, dp(this, 12), 0, 0)
        })
        val aliasEdit = EditText(this).apply {
            setText(Prefs.str(this@MainActivity, "aliases", ""))
            hint = "زوجتي = أم سمرة\nأخي = أحمد"
            setTextColor(Ui.TEXT)
            setHintTextColor(Ui.MUTED)
            minLines = 3
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        set.addView(aliasEdit)
        set.addView(Ui.button(this, "حفظ الأسماء", false) {
            Prefs.setStr(this, "aliases", aliasEdit.text.toString())
            Toast.makeText(this, "انحفظت", Toast.LENGTH_SHORT).show()
        })
        set.addView(Ui.text(this, "مفتاح Gemini (اختياري — بدونه بيستعمل ذكاء اصطناعي مجاني)", 13f, Ui.MUTED).also {
            it.setPadding(0, dp(this, 10), 0, 0)
        })
        val keyEdit = EditText(this).apply {
            setText(Prefs.geminiKey(this@MainActivity))
            hint = "AIza…"
            setTextColor(Ui.TEXT)
            setHintTextColor(Ui.MUTED)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        set.addView(keyEdit)
        set.addView(Ui.button(this, "حفظ المفتاح", false) {
            Prefs.setStr(this, "gemini", keyEdit.text.toString())
            Toast.makeText(this, "انحفظ", Toast.LENGTH_SHORT).show()
        })
        root.addView(set)

        // تجربة كتابية
        val test = Ui.card(this)
        test.addView(Ui.text(this, "جرّب أمر بالكتابة", 16f, Ui.GOLD, true))
        val cmd = EditText(this).apply {
            hint = "مثلاً: شو الطقس اليوم؟"
            setTextColor(Ui.TEXT)
            setHintTextColor(Ui.MUTED)
        }
        test.addView(cmd)
        test.addView(Ui.button(this, "نفّذ") {
            val t = cmd.text.toString().trim()
            if (t.isNotEmpty()) Pipeline.scope.launch { Pipeline.execute(applicationContext, t) }
        })
        root.addView(test)

        // السجل
        val logCard = Ui.card(this)
        logCard.addView(Ui.text(this, "شو صار", 16f, Ui.GOLD, true))
        logView = Ui.text(this, "", 13f, Ui.MUTED)
        logCard.addView(logView)
        root.addView(logCard)

        setContentView(ScrollView(this).apply {
            setBackgroundColor(Ui.BG)
            addView(root)
        })
    }

    override fun onResume() {
        super.onResume()
        refreshSetup()
        listenSwitch.isChecked = Prefs.listening(this) && Prefs.enrolled(this)
        if (Prefs.listening(this) && Prefs.enrolled(this) && hasPerm(Manifest.permission.RECORD_AUDIO) &&
            !WakeWordService.running
        ) WakeWordService.start(this)
        Logbook.listen(logListener)
        logListener()
    }

    override fun onPause() {
        Logbook.unlisten(logListener)
        super.onPause()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshSetup()
    }

    private fun full(top: Int) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = dp(this@MainActivity, top) }

    private fun check(label: String, value: Boolean, onChange: (Boolean) -> Unit) = CheckBox(this).apply {
        text = label
        isChecked = value
        setTextColor(Ui.TEXT)
        buttonTintList = Ui.goldTint()
        setOnCheckedChangeListener { _, v -> onChange(v) }
    }

    private fun hasPerm(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun refreshSetup() {
        setupBox.removeAllViews()
        setupBox.addView(Ui.text(this, "التجهيز (مرة وحدة بس)", 16f, Ui.GOLD, true))
        setupRow("الأذونات (مايك، جهات اتصال، اتصال، رسائل…)", runtimePerms.all { hasPerm(it) }) {
            requestPermissions(runtimePerms, 1)
        }
        setupRow("بصمة صوتك", Prefs.enrolled(this), redo = true) {
            startActivity(Intent(this, EnrollActivity::class.java))
        }
        setupRow("سند المساعد الأساسي (ضغط مطوّل على زر البيت)", isAssistant()) {
            open(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS), Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
        }
        setupRow("إمكانية الوصول (ليكبس بدالك)", isA11yOn()) {
            Toast.makeText(this, "دوّر على «سند» وفعّله", Toast.LENGTH_LONG).show()
            open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        setupRow("قراءة الإشعارات", NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)) {
            open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        setupRow("تعديل السطوع", Settings.System.canWrite(this)) {
            open(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))
        }
        setupRow("الظهور فوق التطبيقات", Settings.canDrawOverlays(this)) {
            open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        setupRow("ما يتسكّر لتوفير البطارية", getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) {
            Toast.makeText(this, "اختار «سند» وخليه بدون تقييد", Toast.LENGTH_LONG).show()
            open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun setupRow(title: String, ok: Boolean, redo: Boolean = false, action: () -> Unit) {
        val r = Ui.row(this)
        r.addView(Ui.text(this, (if (ok) "✅  " else "⚪  ") + title, 14f, if (ok) Ui.TEXT else Ui.MUTED).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (!ok || redo) r.addView(Ui.button(this, if (ok) "إعادة" else "فعّل", !ok, action))
        setupBox.addView(r)
    }

    private fun open(vararg intents: Intent) {
        for (i in intents) {
            try {
                startActivity(i)
                return
            } catch (_: Exception) {
            }
        }
        startActivity(Intent(Settings.ACTION_SETTINGS))
    }

    private fun isAssistant(): Boolean {
        val a = Settings.Secure.getString(contentResolver, "assistant") ?: ""
        val v = Settings.Secure.getString(contentResolver, "voice_interaction_service") ?: ""
        return a.contains(packageName) || v.contains(packageName)
    }

    private fun isA11yOn(): Boolean {
        if (SanadAccessibility.enabled()) return true
        val s = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return s.contains(ComponentName(this, SanadAccessibility::class.java).flattenToString())
    }
}
