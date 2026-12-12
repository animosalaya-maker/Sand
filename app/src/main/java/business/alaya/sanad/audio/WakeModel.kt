package business.alaya.sanad.audio

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.min
import kotlin.math.sqrt

/**
 * كلمة النداء «يا سند» — بيستعمل موديلات openWakeWord المجانية (mel + embedding)
 * وبيقارن مع تسجيلات صوتك انت لكلمة «يا سند» (بدون تدريب وبدون نت).
 */
class WakeModel private constructor(ctx: Context) {
    private val env = OrtEnvironment.getEnvironment()
    private val mel: OrtSession = load(ctx, "oww_mel.onnx")
    private val emb: OrtSession = load(ctx, "oww_emb.onnx")

    private fun load(c: Context, name: String) =
        env.createSession(c.assets.open(name).use { it.readBytes() }, OrtSession.SessionOptions())

    @Synchronized
    fun melFrames(samples: FloatArray): List<FloatArray> {
        val name = mel.inputNames.iterator().next()
        OnnxTensor.createTensor(env, FloatBuffer.wrap(samples), longArrayOf(1, samples.size.toLong())).use { t ->
            mel.run(mapOf(name to t)).use { r ->
                val fb = (r.get(0) as OnnxTensor).floatBuffer
                val all = FloatArray(fb.remaining())
                fb.get(all)
                val frames = all.size / 32
                return List(frames) { f -> FloatArray(32) { all[f * 32 + it] / 10f + 2f } }
            }
        }
    }

    @Synchronized
    fun embed(window: List<FloatArray>): FloatArray {
        val buf = FloatBuffer.allocate(76 * 32)
        window.forEach { buf.put(it) }
        buf.rewind()
        val name = emb.inputNames.iterator().next()
        OnnxTensor.createTensor(env, buf, longArrayOf(1, 76, 32, 1)).use { t ->
            emb.run(mapOf(name to t)).use { r ->
                val fb = (r.get(0) as OnnxTensor).floatBuffer
                val out = FloatArray(fb.remaining())
                fb.get(out)
                return out
            }
        }
    }

    /** بيطلع ميزات الصوت بنفس طريقة السماع المباشر */
    fun clip(audio: ShortArray): List<FloatArray> {
        val s = Stream(this)
        val out = mutableListOf<FloatArray>()
        var i = 0
        while (i + CHUNK <= audio.size) {
            s.feed(audio, i)?.let { out.add(it) }
            i += CHUNK
        }
        return out
    }

    /** ميزات مباشرة: كل 80 ملي ثانية رقم جديد */
    class Stream(private val m: WakeModel) {
        private val tail = FloatArray(480)
        private val melBuf = ArrayDeque<FloatArray>()

        fun feed(src: ShortArray, off: Int = 0): FloatArray? {
            val x = FloatArray(480 + CHUNK)
            System.arraycopy(tail, 0, x, 0, 480)
            for (k in 0 until CHUNK) x[480 + k] = src[off + k].toFloat()
            System.arraycopy(x, CHUNK, tail, 0, 480)
            m.melFrames(x).forEach { melBuf.addLast(it) }
            while (melBuf.size > 76) melBuf.removeFirst()
            if (melBuf.size < 76) return null
            return m.embed(melBuf.toList())
        }

        fun reset() {
            java.util.Arrays.fill(tail, 0f)
            melBuf.clear()
        }
    }

    companion object {
        const val CHUNK = 1280

        @Volatile private var inst: WakeModel? = null
        fun get(c: Context): WakeModel =
            inst ?: synchronized(this) { inst ?: WakeModel(c.applicationContext).also { inst = it } }

        private fun cosDist(a: FloatArray, b: FloatArray): Float {
            var d = 0f; var na = 0f; var nb = 0f
            for (i in a.indices) { d += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i] }
            return 1f - d / (sqrt(na) * sqrt(nb) + 1e-6f)
        }

