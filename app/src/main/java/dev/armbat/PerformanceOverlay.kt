package dev.armbat

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Process
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.app.AlertDialog
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.CheckBox
import android.widget.ScrollView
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
    private val labels = arrayOf("FPS", "Frame time", "CPU usage", "RAM (RSS)", "GPU usage", "Threads", "FPS graph")
    private fun selected(context: Context) = labels.indices.map { prefs(context).getBoolean("metric_$it", it != 4) }
    fun configure(context: Context) {
        val p = prefs(context)
        val panel = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 8, 24, 8) }
        val checks = labels.mapIndexed { i, label -> CheckBox(context).apply { text = label; isChecked = selected(context)[i]; panel.addView(this) } }
        val compact = CheckBox(context).apply { text = "Compact mode"; isChecked = p.getBoolean("compact", false); panel.addView(this) }
        val left = CheckBox(context).apply { text = "Align left"; isChecked = p.getBoolean("left", false); panel.addView(this) }
        val bottom = CheckBox(context).apply { text = "Align bottom"; isChecked = p.getBoolean("bottom", false); panel.addView(this) }
        fun slider(label: String, key: String, min: Int, max: Int, default: Int): SeekBar {
            panel.addView(TextView(context).apply { text = label })
            return SeekBar(context).apply { this.max = max - min; progress = p.getInt(key, default).coerceIn(min, max) - min; panel.addView(this) }
        }
        val opacity = slider("Opacity", "opacity", 30, 100, 85)
        val scale = slider("Scale", "scale", 70, 130, 100)
        AlertDialog.Builder(context).setTitle("Performance overlay")
            .setView(ScrollView(context).apply { addView(panel) })
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val edit = p.edit()
                checks.forEachIndexed { i, check -> edit.putBoolean("metric_$i", check.isChecked) }
                edit.putBoolean("compact", compact.isChecked).putBoolean("left", left.isChecked)
                    .putBoolean("bottom", bottom.isChecked).putInt("opacity", opacity.progress + 30)
                    .putInt("scale", scale.progress + 70).apply()
            }.show()
    }
    @JvmStatic private external fun nativeEnabled(enabled: Boolean)
    @JvmStatic private external fun nativeCount(draws: Boolean): Long
    private var active: Meter? = null

    fun attach(frame: FrameLayout) {
        if (active?.parent === frame) return
        active?.let { (it.parent as? FrameLayout)?.removeView(it) }
        active = null
        if (!enabled(frame.context) || selected(frame.context).none { it }) return
        val meter = Meter(frame.context)
        active = meter
        frame.addView(meter, FrameLayout.LayoutParams(-2, -2, (if (prefs(frame.context).getBoolean("bottom", false)) Gravity.BOTTOM else Gravity.TOP) or
            (if (prefs(frame.context).getBoolean("left", false)) Gravity.START else Gravity.END)))
    }

    fun detach(frame: FrameLayout) {
        active?.takeIf { it.parent === frame }?.let {
            frame.removeView(it)
            if (active === it) active = null
        }
    }

    private class Meter(context: Context) : View(context) {
        private val metrics = selected(context)
        private val compact = prefs(context).getBoolean("compact", false)
        private val unit = resources.displayMetrics.density * prefs(context).getInt("scale", 100).coerceIn(70, 130) / 100f
        private val opacity = prefs(context).getInt("opacity", 85).coerceIn(30, 100)
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        private val history = FloatArray(60)
        private var count = 0
        private var cursor = 0
        private var values = Array(6) { "—" }
        private val frames = metrics[0] || metrics[1] || metrics[6]
        private var worker: ScheduledExecutorService? = null
        @Volatile private var generation = 0L

        private fun sampler(token: Long) = object : Runnable {
            private var previous: PerformanceSample? = null
            override fun run() {
                if (generation != token) return
                val now = PerformanceSample(SystemClock.elapsedRealtime(), if (metrics[2]) Process.getElapsedCpuTime() else 0L,
                    if (frames) nativeCount(false) else 0L, if (frames) nativeCount(true) else 0L)
                val rates = previous?.let { now.ratesSince(it) }
                previous = now
                val status = if (!metrics[3] && !metrics[5]) emptyList() else runCatching { File("/proc/self/status").readLines() }.getOrDefault(emptyList())
                fun field(key: String) = status.firstOrNull { it.startsWith("$key:") }
                    ?.substringAfter(':')?.trim()?.substringBefore(' ')?.substringBefore('\t')?.toLongOrNull()
                val ram = field("VmRSS")?.let { "${it / 1024} MiB" } ?: "N/A"
                val threads = field("Threads")?.toString() ?: "N/A"
                val display = arrayOf(
                    rates?.let { String.format(Locale.US, "%s%.1f FPS", if (it.estimated) "~" else "", it.fps) } ?: "—",
                    rates?.frameMs?.let { String.format(Locale.US, "%.1f ms avg", it) } ?: "—",
                    rates?.let { String.format(Locale.US, "%.0f%% / core", it.cpuPercent) } ?: "—",
                    ram, "N/A", threads)
                post {
                    if (generation == token &&
                        isAttachedToWindow &&
                        active === this@Meter) {
                        values = display
                        if (metrics[6] && rates != null) {
                            history[cursor] = rates.fps.toFloat()
                            cursor = (cursor + 1) % history.size
                            count = (count + 1).coerceAtMost(history.size)
                        }
                        invalidate()
                    }
                }
            }
        }
        init {
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val rows = metrics.take(6).count { it }
            val h = 16 + (if (compact) 0 else 22) + rows * (if (compact) 18 else 29) + (if (metrics[6]) 48 else 0)
            setMeasuredDimension(resolveSize(((if (compact) 156 else 192) * unit).toInt(), widthMeasureSpec),
                resolveSize((h * unit).toInt(), heightMeasureSpec))
        }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            canvas.save()
            canvas.scale(unit, unit)
            val w = width / unit
            val h = height / unit
            paint.color = Color.argb(opacity * 255 / 100, 12, 18, 25)
            canvas.drawRoundRect(0f, 0f, w, h, 9f, 9f, paint)
            paint.color = Color.rgb(64, 210, 185)
            canvas.drawRoundRect(0f, 8f, 2f, h - 8f, 1f, 1f, paint)
            var y = 15f
            fun line(text: String, x: Float, baseline: Float, size: Float, color: Int, bold: Boolean = false) {
                paint.color = color; paint.textSize = size
                paint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                canvas.drawText(text, x, baseline, paint)
            }
            if (!compact) { line("ARMBAT PERFORMANCE", 9f, y, 11f, Color.rgb(64, 210, 185), true); y += 22f }
            for (i in 0..5) if (metrics[i]) {
                val color = if (i == 0) Color.rgb(80, 235, 160) else Color.WHITE
                if (compact) {
                    line(labels[i], 9f, y, 10f, Color.LTGRAY)
                    line(values[i], 76f, y, 10f, color, true); y += 18f
                } else {
                    line(labels[i].uppercase(Locale.US), 9f, y, 9f, Color.LTGRAY)
                    line(values[i], 9f, y + 15f, 14f, color, true); y += 29f
                }
            }
            if (metrics[6] && count > 1) {
                val peak = maxOf(60f, history.maxOrNull() ?: 60f)
                path.reset()
                for (i in 0 until count) {
                    val x = 9f + (w - 18f) * i / (history.size - 1)
                    val v = history[(cursor - count + i + history.size) % history.size]
                    val gy = y + 32f - 32f * v / peak
                    if (i == 0) path.moveTo(x, gy) else path.lineTo(x, gy)
                }
                paint.color = Color.rgb(64, 210, 185); paint.style = Paint.Style.STROKE; paint.strokeWidth = 1.5f
                canvas.drawPath(path, paint); paint.style = Paint.Style.FILL
            }
            canvas.restore()
        }
        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            nativeEnabled(frames)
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
