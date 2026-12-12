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
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.StorageService
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** خدمة بتضل تسمع «يا سند» حتى والشاشة مطفية */
class WakeWordService : Service() {

    companion object {
        private const val ACTION_STOP = "business.alaya.sanad.STOP"
        @Volatile var running = false
            private set
        private val holds = AtomicInteger(0)
        private val WAKE = Regex("ya sanat")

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
    private var model: Model? = null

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
        if (worker == null) loadModel()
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
            .setContentText("قول «يا سند» وبعدها الأمر")
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, "إيقاف", stop)
            .build()
    }

    private fun loadModel() {
        worker = Thread {}
        StorageService.unpack(this, "model-tr", "model",
            { m ->
                model = m
                worker = thread(name = "sanad-wake") { loop(m) }
            },
            { e ->
                Logbook.add("ما قدرت حمّل موديل النداء: ${e.message}")
                worker = null
            })
    }

    private fun loop(m: Model) {
        val grammar = "[\"ya sanat\", \"[unk]\"]"
        val rec = Recognizer(m, Audio.RATE.toFloat(), grammar)
        val ring = ShortRing(Audio.RATE * 3)
        val buf = ShortArray(1600)
        var ar: AudioRecord? = null
        Logbook.add("سند جاهز — قول «يا سند»")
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
                    rec.reset()
                    ar = cur
                }
                val n = cur.read(buf, 0, buf.size)
                if (n < 0) {
                    cur.release()
                    ar = null
                    continue
                }
                if (n == 0) continue
                ring.write(buf, n)
                val isFinal = rec.acceptWaveForm(buf, n)
                val txt = if (isFinal) JSONObject(rec.result).optString("text")
                else JSONObject(rec.partialResult).optString("partial")
                if (WAKE.containsMatchIn(txt)) {
                    rec.reset()
                    onWake(cur, ring)
                }
            }
        } catch (e: Exception) {
            Logbook.add("خطأ بخدمة النداء: ${e.message}")
        } finally {
            ar?.let {
                try { it.stop() } catch (_: Exception) {}
                it.release()
            }
            rec.close()
            worker = null
        }
    }

    private fun onWake(ar: AudioRecord, ring: ShortRing) {
        busy = true
        val wakeAudio = ring.last(Audio.RATE * 2)
        // إذا كمّل حكي بعد «يا سند» منسجّل الأمر مباشرة
        val cmd = if (Build.VERSION.SDK_INT >= 33) {
            Audio.recordUtterance(
                ar, preRoll = ring.last(Audio.RATE * 3 / 10),
                waitMs = 1500, maxMs = 9000, silenceMs = 900
            )
        } else null
        Pipeline.onWake(applicationContext, wakeAudio, cmd) { busy = false }
    }
}
