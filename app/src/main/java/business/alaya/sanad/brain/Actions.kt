package business.alaya.sanad.brain

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import business.alaya.sanad.core.Logbook
import business.alaya.sanad.services.NotificationReader
import business.alaya.sanad.services.ReminderReceiver
import business.alaya.sanad.services.SanadAccessibility
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.util.Calendar

/** تنفيذ الأوامر على التليفون */
object Actions {

    suspend fun run(c: Context, a: JSONObject): String? = try {
        when (a.optString("type")) {
            "call" -> call(c, a.optString("to"), a.optBoolean("speaker", true))
            "whatsapp_call" -> whatsappCall(c, a.optString("to"), a.optBoolean("video", false), a.optBoolean("speaker", true))
            "sms" -> sms(c, a.optString("to"), a.optString("text"))
            "whatsapp" -> whatsapp(c, a.optString("to"), a.optString("text"))
            "open_app" -> openApp(c, list(a, "names", "name"))
            "open_settings" -> openSettings(c, a.optString("page"), a.optString("app"))
            "click" -> {
                delay(600)
                if (!SanadAccessibility.enabled()) A11Y_OFF
                else if (SanadAccessibility.click(list(a, "texts", "text"))) null
                else "ما لقيت الزر عالشاشة"
            }
            "type_text" -> if (!SanadAccessibility.enabled()) A11Y_OFF
            else if (SanadAccessibility.type(a.optString("text"))) null else "ما لقيت مكان الكتابة"
            "scroll" -> if (!SanadAccessibility.enabled()) A11Y_OFF
            else { SanadAccessibility.scroll(a.optString("dir") != "up"); null }
            "global" -> if (SanadAccessibility.global(a.optString("name"))) null else A11Y_OFF
            "flashlight" -> torch(c, a.optBoolean("on", true))
            "volume" -> volume(c, a)
            "brightness" -> brightness(c, a.optInt("level", 50))
            "alarm" -> alarm(c, a)
            "timer" -> timer(c, a)
            "reminder" -> reminder(c, a)
            "navigate" -> start(c, Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + Uri.encode(a.optString("to")))))
            "maps_search" -> start(c, Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(a.optString("query")))))
            "web_search" -> start(c, Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, a.optString("query")))
                ?.let { start(c, Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(a.optString("query"))))) }
            "youtube" -> start(c, Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(a.optString("query")))))
            "play_music" -> playMusic(c, a.optString("query"))
            "weather" -> Weather.report(c, a.optString("city"))
            "read_notifications" -> NotificationReader.summary(a.optString("app"))
            "wait" -> { delay(a.optLong("ms", 1000).coerceIn(0, 10000)); null }
            else -> null
        }
    } catch (e: Exception) {
        Logbook.add("خطأ بـ ${a.optString("type")}: ${e.message}")
        "صار في مشكلة وأنا عم نفّذ"
    }

    private const val A11Y_OFF = "لازم تفعّل إمكانية الوصول لسند من الإعدادات"

    private fun list(a: JSONObject, arrKey: String, oneKey: String): List<String> {
        val arr = a.optJSONArray(arrKey)
        val out = mutableListOf<String>()
        if (arr != null) for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let { out.add(it) }
        a.optString(oneKey).takeIf { it.isNotBlank() }?.let { out.add(it) }
        return out
    }

    /** بيرجع null إذا نجح، أو جملة خطأ */
    private fun start(c: Context, i: Intent): String? = try {
        c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        null
    } catch (_: ActivityNotFoundException) {
        "ما في تطبيق بيعمل هالشي"
    }

    private fun granted(c: Context, p: String) =
        ContextCompat.checkSelfPermission(c, p) == PackageManager.PERMISSION_GRANTED

    private suspend fun call(c: Context, to: String, speaker: Boolean): String? {
        val hit = Contacts.resolve(c, to) ?: return notFound(to)
        val uri = Uri.fromParts("tel", hit.number, null)
        if (!granted(c, Manifest.permission.CALL_PHONE)) return start(c, Intent(Intent.ACTION_DIAL, uri))
        try {
            val tm = c.getSystemService(android.telecom.TelecomManager::class.java)
            val extras = android.os.Bundle().apply {
                putBoolean(android.telecom.TelecomManager.EXTRA_START_CALL_WITH_SPEAKERPHONE, speaker)
            }
            tm.placeCall(uri, extras)
        } catch (_: Exception) {
            start(c, Intent(Intent.ACTION_CALL, uri)
                .putExtra(android.telecom.TelecomManager.EXTRA_START_CALL_WITH_SPEAKERPHONE, speaker))?.let { return it }
        }
        if (speaker) {
            delay(2500)
            SanadAccessibility.click(SPEAKER_LABELS)
        }
        return null
    }

    private val SPEAKER_LABELS = listOf("Hoparlör", "Speaker", "مكبر الصوت", "السماعة الخارجية", "Speakerphone")

    private fun notFound(to: String) =
        "ما لقيت $to بجهات الاتصال. فيك تضيف اسم خاص من إعدادات سند"

    private suspend fun whatsappCall(c: Context, to: String, video: Boolean, speaker: Boolean): String? {
        val name = Contacts.resolve(c, to)?.name ?: Contacts.alias(c, to)
        val id = Contacts.whatsappDataId(c, name, video) ?: return "ما لقيت $to على واتساب"
        val mime = if (video) "vnd.android.cursor.item/vnd.com.whatsapp.video.call"
        else "vnd.android.cursor.item/vnd.com.whatsapp.voip.call"
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(
            Uri.parse("content://com.android.contacts/data/$id"), mime
        ).setPackage("com.whatsapp")
        start(c, i)?.let { return it }
        // أحياناً واتساب بيسأل «اتصال؟» — منكبس تأكيد
        delay(1500)
        SanadAccessibility.click(listOf("Ara", "Call", "اتصال", "Görüntülü ara", "Video call", "مكالمة فيديو"))
        if (speaker && !video) {
            delay(2500)
            SanadAccessibility.click(SPEAKER_LABELS)
        }
        return null
    }

    private fun sms(c: Context, to: String, text: String): String? {
        val hit = Contacts.resolve(c, to) ?: return notFound(to)
        if (!granted(c, Manifest.permission.SEND_SMS)) {
            return start(c, Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(hit.number))).putExtra("sms_body", text))
        }
        val sm: SmsManager = if (Build.VERSION.SDK_INT >= 31) c.getSystemService(SmsManager::class.java) else legacySms()
        sm.sendMultipartTextMessage(hit.number, null, sm.divideMessage(text), null, null)
        return "بعتت الرسالة لـ ${hit.name}"
    }

    @Suppress("DEPRECATION")
    private fun legacySms(): SmsManager = SmsManager.getDefault()

    private fun whatsapp(c: Context, to: String, text: String): String? {
        val hit = Contacts.resolve(c, to) ?: return notFound(to)
        val num = Contacts.intl(hit.number)
        val uri = Uri.parse("https://api.whatsapp.com/send?phone=$num&text=" + Uri.encode(text))
        if (text.isNotBlank()) SanadAccessibility.whatsappSendAt = System.currentTimeMillis()
        val pkg = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull { installed(c, it) }
        val i = Intent(Intent.ACTION_VIEW, uri)
        if (pkg != null) i.setPackage(pkg)
        start(c, i)?.let { return it }
        return if (text.isNotBlank() && !SanadAccessibility.enabled())
            "فتحتلك المحادثة، اكبس إرسال. ولو فعّلت إمكانية الوصول ببعتها أنا"
        else null
    }

    private fun installed(c: Context, pkg: String) = try {
        c.packageManager.getPackageInfo(pkg, 0); true
    } catch (_: Exception) { false }

    private val appAliases = mapOf(
        "جوجل" to "google", "غوغل" to "google", "قوقل" to "google", "واتساب" to "whatsapp", "واتس" to "whatsapp",
        "يوتيوب" to "youtube", "انستغرام" to "instagram", "انستا" to "instagram", "انستقرام" to "instagram",
        "فيسبوك" to "facebook", "فيس" to "facebook", "تيك توك" to "tiktok", "تيكتوك" to "tiktok",
        "كروم" to "chrome", "خرايط" to "maps", "خرائط" to "maps", "الخرايط" to "maps", "كاميرا" to "camera",
        "الكاميرا" to "camera", "صور" to "photos", "الصور" to "photos", "المعرض" to "gallery", "رسائل" to "messages",
        "الرسائل" to "messages", "تلغرام" to "telegram", "تيليجرام" to "telegram", "سناب" to "snapchat",
        "سناب شات" to "snapchat", "حاسبه" to "calculator", "الحاسبه" to "calculator", "تقويم" to "calendar",
        "بلاي" to "vending", "متجر بلاي" to "vending", "جيميل" to "gmail", "سبوتيفاي" to "spotify",
        "نتفليكس" to "netflix", "الساعه" to "clock", "الهاتف" to "dialer", "تويتر" to "twitter", "اكس" to "twitter",
        "ديسكورد" to "discord", "شات جي بي تي" to "chatgpt", "تريندول" to "trendyol", "كلود" to "claude"
    )

    fun findApp(c: Context, names0: List<String>): String? {
        val names = names0.flatMap { n -> listOfNotNull(n, appAliases[Brain.norm(n)]) }
        val pm = c.packageManager
        val apps = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
        ).map { it.activityInfo.packageName to Brain.norm(it.loadLabel(pm).toString()) }
        for (raw in names) {
            val q = Brain.norm(raw)
            if (q.isBlank()) continue
            apps.firstOrNull { it.second == q }?.let { return it.first }
            apps.firstOrNull { it.second.contains(q) || (q.contains(it.second) && it.second.length >= 3) }?.let { return it.first }
            val qp = q.replace(" ", "")
            apps.firstOrNull { it.first.lowercase().contains(qp) }?.let { return it.first }
        }
        return null
    }

    private fun openApp(c: Context, names: List<String>): String? {
        val pkg = findApp(c, names) ?: return "ما لقيت تطبيق ${names.firstOrNull() ?: ""}"
        val i = c.packageManager.getLaunchIntentForPackage(pkg) ?: return "ما قدرت افتحه"
        return start(c, i)
    }

    private fun openSettings(c: Context, page: String, app: String): String? {
        if (page == "app_details" || (app.isNotBlank() && page.isBlank())) {
            val pkg = findApp(c, listOf(app)) ?: return "ما لقيت التطبيق"
            return start(c, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")))
        }
        val action = when (page) {
            "wifi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "developer" -> Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
            "display" -> Settings.ACTION_DISPLAY_SETTINGS
            "sound" -> Settings.ACTION_SOUND_SETTINGS
            "battery" -> Intent.ACTION_POWER_USAGE_SUMMARY
            "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "apps" -> Settings.ACTION_APPLICATION_SETTINGS
            "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            "security" -> Settings.ACTION_SECURITY_SETTINGS
            "date" -> Settings.ACTION_DATE_SETTINGS
            "language" -> Settings.ACTION_LOCALE_SETTINGS
            "storage" -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS
            "nfc" -> Settings.ACTION_NFC_SETTINGS
            "mobile_data" -> Settings.ACTION_DATA_ROAMING_SETTINGS
            "airplane" -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
            "vpn" -> Settings.ACTION_VPN_SETTINGS
            "about" -> Settings.ACTION_DEVICE_INFO_SETTINGS
            "default_apps" -> Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS
            "hotspot" -> Settings.ACTION_WIRELESS_SETTINGS
            "notifications" -> if (Build.VERSION.SDK_INT >= 26) "android.settings.NOTIFICATION_SETTINGS" else Settings.ACTION_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        val r = start(c, Intent(action))
        if (r != null && action != Settings.ACTION_SETTINGS) return start(c, Intent(Settings.ACTION_SETTINGS))
        if (page == "developer" && r == null) {
            val on = Settings.Global.getInt(c.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
            if (!on) return "خيارات المطوّر مسكّرة. لتفتحها روح على حول الهاتف واكبس على رقم الإصدار سبع مرات"
        }
        return r
    }

    private fun torch(c: Context, on: Boolean): String? {
        val cm = c.getSystemService(CameraManager::class.java) ?: return "ما في كشاف"
        val id = cm.cameraIdList.firstOrNull {
            cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return "ما في كشاف بهالجهاز"
        cm.setTorchMode(id, on)
        return null
    }

    private fun volume(c: Context, a: JSONObject): String? {
        val am = c.getSystemService(AudioManager::class.java) ?: return null
        val s = AudioManager.STREAM_MUSIC
        when (a.optString("change")) {
            "up" -> am.adjustStreamVolume(s, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            "down" -> am.adjustStreamVolume(s, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            "mute" -> am.adjustStreamVolume(s, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
            else -> {
                val lvl = a.optInt("level", 50).coerceIn(0, 100)
                am.setStreamVolume(s, am.getStreamMaxVolume(s) * lvl / 100, AudioManager.FLAG_SHOW_UI)
            }
        }
        return null
    }

    private fun brightness(c: Context, level: Int): String? {
        if (!Settings.System.canWrite(c)) {
            start(c, Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + c.packageName)))
            return "لازم تسمحلي بتعديل إعدادات النظام مرة وحدة"
        }
        Settings.System.putInt(c.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        Settings.System.putInt(c.contentResolver, Settings.System.SCREEN_BRIGHTNESS, (level.coerceIn(0, 100) * 255 / 100).coerceAtLeast(5))
        return null
    }

    private fun alarm(c: Context, a: JSONObject): String? = start(
        c, Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, a.optInt("hour", 7))
            .putExtra(AlarmClock.EXTRA_MINUTES, a.optInt("minute", 0))
            .putExtra(AlarmClock.EXTRA_MESSAGE, a.optString("label", "سند"))
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
    )

    private fun timer(c: Context, a: JSONObject): String? = start(
        c, Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, a.optInt("seconds", 60))
            .putExtra(AlarmClock.EXTRA_MESSAGE, a.optString("label", "سند"))
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
    )

    private fun reminder(c: Context, a: JSONObject): String? {
        val cal = Calendar.getInstance()
        val at = a.optString("at")
        if (at.matches(Regex("\\d{1,2}:\\d{2}"))) {
            val (h, m) = at.split(":").map { it.toInt() }
            cal.set(Calendar.HOUR_OF_DAY, h)
            cal.set(Calendar.MINUTE, m)
            cal.set(Calendar.SECOND, 0)
            if (cal.timeInMillis <= System.currentTimeMillis()) cal.add(Calendar.DAY_OF_MONTH, 1)
        } else {
            cal.add(Calendar.MINUTE, a.optInt("in_minutes", 10))
        }
        val text = a.optString("text", "تذكير")
        val pi = PendingIntent.getBroadcast(
            c, (System.currentTimeMillis() % 100000).toInt(),
            Intent(c, ReminderReceiver::class.java).putExtra("text", text),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val am = c.getSystemService(AlarmManager::class.java)
        if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi)
        } else {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi)
        }
        return null
    }

    private fun playMusic(c: Context, q: String): String? {
        val i = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
            .putExtra(SearchManager.QUERY, q)
            .putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
        return start(c, i)?.let {
            start(c, Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q))))
        }
    }
}
