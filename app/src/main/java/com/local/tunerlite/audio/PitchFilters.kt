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
private const val ATTACK_FRAMES = 4 // a fresh pluck starts sharp
private const val HISTORY = 21 // about 0.5 seconds, longer than a string's wobble
private const val START_NOISE = 0.2f
private const val KEEP_NOISE = 0.3f
private const val DEADBAND = 1f // cents

private fun cents(a: Float, b: Float) = 1200f * log2(a / b)

/**
 * A new note must be clear and repeat before it is shown. A held note is averaged without
 * its outliers, and the line rests until the pitch has really moved.
 */
class PitchSmoother {
    private val recent = ArrayDeque<Float>()
    private var smooth = 0f
    private var shown = 0f
    private var moving = false
    private var drift = 0 // frames the pitch has stayed on one side of the line
    private var candidate = 0f
    private var confirmations = 0
    private var missed = 0
    private var skip = 0
    private var age = 0 // frames averaged since the pluck

    /** False while [add] is repeating the last reading after the note has faded. */
    val isLive: Boolean get() = missed == 0

    fun reset() {
        recent.clear()
        smooth = 0f
        shown = 0f
        moving = false
        drift = 0
        confirmations = 0
        missed = 0
        skip = 0
        age = 0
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
            reset()
            smooth = freq
            shown = freq
        } else if (missed > PAUSE_FRAMES) {
            // Same string plucked again: stay where we were until the attack has passed
            recent.clear()
            age = 0
            skip = ATTACK_FRAMES
        }
        confirmations = 0
        missed = 0
        if (skip > 0) {
            skip--
            return shown
        }
        recent.addLast(freq)
        if (recent.size > HISTORY) recent.removeFirst()
        val sorted = recent.sorted()
        val cut = sorted.size / 4
        val middle = sorted.subList(cut, sorted.size - cut).average().toFloat()
        val offset = cents(middle, smooth)
        // A wobble changes sides several times a second; a turning peg does not
        drift = when {
            offset > 1.5f -> maxOf(drift, 0) + 1
            offset < -1.5f -> minOf(drift, 0) - 1
            else -> 0
        }
        val move = (abs(offset) / 20f).coerceAtMost(1f)
        val clean = (1f - noise / KEEP_NOISE).coerceIn(0f, 1f)
        val steady = (0.04f + 0.25f * move * move) * (0.3f + 0.7f * clean)
        age++
        smooth += (middle - smooth) * if (age < 20 || abs(drift) > 8) maxOf(steady, 0.15f) else steady
        val gap = abs(cents(smooth, shown))
        if (gap > DEADBAND) moving = true else if (gap < 0.25f) moving = false
        if (moving) shown += (smooth - shown) * 0.2f
        return shown
    }

    private fun miss(): Float? {
        if (smooth == 0f) return null
        if (++missed <= HOLD_FRAMES) return shown
        reset()
        return null
    }
}
