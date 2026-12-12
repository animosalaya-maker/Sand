package business.alaya.sanad.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

object Audio {
    const val RATE = 16000

    @SuppressLint("MissingPermission")
    fun newRecord(): AudioRecord {
        val minBuf = AudioRecord.getMinBufferSize(
            RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        return AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(minBuf, RATE)
        )
    }

    fun rms(b: ShortArray, off: Int = 0, len: Int = b.size): Double {
        if (len <= 0) return 0.0
        var s = 0.0
        for (i in off until off + len) {
            val v = b[i].toDouble()
            s += v * v
        }
        return sqrt(s / len)
    }

    /** بيشيل السكوت من أول وآخر التسجيل */
    fun trim(a: ShortArray): ShortArray {
        val f = 320
        val n = a.size / f
        if (n < 3) return a
        val r = DoubleArray(n) { rms(a, it * f, f) }
        val peak = r.maxOrNull() ?: 0.0
        val thr = max(250.0, peak * 0.12)
        var s = r.indexOfFirst { it > thr }
        var e = r.indexOfLast { it > thr }
        if (s < 0) return ShortArray(0)
        s = max(0, s - 5)
        e = min(n - 1, e + 5)
        return a.copyOfRange(s * f, (e + 1) * f)
    }

    /**
     * بيقرا من مايك شغّال لحد ما الشخص يخلّص حكي.
     * بيرجع null إذا ما حدا حكي خلال waitMs.
     */
    fun recordUtterance(
        rec: AudioRecord,
        preRoll: ShortArray? = null,
        waitMs: Int = 5000,
        maxMs: Int = 9000,
        silenceMs: Int = 900,
        cancelled: () -> Boolean = { false },
        level: ((Float) -> Unit)? = null
    ): ShortArray? {
        val f = 320
        val buf = ShortArray(f)
        val out = ShortArrayBuilder()
        var noise = 300.0
        var started = false
        var speechRun = 0
        var silence = 0
        var t = 0
        val pre = ArrayDeque<ShortArray>()
        while (!cancelled()) {
            val n = rec.read(buf, 0, f)
            if (n < 0) return null
            if (n == 0) continue
            t += n * 1000 / RATE
            val r = rms(buf, 0, n)
            level?.invoke(min(1.0, r / 4000.0).toFloat())
            val chunk = buf.copyOf(n)
            if (!started) {
                if (t <= 500) noise = if (t <= 20) r else min(noise, r)
                noise = max(noise, 120.0)
                val thr = max(450.0, noise * 3.0)
                pre.addLast(chunk)
                if (pre.size > 15) pre.removeFirst()
                speechRun = if (r > thr) speechRun + 1 else 0
                if (speechRun >= 3) {
                    started = true
                    preRoll?.let { out.add(it, it.size) }
                    pre.forEach { out.add(it, it.size) }
                    pre.clear()
                } else if (t > waitMs) {
                    return null
                }
            } else {
                out.add(chunk, n)
                val thr = max(400.0, noise * 2.2)
                silence = if (r < thr) silence + n * 1000 / RATE else 0
                if (silence >= silenceMs || t > maxMs) break
            }
        }
        return if (out.size > 0) out.build() else null
    }
}

class ShortArrayBuilder {
    private var a = ShortArray(RATE_INIT)
    var size = 0
        private set

    fun add(b: ShortArray, n: Int) {
        if (size + n > a.size) a = a.copyOf(max(a.size * 2, size + n))
        System.arraycopy(b, 0, a, size, n)
        size += n
    }

    fun build(): ShortArray = a.copyOf(size)

    private companion object {
        const val RATE_INIT = 16000
    }
}

class ShortRing(cap: Int) {
    private val a = ShortArray(cap)
    private var pos = 0
    private var filled = 0

    @Synchronized
    fun write(b: ShortArray, n: Int) {
        for (i in 0 until n) {
            a[pos] = b[i]
            pos = (pos + 1) % a.size
        }
        filled = min(a.size, filled + n)
    }

    @Synchronized
    fun last(n0: Int): ShortArray {
        val n = min(n0, filled)
        val out = ShortArray(n)
        var p = (pos - n + a.size) % a.size
        for (i in 0 until n) {
            out[i] = a[p]
            p = (p + 1) % a.size
        }
        return out
    }
}
