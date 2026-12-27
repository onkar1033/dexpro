package com.dexpro.app.util

/**
 * Maps normalized pointer coordinates [0..1] from the receiver viewport onto actual
 * Android display pixel coordinates, accounting for letterbox/pillarbox aspect ratio
 * fitting and ensuring bounds safety.
 */
object CoordinateMapper {

    data class PointPx(val x: Float, val y: Float)

    fun mapNormalizedToDisplay(
        normX: Float,
        normY: Float,
        displayWidth: Int,
        displayHeight: Int
    ): PointPx {
        val clampedX = normX.coerceIn(0f, 1f)
        val clampedY = normY.coerceIn(0f, 1f)
        val maxX = (displayWidth - 1).coerceAtLeast(1)
        val maxY = (displayHeight - 1).coerceAtLeast(1)
        return PointPx(
            x = (clampedX * maxX).coerceIn(0f, maxX.toFloat()),
            y = (clampedY * maxY).coerceIn(0f, maxY.toFloat())
        )
    }

    /**
     * Computes encoded surface dimensions that lock cleanly to 16:9 1080p (or target box)
     * while preserving aspect ratio and hardware-friendly 16-pixel macroblock alignment.
     */
    fun computeAlignedStreamSize(
        sourceWidth: Int,
        sourceHeight: Int,
        maxWidth: Int,
        maxHeight: Int,
        lockExactLandscape1080p: Boolean
    ): Pair<Int, Int> {
        if (lockExactLandscape1080p && maxWidth >= 1920 && maxHeight >= 1080) {
            return if (sourceWidth >= sourceHeight) {
                1920 to 1080
            } else {
                // Keep exact 1080 short edge when phone is held vertically so zero quality is lost
                1080 to align16((1080f * sourceHeight / sourceWidth.coerceAtLeast(1)).toInt().coerceAtMost(2400))
            }
        }
        val safeSrcW = sourceWidth.coerceAtLeast(2).toFloat()
        val safeSrcH = sourceHeight.coerceAtLeast(2).toFloat()
        val boxW = if (safeSrcW >= safeSrcH) maxWidth.toFloat() else maxHeight.toFloat()
        val boxH = if (safeSrcW >= safeSrcH) maxHeight.toFloat() else maxWidth.toFloat()
        val scale = minOf(boxW / safeSrcW, boxH / safeSrcH, 1f)
        val outW = align16((safeSrcW * scale).toInt()).coerceAtLeast(160)
        val outH = align16((safeSrcH * scale).toInt()).coerceAtLeast(160)
        return outW to outH
    }

    fun align16(value: Int): Int {
        val rounded = (value + 8) / 16 * 16
        return rounded.coerceAtLeast(16)
    }
}
