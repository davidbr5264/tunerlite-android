package com.local.tunerlite.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log2
import kotlin.math.sin
import kotlin.math.sqrt

/** Second-order 45 Hz high-pass: removes DC and handling rumble without moving the pitch. */
class HighPass(sampleRate: Int, cutoffHz: Double = 45.0) {
    private val w = 2 * PI * cutoffHz / sampleRate
    private val alpha = sin(w) / sqrt(2.0)
    private val b0 = (1 + cos(w)) / 2 / (1 + alpha)
    private val a1 = -2 * cos(w) / (1 + alpha)
    private val a2 = (1 - alpha) / (1 + alpha)
    private var x1 = 0.0
    private var x2 = 0.0
    private var y1 = 0.0
    private var y2 = 0.0

    fun process(x: Float): Float {
        val y = b0 * (x - 2 * x1 + x2) - a1 * y1 - a2 * y2
        x2 = x1
        x1 = x.toDouble()
        y2 = y1
        y1 = y
        return y.toFloat()
    }
}

private const val HOLD_FRAMES = 130 // about 3 seconds
private const val PAUSE_FRAMES = 16
private const val CONFIRM_FRAMES = 3

private fun cents(a: Float, b: Float) = 1200f * log2(a / b)

/**
 * A new note must repeat before it is shown, so pick noise and octave blips are dropped.
 * A held note is median filtered, then averaged with more weight on clean frames.
 */
class PitchSmoother {
    private val recent = ArrayDeque<Float>()
    private var smooth = 0f
    private var candidate = 0f
    private var confirmations = 0
    private var missed = 0

    /** False while [add] is repeating the last reading after the note has faded. */
    val isLive: Boolean get() = missed == 0

    fun reset() {
        recent.clear()
        smooth = 0f
        confirmations = 0
        missed = 0
    }

    fun add(freq: Float?, noise: Float = 0f): Float? {
        if (freq == null) {
            confirmations = 0
            if (smooth == 0f) return null
            if (++missed <= HOLD_FRAMES) return smooth
            reset()
            return null
        }
        if (missed > PAUSE_FRAMES) reset() // a fresh pluck starts a new average
        missed = 0
        if (smooth == 0f || abs(cents(freq, smooth)) > 40f) {
            confirmations = if (confirmations > 0 && abs(cents(freq, candidate)) < 40f) confirmations + 1 else 1
            candidate = freq
            if (confirmations < CONFIRM_FRAMES) return if (smooth == 0f) null else smooth
            recent.clear()
            smooth = freq
        }
        confirmations = 0
        recent.addLast(freq)
        if (recent.size > 9) recent.removeFirst()
        val median = recent.sorted()[recent.size / 2]
        val clean = (1f - noise / 0.3f).coerceIn(0f, 1f)
        // React quickly while the peg is turning, settle hard when it is still
        val weight = if (abs(cents(median, smooth)) > 8f) 0.35f else 0.03f + 0.12f * clean
        smooth += (median - smooth) * weight
        return smooth
    }
}
