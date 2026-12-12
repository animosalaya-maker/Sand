package business.alaya.sanad.audio

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import java.nio.FloatBuffer
import kotlin.math.sqrt

/** بصمة الصوت: بيحوّل الصوت لرقم مميز وبيقارنه مع صوت صاحب الجهاز */
class SpeakerVerifier private constructor(ctx: Context) {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession =
        env.createSession(ctx.assets.open("speaker.onnx").use { it.readBytes() }, OrtSession.SessionOptions())

    @Synchronized
    fun embed(samples: ShortArray): FloatArray? {
        val feats = Fbank.compute(samples)
        if (feats.size < 30) return null
        val t = feats.size
        val fb = FloatBuffer.allocate(t * 80)
        feats.forEach { fb.put(it) }
        fb.rewind()
        val name = session.inputNames.iterator().next()
        OnnxTensor.createTensor(env, fb, longArrayOf(1, t.toLong(), 80)).use { tensor ->
            session.run(mapOf(name to tensor)).use { res ->
                val v = res.get(0).value
                val arr: FloatArray = when (v) {
                    is Array<*> -> v[0] as? FloatArray ?: return null
                    is FloatArray -> v
                    else -> return null
                }
                return normalize(arr)
            }
        }
    }

    /** -1 إذا ما في صوت كافي */
    fun score(samples: ShortArray, ref: FloatArray): Float {
        val e = embed(Audio.trim(samples)) ?: return -1f
        return cosine(e, ref)
    }

    companion object {
        @Volatile private var inst: SpeakerVerifier? = null

        fun get(c: Context): SpeakerVerifier =
            inst ?: synchronized(this) {
                inst ?: SpeakerVerifier(c.applicationContext).also { inst = it }
            }

        fun normalize(a: FloatArray): FloatArray {
            var s = 0.0
            for (x in a) s += x * x
            val n = sqrt(s).toFloat().coerceAtLeast(1e-6f)
            return FloatArray(a.size) { a[it] / n }
        }

        fun cosine(a: FloatArray, b: FloatArray): Float {
            if (a.size != b.size) return -1f
            var s = 0f
            for (i in a.indices) s += a[i] * b[i]
            return s
        }

        fun mean(list: List<FloatArray>): FloatArray {
            val out = FloatArray(list.first().size)
            list.forEach { e -> for (i in out.indices) out[i] += e[i] }
            return normalize(out)
        }
    }
}
