package com.dexpro.app.stream

/**
 * Adaptive Bitrate Controller that keeps resolution LOCKED at 1080p
 * (unlike Wireless DeX which silently drops to blurry 720p) while smoothly
 * scaling encoder bitrate inside [minBitrateMbps, targetBitrateMbps] based
 * on measured WebSocket RTT and dropped frame count.
 */
class AdaptiveBitrateController(
    private var maxBitrateMbps: Int,
    private var minBitrateMbps: Int,
    private var enabled: Boolean = true
) {
    private var currentBitrateMbps: Float = maxBitrateMbps.toFloat()
    private var healthyStreak: Int = 0

    fun configure(maxMbps: Int, minMbps: Int, enabled: Boolean) {
        this.maxBitrateMbps = maxMbps.coerceAtLeast(2)
        this.minBitrateMbps = minMbps.coerceIn(1, this.maxBitrateMbps)
        this.enabled = enabled
        this.currentBitrateMbps = this.currentBitrateMbps.coerceIn(
            this.minBitrateMbps.toFloat(),
            this.maxBitrateMbps.toFloat()
        )
        if (!enabled) {
            this.currentBitrateMbps = this.maxBitrateMbps.toFloat()
            this.healthyStreak = 0
        }
    }

    /**
     * Evaluates a telemetry window (~1 second). Returns the new target bitrate in bps
     * if a change exceeds 0.5 Mbps, or null if no encoder adjustment is needed.
     */
    fun onWindowSample(rttMs: Long, droppedInWindow: Int): Int? {
        if (!enabled) return null
        val prev = currentBitrateMbps
        val next = when {
            // Severe congestion / Wi-Fi blip: back off sharply to avoid frame freezes
            droppedInWindow >= 4 || rttMs >= 160L -> {
                healthyStreak = 0
                (prev * 0.72f).coerceAtLeast(minBitrateMbps.toFloat())
            }
            // Mild congestion: gentle trim
            droppedInWindow >= 1 || rttMs >= 85L -> {
                healthyStreak = 0
                (prev * 0.88f).coerceAtLeast(minBitrateMbps.toFloat())
            }
            // Healthy link: ramp smoothly back up toward crisp full bitrate
            rttMs in 0L..45L && droppedInWindow == 0 -> {
                healthyStreak++
                if (healthyStreak >= 2) {
                    (prev + 1.0f).coerceAtMost(maxBitrateMbps.toFloat())
                } else {
                    prev
                }
            }
            else -> prev
        }
        currentBitrateMbps = next
        return if (kotlin.math.abs(next - prev) >= 0.5f) {
            (next * 1_000_000f).toInt()
        } else {
            null
        }
    }

    fun getCurrentBitrateMbps(): Float = currentBitrateMbps
}
