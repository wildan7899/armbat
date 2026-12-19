package dev.armbat

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Process
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/** Host-only overlay; never inserted into the guest decor or its input tree. */
object PerformanceOverlay {
    private const val KEY = "enabled"
    private fun prefs(context: Context) = context.getSharedPreferences("performance_overlay", Context.MODE_PRIVATE)
    fun enabled(context: Context) = prefs(context).getBoolean(KEY, false)
    fun setEnabled(context: Context, enabled: Boolean) { prefs(context).edit().putBoolean(KEY, enabled).apply() }
    @JvmStatic private external fun nativeEnabled(enabled: Boolean)
    @JvmStatic private external fun nativeCount(draws: Boolean): Long
    private var active: Meter? = null

    fun attach(frame: FrameLayout) {
        if (active?.parent === frame) return
        active?.let { (it.parent as? FrameLayout)?.removeView(it) }
        active = null
        if (!enabled(frame.context)) return
        val meter = Meter(frame.context)
        active = meter
        frame.addView(meter, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END))
    }

    fun detach(frame: FrameLayout) {
        active?.takeIf { it.parent === frame }?.let {
            frame.removeView(it)
            if (active === it) active = null
        }
    }

    private class Meter(context: Context) : TextView(context) {
        private var worker: ScheduledExecutorService? = null
        @Volatile private var generation = 0L

        private fun sampler(token: Long) = object : Runnable {
            private var previous: PerformanceSample? = null
            override fun run() {
                if (generation != token) return
                val now = PerformanceSample(SystemClock.elapsedRealtime(), Process.getElapsedCpuTime(),
                    nativeCount(false), nativeCount(true))
                val rates = previous?.let { now.ratesSince(it) }
                previous = now
                val status = runCatching { File("/proc/self/status").readLines() }.getOrDefault(emptyList())
                fun field(key: String) = status.firstOrNull { it.startsWith("$key:") }
                    ?.substringAfter(':')?.trim()?.substringBefore(' ')?.substringBefore('\t')?.toLongOrNull()
                val ram = field("VmRSS")?.let { "${it / 1024} MiB" } ?: "N/A"
                val threads = field("Threads")?.toString() ?: "N/A"
                val display = if (rates == null) "Sampling…" else String.format(Locale.US,
                    "%s %.1f | %s ms\nCPU %.0f%% (1 core) | RSS %s\nGPU N/A | Threads %s",
                    if (rates.estimated) "FPS~" else "FPS", rates.fps,
                    rates.frameMs?.let { String.format(Locale.US, "%.1f", it) } ?: "—",
                    rates.cpuPercent, ram, threads)
                post {
                    if (generation == token &&
                        isAttachedToWindow &&
                        active === this@Meter) {
                        text = display
                    }
                }
            }
        }
        init {
            setTextColor(Color.rgb(130, 240, 160))
            setBackgroundColor(0xCC101010.toInt())
            typeface = Typeface.MONOSPACE
            textSize = 11f
            val pad = (6 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            text = "Sampling…"
        }
        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            nativeEnabled(true)
            worker?.shutdownNow()
            val token = ++generation
            worker = Executors.newSingleThreadScheduledExecutor()
            worker?.scheduleWithFixedDelay(
                sampler(token), 0, 1, TimeUnit.SECONDS
            )
        }
        override fun onDetachedFromWindow() {
            generation++
            worker?.shutdownNow()
            worker = null
            if (active === this) {
                nativeEnabled(false)
            }
            super.onDetachedFromWindow()
        }
    }
}
