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

/** Median of recent readings drops one-off spikes; light averaging then steadies the line. */
class PitchSmoother {
    private val recent = ArrayDeque<Float>()
    private var smooth = 0f

    fun add(freq: Float?): Float? {
        if (freq == null) {
            recent.clear()
            smooth = 0f
            return null
        }
        recent.addLast(freq)
        if (recent.size > 5) recent.removeFirst()
        val median = recent.sorted()[recent.size / 2]
        // Follow a new note or a big turn of the peg (over 40 cents) immediately
        smooth = if (smooth == 0f || abs(1200f * log2(median / smooth)) > 40f) median
        else smooth * 0.7f + median * 0.3f
        return smooth
    }
}