        /** مسافة DTW: قديش المقطع q بيشبه القالب t (كل ما صغرت كل ما أشبه) */
        fun dtw(t: List<FloatArray>, q: List<FloatArray>): Float {
            val m = t.size
            val n = q.size
            if (m == 0 || n == 0) return 9f
            val inf = Float.MAX_VALUE / 4
            var prev = FloatArray(n) { cosDist(t[0], q[it]) }
            for (i in 1 until m) {
                val cur = FloatArray(n)
                for (j in 0 until n) {
                    val c = cosDist(t[i], q[j])
                    var best = prev[j]
                    if (j > 0) best = min(best, min(cur[j - 1], prev[j - 1]))
                    cur[j] = if (best >= inf) inf else c + best
                }
                prev = cur
            }
            return (prev.minOrNull() ?: inf) / m
        }

        // تخزين القوالب
        fun file(c: Context) = File(c.filesDir, "wake_templates.bin")

        fun save(c: Context, templates: List<List<FloatArray>>, threshold: Float) {
            DataOutputStream(file(c).outputStream().buffered()).use { o ->
                o.writeFloat(threshold)
                o.writeInt(templates.size)
                templates.forEach { t ->
                    o.writeInt(t.size)
                    t.forEach { v -> o.writeInt(v.size); v.forEach { o.writeFloat(it) } }
                }
            }
        }

        fun loadTemplates(c: Context): Pair<List<List<FloatArray>>, Float>? {
            val f = file(c)
            if (!f.exists()) return null
            return try {
                DataInputStream(f.inputStream().buffered()).use { i ->
                    val thr = i.readFloat()
                    val n = i.readInt()
                    val ts = List(n) {
                        val len = i.readInt()
                        List(len) { FloatArray(i.readInt()) { i.readFloat() } }
                    }
                    ts to thr
                }
            } catch (_: Exception) {
                null
            }
        }

        /**
         * بيحسب حد القبول من تسجيلاتك: لازم «يا سند» تشبه بعضها،
         * والجملة العادية (بدون «يا سند») ما تشبهها.
         */
        fun calibrate(templates: List<List<FloatArray>>, negatives: List<List<FloatArray>>): Float {
            val intra = mutableListOf<Float>()
            for (i in templates.indices) for (j in templates.indices) if (i != j) intra.add(dtw(templates[i], templates[j]))
            val intraMax = intra.maxOrNull() ?: 0.3f
            var thr = intraMax * 1.25f
            val neg = negatives.flatMap { n -> templates.map { dtw(it, n) } }.minOrNull()
            if (neg != null && neg > intraMax) thr = min(thr, intraMax + (neg - intraMax) * 0.6f)
            return thr.coerceIn(0.05f, 0.6f)
        }
    }
}

/** بيقرر إذا سمع «يا سند» */
class WakeDetector(private val c: Context) {
    private val model = WakeModel.get(c)
    private val stream = WakeModel.Stream(model)
    private val data = WakeModel.loadTemplates(c)
    private val templates = data?.first ?: emptyList()
    private val baseThr = data?.second ?: 0f
    private val window = ArrayDeque<FloatArray>()
    private val maxLen = (templates.maxOfOrNull { it.size } ?: 16) + 4
    private var cooldown = 0
    var lastScore = 9f
        private set

    val ready get() = templates.isNotEmpty()

    /** chunk لازم يكون 1280 عينة */
    fun feed(chunk: ShortArray): Boolean {
        val e = stream.feed(chunk) ?: return false
        window.addLast(e)
        while (window.size > maxLen) window.removeFirst()
        if (cooldown > 0) { cooldown--; return false }
        if (!ready || window.size < maxLen - 2) return false
        val q = window.toList()
        var best = 9f
        for (t in templates) best = min(best, WakeModel.dtw(t, q))
        lastScore = best
        val sens = business.alaya.sanad.core.Prefs.int(c, "wake_sens", 50)
        val thr = baseThr * (0.8f + sens / 100f * 0.4f)
        if (best <= thr) {
            cooldown = 15
            window.clear()
            return true
        }
        return false
    }

    fun reset() {
        stream.reset()
        window.clear()
    }
}
