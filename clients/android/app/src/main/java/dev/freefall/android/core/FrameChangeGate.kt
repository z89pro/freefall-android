package dev.freefall.android.core

import kotlin.math.abs

/**
 * Downscaled frame geometry computed with an integer whole-factor divisor.
 */
data class FrameDimensions(
    val width: Int,
    val height: Int,
    val downscaleFactor: Int,
)

/**
 * Decision from [FrameChangeGate] for whether to transmit a captured frame.
 */
data class FrameDiffResult(
    val shouldSend: Boolean,
    val changeRatio: Double,
    val changedRect: List<Int>? = null,
)

/**
 * Suppresses unchanged frames to save bandwidth and model tokens, while periodically
 * sending a heartbeat frame so the brain knows the stream is alive.
 */
class FrameChangeGate(
    private val threshold: Double = 0.015,
    private val minIntervalMs: Long = 250L,
    private val heartbeatMs: Long = 5000L,
    private val pixelDeltaThreshold: Int = 12,
) {
    private var lastSamples: ByteArray? = null
    private var lastWidth: Int = 0
    private var lastHeight: Int = 0
    private var lastSentMs: Long = Long.MIN_VALUE

    fun evaluate(
        lumaSamples: ByteArray,
        sampleWidth: Int,
        sampleHeight: Int,
        timestampMs: Long,
        force: Boolean = false,
    ): FrameDiffResult {
        val prev = lastSamples
        val sizeChanged = prev == null ||
            prev.size != lumaSamples.size ||
            lastWidth != sampleWidth ||
            lastHeight != sampleHeight

        val elapsed = if (lastSentMs == Long.MIN_VALUE) Long.MAX_VALUE else timestampMs - lastSentMs
        if (!force && !sizeChanged && elapsed < minIntervalMs) {
            return FrameDiffResult(shouldSend = false, changeRatio = 0.0)
        }

        if (prev == null || sizeChanged) {
            commit(lumaSamples, sampleWidth, sampleHeight, timestampMs)
            return FrameDiffResult(shouldSend = true, changeRatio = 1.0, changedRect = emptyList())
        }

        var changedCount = 0
        var minX = Int.MAX_VALUE
        var minY = Int.MAX_VALUE
        var maxX = Int.MIN_VALUE
        var maxY = Int.MIN_VALUE

        for (i in lumaSamples.indices) {
            val a = lumaSamples[i].toInt() and 0xFF
            val b = prev[i].toInt() and 0xFF
            if (abs(a - b) >= pixelDeltaThreshold) {
                changedCount++
                val y = i / sampleWidth
                val x = i % sampleWidth
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
            }
        }

        val ratio = if (lumaSamples.isEmpty()) 0.0 else changedCount.toDouble() / lumaSamples.size.toDouble()
        val heartbeatDue = elapsed >= heartbeatMs
        val shouldSend = force || heartbeatDue || ratio >= threshold
        return if (shouldSend) {
            commit(lumaSamples, sampleWidth, sampleHeight, timestampMs)
            val rect = if (changedCount > 0) {
                listOf(minX, minY, (maxX - minX) + 1, (maxY - minY) + 1)
            } else {
                emptyList()
            }
            FrameDiffResult(shouldSend = true, changeRatio = ratio, changedRect = rect)
        } else {
            FrameDiffResult(shouldSend = false, changeRatio = ratio)
        }
    }

    fun reset() {
        lastSamples = null
        lastWidth = 0
        lastHeight = 0
        lastSentMs = Long.MIN_VALUE
    }

    private fun commit(samples: ByteArray, width: Int, height: Int, timestampMs: Long) {
        lastSamples = samples.copyOf()
        lastWidth = width
        lastHeight = height
        lastSentMs = timestampMs
    }

    companion object {
        /**
         * Computes a whole-factor integer downscale so the output width is at most [maxWidth]
         * without fractional blur resampling.
         */
        fun wholeFactorDownscale(srcWidth: Int, srcHeight: Int, maxWidth: Int): FrameDimensions {
            require(srcWidth > 0 && srcHeight > 0) { "Source dimensions must be positive" }
            require(maxWidth > 0) { "maxWidth must be positive" }
            var factor = 1
            while ((srcWidth + factor - 1) / factor > maxWidth && factor < srcWidth) {
                factor++
            }
            val outW = (srcWidth / factor).coerceAtLeast(1)
            val outH = (srcHeight / factor).coerceAtLeast(1)
            return FrameDimensions(width = outW, height = outH, downscaleFactor = factor)
        }

        /**
         * Subsamples ARGB pixel rows into a compact luma array for fast change detection.
         */
        fun sampleLumaFromArgb(
            argbPixels: IntArray,
            width: Int,
            height: Int,
            stride: Int = 8,
        ): Triple<ByteArray, Int, Int> {
            val step = stride.coerceAtLeast(1)
            val sw = ((width + step - 1) / step).coerceAtLeast(1)
            val sh = ((height + step - 1) / step).coerceAtLeast(1)
            val out = ByteArray(sw * sh)
            var idx = 0
            var y = 0
            while (y < height && idx < out.size) {
                var x = 0
                val rowOffset = y * width
                while (x < width && idx < out.size) {
                    val p = argbPixels[rowOffset + x]
                    val r = (p ushr 16) and 0xFF
                    val g = (p ushr 8) and 0xFF
                    val b = p and 0xFF
                    out[idx++] = ((r * 3 + g * 6 + b) / 10).toByte()
                    x += step
                }
                y += step
            }
            return Triple(out, sw, sh)
        }
    }
}
