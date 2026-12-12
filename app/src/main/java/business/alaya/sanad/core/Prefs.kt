package business.alaya.sanad.core

import android.content.Context

object Prefs {
    const val WAKE_EMB = "wake_emb"
    const val VOICE_EMB = "voice_emb"

    private fun sp(c: Context) = c.getSharedPreferences("sanad", Context.MODE_PRIVATE)

    fun emb(c: Context, key: String): FloatArray? =
        sp(c).getString(key, null)
            ?.split(',')
            ?.mapNotNull { it.toFloatOrNull() }
            ?.toFloatArray()
            ?.takeIf { it.isNotEmpty() }

    fun setEmb(c: Context, key: String, v: FloatArray) =
        sp(c).edit().putString(key, v.joinToString(",")).apply()

    fun str(c: Context, key: String, def: String): String = sp(c).getString(key, def) ?: def
    fun setStr(c: Context, key: String, v: String) = sp(c).edit().putString(key, v).apply()
    fun bool(c: Context, key: String, def: Boolean) = sp(c).getBoolean(key, def)
    fun setBool(c: Context, key: String, v: Boolean) = sp(c).edit().putBoolean(key, v).apply()
    fun int(c: Context, key: String, def: Int) = sp(c).getInt(key, def)
    fun setInt(c: Context, key: String, v: Int) = sp(c).edit().putInt(key, v).apply()

    fun lang(c: Context) = str(c, "lang", "ar-SY")

    /** 0..100 — كل ما زاد الرقم كل ما صار أدق برفض الأصوات الغريبة */
    fun strictness(c: Context) = int(c, "strict", 50)
    private fun adj(c: Context) = (strictness(c) - 50) / 100f * 0.2f
    /** الحد محسوب من صوتك انت وقت التسجيل */
    fun wakeThreshold(c: Context) = sp(c).getFloat("thr_wake", 0.35f) + adj(c)
    fun voiceThreshold(c: Context) = sp(c).getFloat("thr_voice", 0.28f) + adj(c)
    fun setFloat(c: Context, key: String, v: Float) = sp(c).edit().putFloat(key, v).apply()

    fun fingerprint(c: Context) = bool(c, "fp", true)
    fun announceReject(c: Context) = bool(c, "announce", true)
    fun listening(c: Context) = bool(c, "listen", false)
    fun geminiKey(c: Context) = str(c, "gemini", "").trim()

    fun enrolled(c: Context) = emb(c, WAKE_EMB) != null && emb(c, VOICE_EMB) != null &&
        java.io.File(c.filesDir, "wake_templates.bin").exists()
}
