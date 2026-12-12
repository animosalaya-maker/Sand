package business.alaya.sanad.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/** ميزات الصوت (80 فلتر mel) اللي بيحتاجها موديل بصمة الصوت */
object Fbank {
    private const val N_MEL = 80
    private const val N_FFT = 512
    private const val FRAME = 400
    private const val SHIFT = 160

    private val window = DoubleArray(FRAME) { i ->
        (0.5 - 0.5 * cos(2 * PI * i / (FRAME - 1))).pow(0.85)
    }

    private val bins: Array<DoubleArray> by lazy {
        fun mel(f: Double) = 1127.0 * ln(1.0 + f / 700.0)
        val lo = mel(20.0)
        val hi = mel(8000.0)
        val d = (hi - lo) / (N_MEL + 1)
        Array(N_MEL) { m ->
            val l = lo + m * d
            val c = l + d
            val r = c + d
            DoubleArray(N_FFT / 2 + 1) { k ->
                val mm = mel(k * 16000.0 / N_FFT)
                when {
                    mm <= l || mm >= r -> 0.0
                    mm <= c -> (mm - l) / (c - l)
                    else -> (r - mm) / (r - c)
                }
            }
        }
    }

    fun compute(s: ShortArray): Array<FloatArray> {
        if (s.size < FRAME) return emptyArray()
        val t = 1 + (s.size - FRAME) / SHIFT
        val out = Array(t) { FloatArray(N_MEL) }
        val re = DoubleArray(N_FFT)
        val im = DoubleArray(N_FFT)
        for (f in 0 until t) {
            val o = f * SHIFT
            var mean = 0.0
            for (i in 0 until FRAME) {
                re[i] = s[o + i].toDouble()
                mean += re[i]
            }
            mean /= FRAME
            for (i in 0 until FRAME) re[i] -= mean
            for (i in FRAME - 1 downTo 1) re[i] -= 0.97 * re[i - 1]
            re[0] -= 0.97 * re[0]
            for (i in 0 until FRAME) re[i] *= window[i]
            for (i in FRAME until N_FFT) re[i] = 0.0
            java.util.Arrays.fill(im, 0.0)
            fft(re, im)
            for (m in 0 until N_MEL) {
                val w = bins[m]
                var e = 0.0
                for (k in 0..N_FFT / 2) {
                    val wk = w[k]
                    if (wk != 0.0) e += wk * (re[k] * re[k] + im[k] * im[k])
                }
                out[f][m] = ln(max(e, 1.1920929e-07)).toFloat()
            }
        }
        for (m in 0 until N_MEL) {
            var mu = 0f
            for (f in 0 until t) mu += out[f][m]
            mu /= t
            for (f in 0 until t) out[f][m] -= mu
        }
        return out
    }

    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                var tmp = re[i]; re[i] = re[j]; re[j] = tmp
                tmp = im[i]; im[i] = im[j]; im[j] = tmp
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            val wr = cos(ang)
            val wi = sin(ang)
            val half = len / 2
            var i = 0
            while (i < n) {
                var cr = 1.0
                var ci = 0.0
                for (k in 0 until half) {
                    val a = i + k
                    val b = a + half
                    val xr = re[b] * cr - im[b] * ci
                    val xi = re[b] * ci + im[b] * cr
                    re[b] = re[a] - xr
                    im[b] = im[a] - xi
                    re[a] += xr
                    im[a] += xi
                    val ncr = cr * wr - ci * wi
                    ci = cr * wi + ci * wr
                    cr = ncr
                }
                i += len
            }
            len = len shl 1
        }
    }
}
