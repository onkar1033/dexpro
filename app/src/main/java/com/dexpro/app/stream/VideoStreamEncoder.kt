package com.dexpro.app.stream

import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import com.dexpro.app.model.BitrateMode
import com.dexpro.app.model.StreamConfig
import com.dexpro.app.model.VideoCodec
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Hardware-accelerated 1080p60 MediaCodec video encoder fed directly by a VirtualDisplay surface
 * (zero CPU pixel copies!). Caches SPS/PPS/VPS codec config so newly joined or reconnected
 * browsers start decoding instantaneously on the very next keyframe.
 */
class VideoStreamEncoder(
    private val projection: MediaProjection?,
    private val displayManager: DisplayManager?,
    private val config: StreamConfig,
    private val displayDensityDpi: Int,
    private val streamWidth: Int,
    private val streamHeight: Int,
    private val onEncodedPacket: (packet: ByteArray, isKeyframe: Boolean, isConfig: Boolean) -> Unit,
    private val onRawAnnexB: (bytes: ByteArray, ptsUs: Long, isKeyframe: Boolean, isConfig: Boolean, isHevc: Boolean) -> Unit = { _, _, _, _, _ -> },
    private val onVirtualDisplayReady: (android.view.Display) -> Unit = {},
    private val onCodecReady: (encoderName: String, width: Int, height: Int, codec: VideoCodec) -> Unit,
    private val onStatsSample: (fps: Int, bitrateMbps: Float, keyframes: Long, frames: Long) -> Unit,
    private val onError: (String) -> Unit
) {
    private val running = AtomicBoolean(false)
    private var codec: MediaCodec? = null
    private var inputSurface: Surface? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var encoderThread: HandlerThread? = null
    private var encoderHandler: Handler? = null
    private var drainThread: Thread? = null

    @Volatile
    private var cachedConfigBytes: ByteArray? = null
    private var activeCodecType: VideoCodec = config.codec

    private val framesSent = AtomicLong(0)
    private val keyframesSent = AtomicLong(0)
    private val bytesInWindow = AtomicLong(0)
    private val framesInWindow = AtomicLong(0)

    fun start() {
        if (!running.compareAndSet(false, true)) return
        encoderThread = HandlerThread("DexPro-VideoEncoder").apply { start() }
        encoderHandler = Handler(encoderThread!!.looper)

        try {
            val started = tryStartEncoder(config.codec)
            if (!started && config.codec == VideoCodec.HEVC) {
                Log.w(TAG, "HEVC encoder failed — falling back to hardware H.264 1080p60")
                activeCodecType = VideoCodec.H264
                if (!tryStartEncoder(VideoCodec.H264)) {
                    throw IllegalStateException("No compatible H.264/HEVC encoder available for ${streamWidth}x${streamHeight}")
                }
            } else if (!started) {
                throw IllegalStateException("Failed to initialize ${config.codec.shortLabel} encoder")
            }
        } catch (e: Exception) {
            running.set(false)
            stopInternal()
            onError(e.message ?: "Failed to start video encoder")
        }
    }

    private fun tryStartEncoder(targetCodec: VideoCodec): Boolean {
        return try {
            val mime = targetCodec.mimeType
            val mediaCodec = MediaCodec.createEncoderByType(mime)
            val format = MediaFormat.createVideoFormat(mime, streamWidth, streamHeight).apply {
                setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
                )
                setInteger(MediaFormat.KEY_BIT_RATE, config.targetBitrateMbps * 1_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, config.targetFps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, config.keyframeIntervalSec.coerceIn(1, 5))
                // Repeat frame after 100ms so static desktop text stays crisp and receiver never stalls
                setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000L)
                // Realtime priority + locked operating rate for zero micro-stutter
                setInteger(MediaFormat.KEY_PRIORITY, 0)
                setInteger(MediaFormat.KEY_OPERATING_RATE, config.targetFps)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                }
                val mode = if (config.bitrateMode == BitrateMode.CBR) {
                    MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
                } else {
                    MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR
                }
                setInteger(MediaFormat.KEY_BITRATE_MODE, mode)

                if (targetCodec == VideoCodec.H264) {
                    setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileHigh)
                    setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel42)
                }
                // Limit B-frames to 0 so WebCodecs outputs frames immediately with zero reorder delay
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
                }
            }

            try {
                mediaCodec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            } catch (ex: Exception) {
                // Retry without strict High 4.2 profile / CBR in case a vendor encoder prefers defaults
                Log.w(TAG, "Retrying MediaCodec configure with relaxed profile: ${ex.message}")
                val relaxed = MediaFormat.createVideoFormat(mime, streamWidth, streamHeight).apply {
                    setInteger(
                        MediaFormat.KEY_COLOR_FORMAT,
                        MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
                    )
                    setInteger(MediaFormat.KEY_BIT_RATE, config.targetBitrateMbps * 1_000_000)
                    setInteger(MediaFormat.KEY_FRAME_RATE, config.targetFps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, config.keyframeIntervalSec.coerceIn(1, 5))
                    setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000L)
                    setInteger(MediaFormat.KEY_PRIORITY, 0)
                }
                mediaCodec.configure(relaxed, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }

            inputSurface = mediaCodec.createInputSurface()
            mediaCodec.start()
            codec = mediaCodec

            val vd = if (projection != null) {
                projection.createVirtualDisplay(
                    "DexPro-Mirror-1080p60",
                    streamWidth,
                    streamHeight,
                    displayDensityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    inputSurface,
                    null,
                    encoderHandler
                )
            } else {
                val dm = displayManager
                    ?: throw IllegalStateException("DisplayManager required for DeX Desktop Mode")
                dm.createVirtualDisplay(
                    "DexPro-Desktop-1080p60",
                    streamWidth,
                    streamHeight,
                    displayDensityDpi,
                    inputSurface,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or
                        DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION,
                    null,
                    encoderHandler
                )
            }
            virtualDisplay = vd
            vd?.display?.let { onVirtualDisplayReady(it) }

            activeCodecType = targetCodec
            onCodecReady(mediaCodec.name, streamWidth, streamHeight, targetCodec)

            drainThread = Thread({ drainLoop(mediaCodec) }, "DexPro-VideoDrain").apply {
                priority = Thread.MAX_PRIORITY
                start()
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "tryStartEncoder($targetCodec) failed", e)
            stopInternal()
            false
        }
    }

    private fun drainLoop(mediaCodec: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        val isHevc = activeCodecType == VideoCodec.HEVC
        var windowStartMs = System.currentTimeMillis()

        while (running.get()) {
            val outIndex = try {
                mediaCodec.dequeueOutputBuffer(info, 16_000L)
            } catch (e: Exception) {
                if (running.get()) {
                    Log.e(TAG, "dequeueOutputBuffer failed", e)
                    onError("Encoder stopped: ${e.message}")
                }
                break
            }

            if (outIndex >= 0) {
                val buffer = try {
                    mediaCodec.getOutputBuffer(outIndex)
                } catch (_: Exception) {
                    null
                }

                if (buffer != null && info.size > 0) {
                    val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    val flagKeyframe = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                    buffer.position(info.offset)
                    buffer.limit(info.offset + info.size)
                    val bytes = ByteArray(info.size)
                    buffer.get(bytes)

                    val hasIdr = containsIdrNal(bytes, isHevc)
                    val isKeyframe = flagKeyframe || hasIdr

                    if (isConfig) {
                        cachedConfigBytes = bytes.copyOf()
                        val packet = ProtocolFrames.encodeVideoFrame(
                            payload = bytes,
                            ptsUs = info.presentationTimeUs,
                            isKeyframe = false,
                            isConfig = true,
                            isHevc = isHevc
                        )
                        onEncodedPacket(packet, false, true)
                        onRawAnnexB(bytes, info.presentationTimeUs, false, true, isHevc)
                        // Some Qualcomm/Exynos encoders bundle SPS+PPS+IDR inside one CODEC_CONFIG buffer
                        if (hasIdr) {
                            val idrPacket = ProtocolFrames.encodeVideoFrame(
                                payload = bytes,
                                ptsUs = info.presentationTimeUs,
                                isKeyframe = true,
                                isConfig = false,
                                isHevc = isHevc
                            )
                            framesSent.incrementAndGet()
                            framesInWindow.incrementAndGet()
                            bytesInWindow.addAndGet(bytes.size.toLong())
                            keyframesSent.incrementAndGet()
                            onEncodedPacket(idrPacket, true, false)
                            onRawAnnexB(bytes, info.presentationTimeUs, true, false, isHevc)
                        }
                    } else {
                        // Prepend SPS/PPS/VPS directly onto IDR keyframes so late joiners decode immediately
                        val payload = if (isKeyframe && cachedConfigBytes != null) {
                            val cfg = cachedConfigBytes!!
                            ByteArray(cfg.size + bytes.size).also {
                                System.arraycopy(cfg, 0, it, 0, cfg.size)
                                System.arraycopy(bytes, 0, it, cfg.size, bytes.size)
                            }
                        } else {
                            bytes
                        }
                        val packet = ProtocolFrames.encodeVideoFrame(
                            payload = payload,
                            ptsUs = info.presentationTimeUs,
                            isKeyframe = isKeyframe,
                            isConfig = false,
                            isHevc = isHevc
                        )
                        val sent = framesSent.incrementAndGet()
                        framesInWindow.incrementAndGet()
                        bytesInWindow.addAndGet(payload.size.toLong())
                        if (isKeyframe) keyframesSent.incrementAndGet()
                        onEncodedPacket(packet, isKeyframe, false)
                        onRawAnnexB(bytes, info.presentationTimeUs, isKeyframe, false, isHevc)
                        if (sent == 1L) {
                            Log.i(TAG, "First 1080p encoded frame dispatched (${payload.size} B, key=$isKeyframe)")
                        }
                    }
                }

                try {
                    mediaCodec.releaseOutputBuffer(outIndex, false)
                } catch (_: Exception) {
                }
            }

            val now = System.currentTimeMillis()
            val elapsed = now - windowStartMs
            if (elapsed >= 1000L) {
                val fps = ((framesInWindow.getAndSet(0) * 1000L) / elapsed).toInt()
                val bytes = bytesInWindow.getAndSet(0)
                val mbps = (bytes * 8f) / (elapsed * 1000f)
                onStatsSample(fps, mbps, keyframesSent.get(), framesSent.get())
                windowStartMs = now
            }
        }
    }

    fun requestKeyframe() {
        val c = codec ?: return
        try {
            val params = Bundle().apply {
                putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
            }
            c.setParameters(params)
        } catch (e: Exception) {
            Log.w(TAG, "requestKeyframe failed: ${e.message}")
        }
    }

    fun getCachedConfigPacket(): ByteArray? {
        val cfg = cachedConfigBytes ?: return null
        return ProtocolFrames.encodeVideoFrame(
            payload = cfg,
            ptsUs = 0L,
            isKeyframe = false,
            isConfig = true,
            isHevc = activeCodecType == VideoCodec.HEVC
        )
    }

    fun setDynamicBitrate(bps: Int) {
        val c = codec ?: return
        try {
            val params = Bundle().apply {
                putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bps.coerceAtLeast(1_500_000))
            }
            c.setParameters(params)
        } catch (e: Exception) {
            Log.w(TAG, "setDynamicBitrate($bps) failed: ${e.message}")
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        stopInternal()
    }

    private fun stopInternal() {
        try {
            drainThread?.join(500)
        } catch (_: Exception) {
        }
        drainThread = null
        try {
            virtualDisplay?.release()
        } catch (_: Exception) {
        }
        virtualDisplay = null
        try {
            codec?.stop()
        } catch (_: Exception) {
        }
        try {
            codec?.release()
        } catch (_: Exception) {
        }
        codec = null
        try {
            inputSurface?.release()
        } catch (_: Exception) {
        }
        inputSurface = null
        try {
            encoderThread?.quitSafely()
        } catch (_: Exception) {
        }
        encoderThread = null
        encoderHandler = null
    }

    companion object {
        private const val TAG = "DexProVideoEncoder"

        fun containsIdrNal(annexB: ByteArray, isHevc: Boolean): Boolean {
            var i = 0
            while (i + 4 <= annexB.size) {
                val nalPos = when {
                    i + 4 < annexB.size && annexB[i].toInt() == 0 && annexB[i + 1].toInt() == 0 &&
                        annexB[i + 2].toInt() == 0 && annexB[i + 3].toInt() == 1 -> i + 4
                    annexB[i].toInt() == 0 && annexB[i + 1].toInt() == 0 &&
                        annexB[i + 2].toInt() == 1 -> i + 3
                    else -> -1
                }
                if (nalPos > 0 && nalPos < annexB.size) {
                    val hdr = annexB[nalPos].toInt() and 0xFF
                    if (isHevc) {
                        val t = (hdr ushr 1) and 0x3F
                        if (t == 19 || t == 20) return true
                    } else {
                        if ((hdr and 0x1F) == 5) return true
                    }
                    i = nalPos + 1
                } else {
                    i++
                }
            }
            return false
        }
    }
}
