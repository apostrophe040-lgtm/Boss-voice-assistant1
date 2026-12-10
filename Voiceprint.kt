package com.bossvoice.assistant

import android.content.Context
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Speaker voiceprint: MFCC frame vectors + nearest-frame (VQ) scoring.
 * Same constants and maths as demo/mfcc.py.
 *
 * This is a lightweight gate, not a biometric engine. It separates voices well
 * on clean speech and degrades in noise; see README for the upgrade path.
 */
object Voiceprint {
    const val SR = 16000
    private const val FRAME = 400          // 25 ms
    private const val HOP = 160            // 10 ms
    private const val NFFT = 512
    private const val NMEL = 26
    private const val NCEP = 19            // c1..c19
    private const val FMIN = 20.0
    private const val FMAX = 7600.0
    private const val MAX_FRAMES = 250
    private const val MAX_ENROLLED = 400
    private const val TOPK = 3

    private val filterbank: Array<DoubleArray> by lazy { buildFilterbank() }
    private val dct: Array<DoubleArray> by lazy { buildDct() }
    private val hamming: DoubleArray by lazy {
        DoubleArray(FRAME) { 0.54 - 0.46 * cos(2.0 * Math.PI * it / (FRAME - 1)) }
    }

    private fun mel(f: Double) = 2595.0 * log10(1.0 + f / 700.0)
    private fun melInv(m: Double) = 700.0 * (10.0.pow(m / 2595.0) - 1.0)

    private fun buildFilterbank(): Array<DoubleArray> {
        val bins = IntArray(NMEL + 2)
        val lo = mel(FMIN)
        val hi = mel(FMAX)
        for (i in 0 until NMEL + 2) {
            val hz = melInv(lo + (hi - lo) * i / (NMEL + 1))
            bins[i] = Math.floor((NFFT + 1) * hz / SR).toInt()
        }
        val fb = Array(NMEL) { DoubleArray(NFFT / 2 + 1) }
        for (i in 0 until NMEL) {
            var left = bins[i]
            var mid = bins[i + 1]
            var right = bins[i + 2]
            if (mid <= left) mid = left + 1
            if (right <= mid) right = mid + 1
            for (k in left until mid) fb[i][k] = (k - left).toDouble() / (mid - left)
            for (k in mid until right) fb[i][k] = (right - k).toDouble() / (right - mid)
        }
        return fb
    }

