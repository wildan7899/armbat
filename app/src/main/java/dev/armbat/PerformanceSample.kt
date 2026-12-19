package dev.armbat

internal data class PerformanceSample(val timeMs: Long, val cpuMs: Long, val swaps: Long, val draws: Long) {
    fun ratesSince(old: PerformanceSample): PerformanceRates? {
        val elapsed = timeMs - old.timeMs
        if (elapsed <= 0 || cpuMs < old.cpuMs || swaps < old.swaps || draws < old.draws) return null
        val swapDelta = swaps - old.swaps
        val drawDelta = draws - old.draws
        // Prefer confirmed swaps, not their sum with estimated framework draws.
        val frames = if (swapDelta > 0) swapDelta else drawDelta
        return PerformanceRates(frames * 1000.0 / elapsed,
            if (frames == 0L) null else elapsed.toDouble() / frames,
            (cpuMs - old.cpuMs) * 100.0 / elapsed, swapDelta == 0L && drawDelta > 0)
    }
}
internal data class PerformanceRates(val fps: Double, val frameMs: Double?, val cpuPercent: Double, val estimated: Boolean)
