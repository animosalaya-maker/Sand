package business.alaya.sanad.brain

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import androidx.core.content.ContextCompat
import business.alaya.sanad.core.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder
import kotlin.math.roundToInt

/** الطقس من Open-Meteo (مجاني بدون مفتاح) */
object Weather {
    suspend fun report(c: Context, city: String): String = withContext(Dispatchers.IO) {
        var lat = 41.01
        var lon = 28.97
        var place = "إسطنبول"
        if (city.isNotBlank()) {
            val g = JSONObject(
                Http.get(
                    "https://geocoding-api.open-meteo.com/v1/search?count=1&language=ar&name=" +
                        URLEncoder.encode(city, "UTF-8")
                )
            ).optJSONArray("results")?.optJSONObject(0)
            if (g != null) {
                lat = g.getDouble("latitude")
                lon = g.getDouble("longitude")
                place = g.optString("name", city)
            } else place = city
        } else {
            location(c)?.let {
                lat = it.first
                lon = it.second
                place = "منطقتك"
            }
        }
        val j = JSONObject(
            Http.get(
                "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                    "&current=temperature_2m,weather_code,wind_speed_10m" +
                    "&daily=temperature_2m_max,temperature_2m_min&timezone=auto&forecast_days=1"
            )
        )
        val cur = j.getJSONObject("current")
        val t = cur.getDouble("temperature_2m").roundToInt()
        val code = cur.getInt("weather_code")
        val d = j.getJSONObject("daily")
        val hi = d.getJSONArray("temperature_2m_max").getDouble(0).roundToInt()
        val lo = d.getJSONArray("temperature_2m_min").getDouble(0).roundToInt()
        "الطقس هلق ب$place ${describe(code)}، الحرارة $t درجة، العظمى اليوم $hi والصغرى $lo."
    }

    private fun describe(code: Int) = when (code) {
        0 -> "صافي"
        1, 2 -> "فيه شوية غيوم"
        3 -> "غايم"
        45, 48 -> "فيه ضباب"
        in 51..57 -> "فيه رذاذ"
        in 61..67 -> "ماطر"
        in 71..77 -> "عم تتلج"
        in 80..82 -> "فيه زخات مطر"
        in 85..86 -> "فيه زخات تلج"
        in 95..99 -> "فيه عواصف رعدية"
        else -> "متقلب"
    }

    @SuppressLint("MissingPermission")
    private fun location(c: Context): Pair<Double, Double>? {
        if (ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_COARSE_LOCATION) !=
            PackageManager.PERMISSION_GRANTED
        ) return null
        val lm = c.getSystemService(LocationManager::class.java) ?: return null
        for (p in listOf(LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER, LocationManager.GPS_PROVIDER)) {
            try {
                lm.getLastKnownLocation(p)?.let { return it.latitude to it.longitude }
            } catch (_: Exception) {
            }
        }
        return null
    }
}
