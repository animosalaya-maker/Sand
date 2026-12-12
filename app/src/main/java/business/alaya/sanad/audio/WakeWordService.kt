package business.alaya.sanad.audio

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioRecord
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import business.alaya.sanad.R
import business.alaya.sanad.SanadApp
import business.alaya.sanad.core.Logbook
import business.alaya.sanad.core.Pipeline
import business.alaya.sanad.ui.MainActivity
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** خدمة بتضل تسمع «يا سند» حتى والشاشة مطفية */
class WakeWordService : Service() {

    companion object {
        private const val ACTION_STOP = "business.alaya.sanad.STOP"
        @Volatile var running = false
            private set
        private val holds = AtomicInteger(0)

        fun start(c: Context) {
            ContextCompat.startForegroundService(c, Intent(c, WakeWordService::class.java))
        }

        fun stop(c: Context) {
            c.startService(Intent(c, WakeWordService::class.java).setAction(ACTION_STOP))
        }

        /** بيوقف المايك مؤقتاً لحتى شاشة تانية تستعمله */
        fun hold() { holds.incrementAndGet() }
        fun release() { if (holds.decrementAndGet() < 0) holds.set(0) }
    }

    @Volatile private var stopFlag = false
    @Volatile private var busy = false
    private var worker: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopFlag = true
            running = false
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val type = if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        try {
            ServiceCompat.startForeground(this, 7, notification(), type)
        } catch (e: Exception) {
            Logbook.add("ما قدرت شغّل خدمة النداء: ${e.message}")
            stopSelf()
            return START_NOT_STICKY
        }
        running = true
        stopFlag = false
        if (worker == null) worker = thread(name = "sanad-wake") { loop() }
        return START_STICKY
    }

    override fun onDestroy() {
        stopFlag = true
        running = false
        super.onDestroy()
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, WakeWordService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, SanadApp.CH_LISTEN)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("سند عم يسمعك")
            .setContentText("قول «يا سند» واستنى التيت")
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, "إيقاف", stop)
            .build()
    }

    private fun loop() {
        val detector = try {
            SpeakerVerifier.get(applicationContext)
            WakeDetector(applicationContext)
        } catch (e: Exception) {
            Logbook.add("مشكلة بموديلات الصوت: ${e.message}")
            worker = null
            return
        }
        if (!detector.ready) {
            Logbook.add("لازم تسجّل بصمة صوتك من جديد لحتى يتعلّم «يا سند»")
            worker = null
            return
        }
        val ring = ShortRing(Audio.RATE * 3)
        val buf = ShortArray(WakeModel.CHUNK)
        var ar: AudioRecord? = null
        Logbook.add("سند جاهز — قول «يا سند» واستنى التيت")
        try {
            while (!stopFlag) {
                if (busy || holds.get() > 0) {
                    val old = ar
                    if (old != null) {
                        try { old.stop() } catch (_: Exception) {}
                        old.release()
                        ar = null
                    }
                    Thread.sleep(150)
                    continue
                }
                var cur = ar
                if (cur == null) {
                    cur = Audio.newRecord()
                    if (cur.state != AudioRecord.STATE_INITIALIZED) {
                        cur.release()
                        Thread.sleep(1000)
                        continue
                    }
                    cur.startRecording()
                    detector.reset()
                    ar = cur
                }
                // منقرا 80 ملي ثانية كاملة
                var got = 0
                while (got < buf.size) {
                    val n = cur.read(buf, got, buf.size - got)
                    if (n < 0) break
                    got += n
                }
                if (got < buf.size) {
                    cur.release()
                    ar = null
                    continue
                }
                ring.write(buf, buf.size)
                if (detector.feed(buf)) {
                    busy = true
                    val wakeAudio = ring.last(Audio.RATE * 2)
                    Pipeline.onWake(applicationContext, wakeAudio, null) { busy = false }
                }
            }
        } catch (e: Exception) {
            Logbook.add("خطأ بخدمة النداء: ${e.message}")
        } finally {
            ar?.let {
                try { it.stop() } catch (_: Exception) {}
                it.release()
            }
            worker = null
        }
    }
}
