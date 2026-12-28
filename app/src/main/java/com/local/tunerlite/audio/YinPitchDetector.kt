package com.local.tunerlite.audio

import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure Kotlin YIN pitch detector tuned for guitar fundamentals (60 Hz - 1000 Hz).
 */
class YinPitchDetector(
    private val sampleRate: Int,
    bufferSize: Int,
    private val threshold: Float = 0.1f
) {
    private val halfSize = bufferSize / 2
        private val minTau = (sampleRate / 1000f).toInt().coerceAtLeast(2)
    private val maxTau = (sampleRate / 60f).toInt().coerceAtMost(halfSize - 2)
    private val yinBuffer = FloatArray(maxTau + 2)
    private val difference = FloatArray(maxTau + 2)
    // Compare as many samples as the buffer allows: more periods, less noise
    private val window = bufferSize - maxTau - 1

    /** How aperiodic the last pitch was: 0 is a perfect tone, 0.3 is barely usable. */
    var noise = 0.3f
        private set

    /** With [targetHz] set, only pitches within about 4 semitones of it are considered. */
    fun detect(samples: FloatArray, targetHz: Float? = null): Float? {
        val lo = if (targetHz == null) minTau else (sampleRate / (targetHz * 1.26f)).toInt().coerceIn(minTau, maxTau - 2)
        val hi = if (targetHz == null) maxTau else (sampleRate * 1.26f / targetHz).toInt().coerceIn(lo + 2, maxTau)

        // Simple RMS noise gate to ignore room hiss
        var energy = 0.0
        for (s in samples) energy += s * s
        val rms = sqrt(energy / samples.size)
        if (rms < 0.0025) return null

        // 1. Difference function
        yinBuffer[0] = 0f
        for (tau in 1..maxTau + 1) {
            var sum = 0f
            for (i in 0 until window) {
                val delta = samples[i] - samples[i + tau]
                sum += delta * delta
            }
            yinBuffer[tau] = sum
            difference[tau] = sum
        }

        // 2. Cumulative mean normalized difference (CMND)
        yinBuffer[0] = 1f
        var runningSum = 0f
        for (tau in 1..maxTau + 1) {
            runningSum += yinBuffer[tau]
            yinBuffer[tau] = if (runningSum == 0f) 1f else yinBuffer[tau] * tau / runningSum
        }

        // 3. Threshold relative to the best dip: a strong harmonic makes a shallower
        // dip at a shorter lag, which a fixed threshold mistakes for the note
        var best = lo
        for (t in lo until hi) if (yinBuffer[t] < yinBuffer[best]) best = t
        if (yinBuffer[best] > 0.3f) return null
        val limit = minOf(yinBuffer[best] + threshold, 0.3f)
        var tauEstimate = lo
        while (tauEstimate < hi - 1 && yinBuffer[tauEstimate] > limit) tauEstimate++
        // Lowest point of the whole dip: noise puts small bumps on its sides
        var t = tauEstimate
        while (t < hi && yinBuffer[t] <= limit) {
            if (yinBuffer[t] < yinBuffer[tauEstimate]) tauEstimate = t
            t++
        }
        noise = yinBuffer[tauEstimate]

        // A minimum on the edge of a narrowed range means the real pitch lies outside it
        if (targetHz != null && (tauEstimate <= lo || tauEstimate >= hi - 1)) return null

        // 4. Parabolic interpolation for sub-sample accuracy
        val betterTau = if (tauEstimate in 1..maxTau) {
            val s0 = difference[tauEstimate - 1]
            val s1 = difference[tauEstimate]
            val s2 = difference[tauEstimate + 1]
            val denom = 2f * (2f * s1 - s2 - s0)
            if (denom != 0f) tauEstimate + (s2 - s0) / denom else tauEstimate.toFloat()
        } else {
            tauEstimate.toFloat()
        }

        val freq = sampleRate / refine(samples, betterTau)
        return if (freq in 55f..1100f) freq else null
    }

    /** Measures across several periods at once, which divides the timing error by their number. */
    private fun refine(samples: FloatArray, period: Float): Float {
        val periods = (samples.size / 2 / period).toInt()
        if (periods < 2) return period
        val centre = (periods * period).roundToInt()
        val span = 3
        val length = samples.size - centre - span - 1
        val d = FloatArray(2 * span + 1) { j ->
            val lag = centre - span + j
            var sum = 0f
            for (i in 0 until length) {
                val delta = samples[i] - samples[i + lag]
                sum += delta * delta
            }
            sum
        }
        var m = 0
        for (j in d.indices) if (d[j] < d[m]) m = j
        if (m == 0 || m == d.lastIndex) return period
        val curve = d[m - 1] - 2f * d[m] + d[m + 1]
        val offset = if (curve > 0f) 0.5f * (d[m - 1] - d[m + 1]) / curve else 0f
        return (centre - span + m + offset) / periods
    }
}