    private fun buildDct(): Array<DoubleArray> =
        Array(NCEP) { n ->
            DoubleArray(NMEL) { m -> cos(Math.PI * (n + 1) * (m + 0.5) / NMEL) }
        }

    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j or bit
            if (i < j) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2.0 * Math.PI / len
            val wr = cos(ang)
            val wi = sin(ang)
            var i = 0
            while (i < n) {
                var curR = 1.0
                var curI = 0.0
                val half = len / 2
                for (k in 0 until half) {
                    val ur = re[i + k]
                    val ui = im[i + k]
                    val vr = re[i + k + half] * curR - im[i + k + half] * curI
                    val vi = re[i + k + half] * curI + im[i + k + half] * curR
                    re[i + k] = ur + vr
                    im[i + k] = ui + vi
                    re[i + k + half] = ur - vr
                    im[i + k + half] = ui - vi
                    val nR = curR * wr - curI * wi
                    curI = curR * wi + curI * wr
                    curR = nR
                }
                i += len
            }
            len = len shl 1
        }
    }

    /** Per-frame cepstra c1..c19, CMN'd, unit length. null if not enough speech. */
    fun frameVectors(samples: ShortArray): Array<FloatArray>? {
        if (samples.size < SR / 4) return null
        val x = DoubleArray(samples.size) { samples[it] / 32768.0 }
        for (i in x.size - 1 downTo 1) x[i] -= 0.97 * x[i - 1]

        val nFrames = 1 + (x.size - FRAME) / HOP
        if (nFrames < 20) return null
        val cep = ArrayList<DoubleArray>(nFrames)
        val re = DoubleArray(NFFT)
        val im = DoubleArray(NFFT)
        val power = DoubleArray(NFFT / 2 + 1)

        for (f in 0 until nFrames) {
            val off = f * HOP
            for (i in 0 until NFFT) {
                re[i] = if (i < FRAME) x[off + i] * hamming[i] else 0.0
                im[i] = 0.0
            }
            fft(re, im)
            for (k in 0..NFFT / 2) power[k] = (re[k] * re[k] + im[k] * im[k]) / NFFT

            val logMel = DoubleArray(NMEL)
            for (m in 0 until NMEL) {
                var sum = 0.0
                val row = filterbank[m]
                for (k in 0..NFFT / 2) sum += row[k] * power[k]
                logMel[m] = ln(sum + 1e-10)
            }
            val c = DoubleArray(NCEP)
            for (n in 0 until NCEP) {
                var sum = 0.0
                val row = dct[n]
                for (m in 0 until NMEL) sum += row[m] * logMel[m]
                c[n] = sum
            }
            var energy = 0.0
            for (v in c) energy += abs(v)
            if (energy > 1e-6) cep.add(c)
        }
        if (cep.size < 20) return null

        val mean = DoubleArray(NCEP)
        for (c in cep) for (n in 0 until NCEP) mean[n] += c[n]
        for (n in 0 until NCEP) mean[n] /= cep.size
        val sd = DoubleArray(NCEP)
        for (c in cep) for (n in 0 until NCEP) sd[n] += (c[n] - mean[n]) * (c[n] - mean[n])
        for (n in 0 until NCEP) sd[n] = sqrt(sd[n] / cep.size) + 1e-6

        var vectors = cep.map { c ->
            val v = FloatArray(NCEP)
            var norm = 0.0
            for (n in 0 until NCEP) {
                v[n] = ((c[n] - mean[n]) / sd[n]).toFloat()
                norm += v[n] * v[n]
            }
            norm = sqrt(norm)
            for (n in 0 until NCEP) v[n] = (v[n] / norm).toFloat()
            v
        }
        if (vectors.size > MAX_FRAMES) {
            val step = vectors.size.toDouble() / MAX_FRAMES
            vectors = (0 until MAX_FRAMES).map { vectors[(it * step).toInt().coerceAtMost(vectors.size - 1)] }
        }
        return vectors.toTypedArray()
    }

    /** Mean over test frames of the best TOPK matches among enrolled frames. */
    fun score(enrolled: Array<FloatArray>?, test: Array<FloatArray>?): Float {
        if (enrolled == null || enrolled.isEmpty() || test == null || test.isEmpty()) return 0f
        var total = 0.0
        for (t in test) {
            val best = DoubleArray(TOPK) { -2.0 }
            for (e in enrolled) {
                var dot = 0.0
                for (i in t.indices) dot += t[i] * e[i]
                if (dot > best[0]) {
                    best[0] = dot
                    java.util.Arrays.sort(best)
                }
            }
            var sum = 0.0
            for (v in best) sum += v
            total += sum / TOPK
        }
        return (total / test.size).toFloat()
    }

    /** null when the audio is usable, else why it is not. */
    fun quality(samples: ShortArray): String? {
        if (samples.size < SR / 4) return "too short"
        var sum = 0.0
        var peak = 0
        for (s in samples) {
            val v = s.toDouble() / 32768.0
            sum += v * v
            if (abs(s.toInt()) > peak) peak = abs(s.toInt())
        }
        val rms = sqrt(sum / samples.size)
        if (rms < 0.005) return "too quiet"
        if (peak >= 32767) return "clipping"
        return null
    }

    /** The loudest [seconds] of the buffer - skips silence around the command. */
    fun loudestWindow(samples: ShortArray, seconds: Double): ShortArray {
        val want = (SR * seconds).toInt()
        if (samples.size <= want) return samples
        val hop = SR / 4
        var bestStart = 0
        var bestEnergy = -1.0
        var start = 0
        while (start + want <= samples.size) {
            var e = 0.0
            var i = start
            while (i < start + want) {
                val v = samples[i].toDouble()
                e += v * v
                i += 16
            }
            if (e > bestEnergy) {
                bestEnergy = e
                bestStart = start
            }
            start += hop
        }
        return samples.copyOfRange(bestStart, bestStart + want)
    }

    // ---- storage: plain text, one frame per line ----
    fun save(ctx: Context, frames: Array<FloatArray>) {
        val sb = StringBuilder()
        sb.append(NCEP).append('\n')
        for (f in frames) sb.append(f.joinToString(",")).append('\n')
        Prefs.setVoiceprint(ctx, sb.toString())
    }

    fun load(ctx: Context): Array<FloatArray>? {
        val raw = Prefs.voiceprint(ctx) ?: return null
        val lines = raw.lines().filter { it.isNotBlank() }
        if (lines.size < 2) return null
        val dim = lines[0].trim().toIntOrNull() ?: NCEP
        val frames = ArrayList<FloatArray>()
        for (line in lines.drop(1)) {
            val parts = line.split(',')
            if (parts.size != dim) continue
            val f = FloatArray(dim)
            for (i in 0 until dim) f[i] = parts[i].toFloatOrNull() ?: return null
            frames.add(f)
        }
        if (frames.isEmpty()) return null
        return frames.toTypedArray()
    }

    fun enroll(ctx: Context, frames: Array<FloatArray>): Int {
        val all = ArrayList<FloatArray>()
        frames.copyInto(all)
        val existing = load(ctx) ?: emptyArray()
        for (f in existing) if (all.size < MAX_ENROLLED) all.add(f)
        val trimmed = if (all.size > MAX_ENROLLED) all.subList(all.size - MAX_ENROLLED, all.size) else all
        save(ctx, trimmed.toTypedArray())
        return trimmed.size
    }
}
