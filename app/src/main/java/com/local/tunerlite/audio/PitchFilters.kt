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
private const val CONFIRM_FRAMES = 4
private const val HISTORY = 13 // about 0.3 seconds
private const val START_NOISE = 0.2f
private const val KEEP_NOISE = 0.3f

private fun cents(a: Float, b: Float) = 1200f * log2(a / b)

/**
 * A new note must be clear and repeat before it is shown. A held note is median filtered,
 * then followed slowly for small wobbles and quickly for real turns of the peg.
 */
class PitchSmoother {
    private val recent = ArrayDeque<Float>()
    private var smooth = 0f
    private var candidate = 0f
    private var confirmations = 0
    private var missed = 0
    private var age = 0 // frames averaged since the pluck

    /** False while [add] is repeating the last reading after the note has faded. */
    val isLive: Boolean get() = missed == 0

    fun reset() {
        recent.clear()
        smooth = 0f
        confirmations = 0
        missed = 0
    }

    fun add(freq: Float?, noise: Float = 0f): Float? {
        // Murky frames (room noise, the tail of a note) count as silence
        if (freq == null || noise > KEEP_NOISE) {
            confirmations = 0
            return miss()
        }
        if (smooth == 0f || abs(cents(freq, smooth)) > 40f) {
            if (noise > START_NOISE) return miss()
            confirmations = if (confirmations > 0 && abs(cents(freq, candidate)) < 25f) confirmations + 1 else 1
            candidate = freq
            if (confirmations < CONFIRM_FRAMES) return miss()
            recent.clear()
            smooth = freq
            age = 0
        }
        if (missed > PAUSE_FRAMES) { // a fresh pluck starts a new average
            recent.clear()
            smooth = freq
            age = 0
        }
        confirmations = 0
        missed = 0
        recent.addLast(freq)
        if (recent.size > HISTORY) recent.removeFirst()
        val median = recent.sorted()[recent.size / 2]
        val move = (abs(cents(median, smooth)) / 20f).coerceAtMost(1f)
        val clean = (1f - noise / KEEP_NOISE).coerceIn(0f, 1f)
        val steady = (0.05f + 0.25f * move * move) * (0.3f + 0.7f * clean)
        // Settle fast just after the pluck, which starts slightly sharp
        age++
        smooth += (median - smooth) * if (age < 20) maxOf(steady, 0.2f) else steady
        return smooth
    }

    private fun miss(): Float? {
        if (smooth == 0f) return null
        if (++missed <= HOLD_FRAMES) return smooth
        reset()
        return null
    }
}
