package business.alaya.sanad

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import business.alaya.sanad.core.Voice

class SanadApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_LISTEN, "سند عم يسمع", NotificationManager.IMPORTANCE_LOW)
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_REMIND, "تذكيرات سند", NotificationManager.IMPORTANCE_HIGH)
        )
        Voice.init(this)
    }

    companion object {
        const val CH_LISTEN = "listen"
        const val CH_REMIND = "remind"
    }
}
