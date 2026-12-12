package business.alaya.sanad.brain

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import androidx.core.content.ContextCompat

object Contacts {
    data class Hit(val name: String, val number: String)

    fun resolve(c: Context, who: String): Hit? {
        val digits = who.filter { it.isDigit() || it == '+' }
        if (digits.count { it.isDigit() } >= 6) return Hit(who, digits)
        if (ContextCompat.checkSelfPermission(c, Manifest.permission.READ_CONTACTS) !=
            PackageManager.PERMISSION_GRANTED
        ) return null
        val q = Brain.norm(who)
        if (q.isBlank()) return null
        val qTokens = q.split(' ').filter { it.isNotBlank() }
        var best: Hit? = null
        var bestScore = 0
        c.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            ),
            null, null, null
        )?.use { cur ->
            while (cur.moveToNext()) {
                val name = cur.getString(0) ?: continue
                val num = cur.getString(1) ?: continue
                val n = Brain.norm(name)
                val score = when {
                    n == q -> 100
                    n.startsWith(q) -> 80
                    n.contains(q) -> 60
                    q.contains(n) && n.length >= 3 -> 50
                    else -> qTokens.count { t -> t.length >= 2 && n.contains(t) } * 20
                }
                if (score > bestScore) {
                    bestScore = score
                    best = Hit(name, num)
                }
            }
        }
        return if (bestScore >= 20) best else null
    }

    /** رقم دولي لواتساب (الأرقام التركية بتبلش بـ 90) */
    fun intl(n: String): String {
        val d = n.filter { it.isDigit() }
        return when {
            n.trim().startsWith("+") -> d
            d.startsWith("00") -> d.drop(2)
            d.startsWith("0") && d.length == 11 -> "90" + d.drop(1)
            d.length == 10 && d.startsWith("5") -> "90$d"
            else -> d
        }
    }
}
