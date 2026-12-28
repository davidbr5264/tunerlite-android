package com.local.tunerlite.audio

import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt

data class TuningPreset(
    val name: String,
    val strings: List<StringNote> // Empty = Chromatic
)

data class StringNote(
    val label: String,
    val freqHz: Double
)

data class PitchReading(
    val frequencyHz: Float,
    val noteName: String,
    val octave: Int,
    val centsOffset: Float,
    val targetFreqHz: Float
) {
    val isInTune: Boolean get() = abs(centsOffset) <= 3f
}

object PitchUtils {
    private val NOTE_NAMES = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

    val PRESETS = listOf(
        TuningPreset(
            "Standard",
            listOf(
                StringNote("E2", 82.41),
                StringNote("A2", 110.00),
                StringNote("D3", 146.83),
                StringNote("G3", 196.00),
                StringNote("B3", 246.94),
                StringNote("E4", 329.63)
            )
        ),
        TuningPreset(
            "Drop D",
            listOf(
                StringNote("D2", 73.42),
                StringNote("A2", 110.00),
                StringNote("D3", 146.83),
                StringNote("G3", 196.00),
                StringNote("B3", 246.94),
                StringNote("E4", 329.63)
            )
        ),
        TuningPreset(
            "Open G",
            listOf(
                StringNote("D2", 73.42),
                StringNote("G2", 98.00),
                StringNote("D3", 146.83),
                StringNote("G3", 196.00),
                StringNote("B3", 246.94),
                StringNote("D4", 293.66)
            )
        ),
        TuningPreset("Chromatic", emptyList())
    )

    fun mapFrequency(freqHz: Float, preset: TuningPreset, a4Hz: Double = 440.0): PitchReading {
        if (preset.strings.isNotEmpty()) {
            val closest = preset.strings.minByOrNull { abs(1200.0 * log2(freqHz / it.freqHz)) }!!
            val cents = (1200.0 * log2(freqHz / closest.freqHz)).toFloat().coerceIn(-50f, 50f)
            val note = closest.label.dropLast(1)
            val octave = closest.label.last().digitToIntOrNull() ?: 0
            return PitchReading(freqHz, note, octave, cents, closest.freqHz.toFloat())
        }

        val midiFloat = 69.0 + 12.0 * log2(freqHz / a4Hz)
        val midiNote = midiFloat.roundToInt()
        val cents = ((midiFloat - midiNote) * 100.0).toFloat().coerceIn(-50f, 50f)
        val noteIndex = ((midiNote % 12) + 12) % 12
        val octave = (midiNote / 12) - 1
        val targetFreq = (a4Hz * 2.0.pow((midiNote - 69) / 12.0)).toFloat()

        return PitchReading(freqHz, NOTE_NAMES[noteIndex], octave, cents, targetFreq)
    }
}
