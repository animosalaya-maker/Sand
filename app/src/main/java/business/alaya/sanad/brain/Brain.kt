package business.alaya.sanad.brain

import android.content.Context
import business.alaya.sanad.core.Http
import business.alaya.sanad.core.Logbook
import business.alaya.sanad.core.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Plan(val say: String, val actions: List<JSONObject>)

fun obj(vararg kv: Pair<String, Any?>) = JSONObject().apply { kv.forEach { put(it.first, it.second) } }

/** عقل سند: بيفهم شو بدك وبيقرر شو يعمل */
object Brain {
    private val history = ArrayDeque<Pair<String, String>>()

    fun norm(s: String): String = s.lowercase(Locale.ROOT)
        .replace(Regex("[ً-ْـ]"), "")
        .replace(Regex("[أإآٱ]"), "ا")
        .replace('ة', 'ه')
        .replace('ى', 'ي')
        .replace(Regex("\\s+"), " ")
        .trim()

    private val wakeWords = Regex("^\\s*(يا\\s*)?(سند|سنده|sanad|sanat)[\\s،,.!]*", RegexOption.IGNORE_CASE)

    fun stripWake(s: String) = s.replace(wakeWords, "").trim()

    suspend fun think(c: Context, raw: String): Plan {
        val text = stripWake(raw).ifBlank { raw }
        quick(c, text)?.let { return it }
        val reply = try {
            withContext(Dispatchers.IO) { llm(c, text) }
        } catch (e: Exception) {
            Logbook.add("الذكاء الاصطناعي ما رد: ${e.message?.take(80)}")
            null
        }
        val plan = reply?.let { parse(it) } ?: fallback(text)
        history.addLast(text to plan.say)
        while (history.size > 6) history.removeFirst()
        return plan
    }

    /** أوامر سريعة بدون إنترنت */
    private fun quick(c: Context, text: String): Plan? {
        val n = norm(text)
        fun settings(page: String) = Plan("حاضر", listOf(obj("type" to "open_settings", "page" to page)))
        if (Regex("خيارات المطور|اعدادات المطور|developer|gelistirici|geliştirici").containsMatchIn(n)) return settings("developer")
        if (Regex("^(افتح|افتحلي|فوت|فوتني)?\\s*(ع|على|عال)?\\s*(ال)?(اعدادات|ayarlar)( الواي فاي| wifi)?$").matches(n))
            return settings(if (n.contains("واي") || n.contains("wifi")) "wifi" else "main")
        if (Regex("(كم الساعه|الساعه كم|قديش الساعه|saat kac|saat kaç)").containsMatchIn(n)) {
            val t = java.text.SimpleDateFormat("h:mm", Locale.US).format(java.util.Date())
            return Plan("الساعة $t", emptyList())
        }
        // «افتح واتساب واتصل على زوجتي فيديو» ← منبلّش من كلمة اتصل
        val ci = n.indexOf("اتصل")
        val nCall = if (ci > 0) n.substring(ci) else n
        Regex("^(اتصل|اتصلي|دق|دقي|رن|رني)\\s*(ب|على|علي|عل|ل)?\\s*(.+)$").find(nCall)?.let { m ->
            var who = m.groupValues[3]
            val wa = Regex("واتساب|واتس|whatsapp").containsMatchIn(n)
            val video = Regex("فيديو|video|görüntülü").containsMatchIn(n)
            who = who.replace(Regex("(ع|على|عال|بال|ب)?\\s*(ال)?(واتساب|واتس|whatsapp)|(اتصال)?\\s*(ال)?فيديو|سبيكر|بالسبيكر|مكالمه"), " ")
                .replace(Regex("\\s+"), " ").trim()
            if (who.isNotBlank()) {
                return if (wa || video) Plan(if (video) "عم اتصل فيديو" else "عم اتصل واتساب",
                    listOf(obj("type" to "whatsapp_call", "to" to who, "video" to video, "speaker" to true)))
                else Plan("عم اتصل", listOf(obj("type" to "call", "to" to who, "speaker" to true)))
            }
        }
        Regex("^(افتح|افتحلي|فتحلي|شغل|شغلي|aç)\\s+(.+)$").find(n)?.let { m ->
            val name = m.groupValues[2].removePrefix("ال").trim()
            if (Actions.findApp(c, listOf(m.groupValues[2], name)) != null)
                return Plan("حاضر", listOf(obj("type" to "open_app", "names" to JSONArray().put(m.groupValues[2]).put(name))))
        }
        if (Regex("كشاف|فلاش|ضو الكاميرا|fener|flaş|flash").containsMatchIn(n)) {
            val off = Regex("طفي|اطفي|سكر|بطل|وقف|kapat").containsMatchIn(n)
            return Plan(
                if (off) "طفيت الكشاف" else "شغلت الكشاف",
                listOf(obj("type" to "flashlight", "on" to !off))
            )
        }
        if (Regex("^(اسكت|اسكتي|خلص|بس|sus|dur)$").matches(n)) return Plan("", emptyList())
        if (Regex("^(ارجع|رجوع|رجعني|geri)$").matches(n))
            return Plan("", listOf(obj("type" to "global", "name" to "back")))
        if (Regex("^(الشاشه الرئيسيه|الرئيسيه|ana ekran)$").matches(n))
            return Plan("", listOf(obj("type" to "global", "name" to "home")))
        return null
    }

    /** إذا ما في إنترنت */
    private fun fallback(text: String): Plan {
        val n = norm(text)
        Regex("^(افتح|افتحلي|شغل|شغلي)\\s+(.+)$").find(n)?.let {
            val name = it.groupValues[2]
            return Plan("حاضر", listOf(obj("type" to "open_app", "names" to JSONArray().put(name))))
        }
        Regex("^(اتصل|دق|رن)\\s*(ب|على|علي|لـ|ل)?\\s*(.+)$").find(n)?.let {
            return Plan("عم اتصل", listOf(obj("type" to "call", "to" to it.groupValues[3])))
        }
        return Plan("ما قدرت افهم عليك هلق، تأكد من الإنترنت وجرّب كمان مرة", emptyList())
    }

