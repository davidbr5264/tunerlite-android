package com.local.tunerlite.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

class TunerEngine {
    private val sampleRate = 44100
    private val bufferSize = 4096
    private val detector = YinPitchDetector(sampleRate, bufferSize)
    private var listenJob: Job? = null
    private var toneJob: Job? = null

    @SuppressLint("MissingPermission")
    fun startListening(scope: CoroutineScope, onFrequency: (Float?) -> Unit) {
        stopListening()
        val previous = listenJob
        previous?.cancel()

        listenJob = scope.launch(Dispatchers.Default) {
            previous?.join() // the old recorder must release the mic first
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            val record = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, // no auto gain on most devices
                sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, bufferSize * 2)
            )
            try {
                if (record.state != AudioRecord.STATE_INITIALIZED) return@launch
                record.startRecording()
                val hop = bufferSize / 2
                val pcm = ShortArray(hop)
                val window = FloatArray(bufferSize)
                var smooth = 0f
                while (isActive) {
                    val read = record.read(pcm, 0, hop)
                    if (read <= 0) break
                    // Sliding window: twice the update rate, same low-note resolution
                    window.copyInto(window, 0, read, bufferSize)
                    for (i in 0 until read) window[bufferSize - read + i] = pcm[i] / 32768f
                    val freq = detector.detect(window)
                    smooth = when {
                        freq == null -> 0f
                        // Jump straight to a new note (more than about half a semitone)
                        smooth == 0f || abs(freq / smooth - 1f) > 0.03f -> freq
                        else -> smooth * 0.75f + freq * 0.25f
                    }
                    val result = if (freq == null) null else smooth
                    withContext(Dispatchers.Main) { onFrequency(result) }
                }
            } finally {
                record.release()
            }
        }
    }

    fun stopListening() {
        listenJob?.cancel()
        listenJob = null
    }

    fun playReferenceTone(scope: CoroutineScope, freqHz: Double) {
        toneJob?.cancel()
        toneJob = scope.launch(Dispatchers.Default) {
            val durationSec = 1.2
            val numSamples = (sampleRate * durationSec).toInt()
            val pcm = ShortArray(numSamples)
            for (i in 0 until numSamples) {
                val t = i.toDouble() / sampleRate
                // Plucked-string style decay envelope
                val env = (1.0 - exp(-t * 80.0)) * exp(-t * 3.0)
                val sample = sin(2.0 * PI * freqHz * t) * env * 0.7
                pcm[i] = (sample * Short.MAX_VALUE).toInt().toShort()
            }

            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(pcm.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()

            try {
                track.write(pcm, 0, pcm.size)
                track.play()
                delay((durationSec * 1000).toLong() + 80L)
            } finally {
                track.release()
            }
        }
    }
}
