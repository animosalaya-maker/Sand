package business.alaya.sanad.services

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import business.alaya.sanad.R
import business.alaya.sanad.SanadApp

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        val text = intent.getStringExtra("text") ?: "تذكير"
        if (ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED && android.os.Build.VERSION.SDK_INT >= 33
        ) return
        val n = NotificationCompat.Builder(c, SanadApp.CH_REMIND)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("تذكير من سند")
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(c).notify((System.currentTimeMillis() % 100000).toInt(), n)
    }
}
