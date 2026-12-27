package com.dexpro.app.stream

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Captures internal device audio via Android 10+ AudioPlaybackCaptureConfiguration
 * so media, YouTube, calls, and game audio stream alongside the 1080p60 desktop video.
 */
class AudioStreamCapture(
    private val projection: MediaProjection,
    private val onAudioPacket: (ByteArray) -> Unit,
    private val onStatusChanged: (Boolean) -> Unit
) {
    private val running = AtomicBoolean(false)
    private var audioRecord: AudioRecord? = null
    private var thread: Thread? = null

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (!running.compareAndSet(false, true)) return true
        return try {
            val captureConfig = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()

            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build()

            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_STEREO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(CHUNK_BYTES * 2)

            val recorder = AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(minBuf)
                .setAudioPlaybackCaptureConfig(captureConfig)
                .build()

            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                running.set(false)
                onStatusChanged(false)
                return false
            }

            audioRecord = recorder
            recorder.startRecording()
            onStatusChanged(true)

            thread = Thread({
                val buf = ByteArray(CHUNK_BYTES)
                while (running.get()) {
                    val read = try {
                        recorder.read(buf, 0, buf.size)
                    } catch (_: Exception) {
                        break
                    }
                    if (read > 0) {
                        onAudioPacket(
                            ProtocolFrames.encodeAudioFrame(
                                pcmPayload = buf,
                                length = read,
                                channels = CHANNELS,
                                sampleRateHz = SAMPLE_RATE
                            )
                        )
                    }
                }
            }, "DexPro-AudioCapture").apply { start() }
            true
        } catch (e: Exception) {
            Log.w(TAG, "AudioPlaybackCapture unavailable: ${e.message}")
            running.set(false)
            onStatusChanged(false)
            false
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        onStatusChanged(false)
        try {
            audioRecord?.stop()
        } catch (_: Exception) {
        }
        try {
            thread?.join(300)
        } catch (_: Exception) {
        }
        thread = null
        try {
            audioRecord?.release()
        } catch (_: Exception) {
        }
        audioRecord = null
    }

    companion object {
        private const val TAG = "DexProAudioCapture"
        const val SAMPLE_RATE = 48_000
        const val CHANNELS = 2
        // 20ms frame at 48kHz stereo 16-bit = 48000 * 0.02 * 2 * 2 = 3840 bytes
        private const val CHUNK_BYTES = 3840
    }
}
