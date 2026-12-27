package com.example.game.engine

import com.example.BuildConfig
import com.example.game.network.SafeLog
import kotlin.math.ceil

/**
 * Lightweight, allocation-free circular-buffer frame timer for Phase 1 freeze diagnosis.
 * Measures `engine.update()` and `renderer.render()` / `renderDuel()` separately on the UI thread.
 * Debug logging is strictly gated behind [BuildConfig.DEBUG] via [SafeLog].
 */
class FramePerfMonitor(
    private val streamLabel: String = "GAME",
    private val capacity: Int = DEFAULT_CAPACITY
) {
    init {
        require(capacity >= 16) { "capacity must be >= 16" }
    }

    data class PerfSnapshot(
        val sampleCount: Int,
        val totalFrames: Long,
        val p50Ms: Double,
        val p90Ms: Double,
        val p95Ms: Double,
        val p99Ms: Double,
        val maxMs: Double,
        val over16Ms: Long,
        val over33Ms: Long,
        val over50Ms: Long
    ) {
        fun formatLine(label: String): String =
            "$label n=$sampleCount total=$totalFrames " +
                "P50=${"%.3f".format(p50Ms)}ms " +
                "P90=${"%.3f".format(p90Ms)}ms " +
                "P95=${"%.3f".format(p95Ms)}ms " +
                "P99=${"%.3f".format(p99Ms)}ms " +
                "MAX=${"%.3f".format(maxMs)}ms " +
                ">16.7ms=$over16Ms >33.3ms=$over33Ms >50ms=$over50Ms"
    }

    private class RingSeries(private val cap: Int) {
        private val samples = LongArray(cap)
        private val scratch = LongArray(cap)
        private var writeIndex = 0
        private var filled = 0
        private var totalCount = 0L
        private var maxNanos = 0L
        private var over16Count = 0L
        private var over33Count = 0L
        private var over50Count = 0L

        fun record(durationNanos: Long) {
            val safeNanos = if (durationNanos >= 0L) durationNanos else 0L
            samples[writeIndex] = safeNanos
            writeIndex++
            if (writeIndex >= cap) writeIndex = 0
            if (filled < cap) filled++
            totalCount++
            if (safeNanos > maxNanos) maxNanos = safeNanos
            if (safeNanos > THRESHOLD_16_67_MS_NS) over16Count++
            if (safeNanos > THRESHOLD_33_33_MS_NS) over33Count++
            if (safeNanos > THRESHOLD_50_MS_NS) over50Count++
        }

        fun reset() {
            samples.fill(0L)
            writeIndex = 0
            filled = 0
            totalCount = 0L
            maxNanos = 0L
            over16Count = 0L
            over33Count = 0L
            over50Count = 0L
        }

        fun snapshot(): PerfSnapshot {
            val count = filled
            if (count == 0) {
                return PerfSnapshot(0, 0L, 0.0, 0.0, 0.0, 0.0, 0.0, 0L, 0L, 0L)
            }
            System.arraycopy(samples, 0, scratch, 0, count)
            java.util.Arrays.sort(scratch, 0, count)
            return PerfSnapshot(
                sampleCount = count,
                totalFrames = totalCount,
                p50Ms = percentileMs(scratch, count, 0.50),
                p90Ms = percentileMs(scratch, count, 0.90),
                p95Ms = percentileMs(scratch, count, 0.95),
                p99Ms = percentileMs(scratch, count, 0.99),
                maxMs = maxNanos / NS_PER_MS,
                over16Ms = over16Count,
                over33Ms = over33Count,
                over50Ms = over50Count
            )
        }

        private fun percentileMs(sorted: LongArray, count: Int, p: Double): Double {
            val idx = (ceil(p * count).toInt() - 1).coerceIn(0, count - 1)
            return sorted[idx] / NS_PER_MS
        }
    }

    private val updateSeries = RingSeries(capacity)
    private val renderSeries = RingSeries(capacity)
    private var framesSinceLastLog = 0

    fun recordUpdateNanos(durationNanos: Long, isDebug: Boolean = BuildConfig.DEBUG) {
        updateSeries.record(durationNanos)
        if (isDebug) {
            framesSinceLastLog++
            if (framesSinceLastLog >= LOG_INTERVAL_FRAMES) {
                framesSinceLastLog = 0
                SafeLog.d(
                    tag = LOG_TAG,
                    message = updateSeries.snapshot().formatLine("${streamLabel}_UPDATE") +
                        " | " + renderSeries.snapshot().formatLine("${streamLabel}_RENDER"),
                    isDebug = true
                )
            }
        }
    }

    fun recordRenderNanos(durationNanos: Long) {
        renderSeries.record(durationNanos)
    }

    fun updateSnapshot(): PerfSnapshot = updateSeries.snapshot()

    fun renderSnapshot(): PerfSnapshot = renderSeries.snapshot()

    fun reset() {
        updateSeries.reset()
        renderSeries.reset()
        framesSinceLastLog = 0
    }

    companion object {
        const val DEFAULT_CAPACITY = 1024
        private const val LOG_INTERVAL_FRAMES = 300
        private const val LOG_TAG = "HeliwarPerf"
        private const val NS_PER_MS = 1_000_000.0
        const val THRESHOLD_16_67_MS_NS = 16_670_000L
        const val THRESHOLD_33_33_MS_NS = 33_330_000L
        const val THRESHOLD_50_MS_NS = 50_000_000L
    }
}
