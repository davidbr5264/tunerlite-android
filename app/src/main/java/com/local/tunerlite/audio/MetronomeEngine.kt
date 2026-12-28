package com.local.tunerlite.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Sample-accurate metronome: timing is driven by exact PCM sample counts written to AudioTrack.
 */
class MetronomeEngine {
    private val sampleRate = 44100
    private val accentClick = buildClick(1500.0, 0.85)
    private val normalClick = buildClick(1000.0, 0.65)
    private var job: Job? = null

    @Volatile var bpm: Int = 120
    @Volatile var beatsPerMeasure: Int = 4

    fun start(scope: CoroutineScope, onBeat: (Int) -> Unit) {
        stop()
        val silenceChunk = ShortArray(1024)

        job = scope.launch(Dispatchers.Default) {
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minBuf, 4096))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            track.play()
            var framesWritten = 0L
            var beatIndex = 0
            try {
                while (isActive) {
                    val currentBeats = beatsPerMeasure.coerceAtLeast(1)
                    val beatInMeasure = beatIndex % currentBeats
                    // Light the dot when the click is heard, not when it is queued
                    val queued = (framesWritten - track.playbackHeadPosition).coerceAtLeast(0L)
                    launch(Dispatchers.Main) {
                        delay(queued * 1000 / sampleRate)
                        onBeat(beatInMeasure)
                    }

                    val click = if (beatInMeasure == 0) accentClick else normalClick
                    val samplesPerBeat = (sampleRate * 60.0 / bpm.coerceIn(30, 300)).toInt()

                    track.write(click, 0, click.size)
                    var remaining = (samplesPerBeat - click.size).coerceAtLeast(0)
                    while (remaining > 0 && isActive) {
                        val toWrite = minOf(remaining, silenceChunk.size)
                        track.write(silenceChunk, 0, toWrite)
                        remaining -= toWrite
                    }
                    framesWritten += maxOf(samplesPerBeat, click.size)
                    beatIndex++
                }
            } finally {
                track.pause()
                track.flush()
                track.release()
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    private fun buildClick(freqHz: Double, gain: Double): ShortArray {
        val len = (sampleRate * 0.035).toInt() // 35 ms crisp woodblock-like click
        return ShortArray(len) { i ->
            val t = i.toDouble() / sampleRate
            val env = exp(-t * 140.0)
            (sin(2.0 * PI * freqHz * t) * env * gain * Short.MAX_VALUE).toInt().toShort()
        }
    }
}