    private fun parse(reply: String): Plan? {
        val s = reply.indexOf('{')
        val e = reply.lastIndexOf('}')
        if (s < 0 || e <= s) return Plan(reply.trim().take(300), emptyList())
        return try {
            val j = JSONObject(reply.substring(s, e + 1))
            val arr = j.optJSONArray("actions") ?: JSONArray()
            Plan(
                j.optString("say"),
                (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun llm(c: Context, text: String): String {
        val sys = systemPrompt()
        val key = Prefs.geminiKey(c)
        return if (key.isNotBlank()) gemini(key, sys, text) else pollinations(sys, text)
    }

    private fun pollinations(sys: String, text: String): String {
        val msgs = JSONArray().put(obj("role" to "system", "content" to sys))
        history.forEach { (u, a) ->
            msgs.put(obj("role" to "user", "content" to u))
            msgs.put(obj("role" to "assistant", "content" to obj("say" to a, "actions" to JSONArray()).toString()))
        }
        msgs.put(obj("role" to "user", "content" to text))
        val body = obj("model" to "openai", "messages" to msgs, "private" to true)
        val res = Http.post("https://text.pollinations.ai/openai", body.toString())
        return JSONObject(res).getJSONArray("choices").getJSONObject(0)
            .getJSONObject("message").getString("content")
    }

    private fun gemini(key: String, sys: String, text: String): String {
        val contents = JSONArray()
        history.forEach { (u, a) ->
            contents.put(obj("role" to "user", "parts" to JSONArray().put(obj("text" to u))))
            contents.put(obj("role" to "model", "parts" to JSONArray().put(obj("text" to obj("say" to a, "actions" to JSONArray()).toString()))))
        }
        contents.put(obj("role" to "user", "parts" to JSONArray().put(obj("text" to text))))
        val body = obj(
            "contents" to contents,
            "systemInstruction" to obj("parts" to JSONArray().put(obj("text" to sys))),
            "generationConfig" to obj("responseMimeType" to "application/json", "temperature" to 0.4)
        )
        val url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=" +
            URLEncoder.encode(key, "UTF-8")
        val res = Http.post(url, body.toString())
        return JSONObject(res).getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")
    }

    private fun systemPrompt(): String {
        val now = SimpleDateFormat("yyyy-MM-dd EEEE HH:mm", Locale.US).format(Date())
        val ui = Locale.getDefault().language
        return """
You are "Sanad" (سَنَد), a smart FEMALE voice assistant that lives on the owner's Android phone. The owner is Mahmoud, he lives in Istanbul, Turkey. Current time: $now. Phone UI language: $ui.
Reply with ONE JSON object only, no markdown, no extra text:
{"say": "<short spoken reply>", "actions": [ ... ]}

Rules:
- "say" is spoken aloud: 1-2 short sentences. If the user spoke Arabic, answer in Syrian (Levantine) Arabic dialect and talk about yourself in the feminine form (e.g. "حاضر، فتحتلك الواتساب"). If the user spoke Turkish, answer in Turkish. No emojis, no markdown.
- When the user asks you to DO something on the phone, put the needed actions in "actions" in order. For questions and chat, answer in "say" and leave actions empty.
- To change a setting that has no direct action, open the right settings page, add {"type":"wait","ms":1200}, then "click" with the label as it appears on screen. Give several alternative labels (Turkish, English, Arabic) because the phone UI language is "$ui".
- Contact names: keep them exactly as the user said them.
- For "what's on my screen / read notifications / messages" use read_notifications.
- Never invent results of actions (e.g. weather): the weather action speaks the real numbers itself, so "say" can be empty for it.

Available actions:
{"type":"call","to":"name or number","speaker":true}   (speaker is ON by default, the owner wants speakerphone)
{"type":"whatsapp_call","to":"name","video":false,"speaker":true}   (WhatsApp voice or video call)
{"type":"sms","to":"name or number","text":"message"}
{"type":"whatsapp","to":"name or number","text":"message"}
{"type":"open_app","names":["WhatsApp","واتساب"]}   (give English + local names)
{"type":"open_settings","page":"wifi|bluetooth|developer|display|sound|battery|location|apps|app_details|accessibility|security|date|language|storage|nfc|mobile_data|airplane|vpn|about|default_apps|notifications|hotspot|main","app":"only for app_details"}
{"type":"click","texts":["Wi-Fi","Kablosuz","واي فاي"]}
{"type":"type_text","text":"..."}
{"type":"scroll","dir":"down|up"}
{"type":"global","name":"back|home|recents|notifications|quick_settings|lock|screenshot|power_menu"}
{"type":"flashlight","on":true}
{"type":"volume","level":0-100}  or  {"type":"volume","change":"up|down|mute"}
{"type":"brightness","level":0-100}
{"type":"alarm","hour":7,"minute":30,"label":"..."}
{"type":"timer","seconds":300,"label":"..."}
{"type":"reminder","in_minutes":30,"text":"..."}  or  {"type":"reminder","at":"HH:mm","text":"..."}
{"type":"navigate","to":"destination"}
{"type":"maps_search","query":"..."}
{"type":"web_search","query":"..."}
{"type":"youtube","query":"..."}
{"type":"play_music","query":"..."}
{"type":"weather","city":"optional, empty = current location"}
{"type":"read_notifications","app":"optional app name"}
{"type":"wait","ms":1000}
""".trimIndent()
    }
}
