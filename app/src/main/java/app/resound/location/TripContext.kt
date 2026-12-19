package app.resound.location

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.os.SystemClock

/** 保存检测到的时间段。位置与步数只用于当前判断，不写进这份记录。 */
internal class TripContext(context: Context) : SensorEventListener {
    private val prefs = context.getSharedPreferences("echo-trip-context", Context.MODE_PRIVATE)
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val periods = prefs.getString("periods", "").orEmpty().split(';').mapNotNull {
        val parts = it.split(',')
        val start = parts.firstOrNull()?.toLongOrNull() ?: return@mapNotNull null
        val end = parts.getOrNull(1)?.toLongOrNull() ?: return@mapNotNull null
        (start..end).takeUnless { range -> range.isEmpty() }
    }.toMutableList()
    private var enabled = false
    private var listening = false
    private var previousFix: Location? = null
    private var firstStep = 0L
    private var lastStep = 0L
    private var steps = 0

    @Synchronized fun setActive(active: Boolean) {
        if (enabled != active) {
            enabled = active
            previousFix = null
            steps = 0
        }
        if (!active && listening) {
            sensors.unregisterListener(this)
            listening = false
        }
        if (active && !listening) sensors.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)?.let {
            try { listening = sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
            catch (_: SecurityException) { /* 定位仍可独立判断 */ }
        }
    }

    @Synchronized fun onFix(fix: Location) {
        if (!enabled || !fix.hasAccuracy() || fix.accuracy > 60f || fix.time <= 0) return
        val age = SystemClock.elapsedRealtimeNanos() - fix.elapsedRealtimeNanos
        if (age !in 0L..120_000_000_000L) return
        val previous = previousFix
        if (previous != null && fix.time - previous.time < 20_000) return
        previousFix = Location(fix)
        if (previous == null) return
        val gap = fix.time - previous.time
        if (gap > 6 * 60_000) return
        val distance = previous.distanceTo(fix)
        val uncertainty = previous.accuracy + fix.accuracy
        if (distance - uncertainty > maxOf(30f, gap / 1000f * 0.65f)) record(previous.time, fix.time)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    @Synchronized override fun onSensorChanged(event: SensorEvent) {
        if (!enabled) return
        val at = System.currentTimeMillis() - (SystemClock.elapsedRealtimeNanos() - event.timestamp) / 1_000_000
        if (steps == 0 || at - lastStep !in 150L..2_500L) {
            firstStep = at
            steps = 0
        }
        lastStep = at
        steps++
        if (steps == 5 || steps % 20 == 0) record(firstStep, at)
    }

    private fun record(start: Long, end: Long) {
        if (start >= end) return
        val from = start
        val near = periods.filter { it.first <= end + HOLD_MS && it.last >= from - HOLD_MS }
        periods.removeAll(near.toSet())
        periods.add(minOf(from, near.minOfOrNull { it.first } ?: from)..maxOf(end, near.maxOfOrNull { it.last } ?: end))
        periods.removeAll { it.last < System.currentTimeMillis() - HISTORY_MS }
        periods.sortBy { it.first }
        while (periods.size > 4096) periods.removeAt(0)
        persist()
    }

    private fun persist() {
        prefs.edit().putString("periods", periods.joinToString(";") { "${it.first},${it.last}" }).apply()
    }

    @Synchronized fun remove(start: Long, end: Long) {
        if (start >= end) return
        val retained = periods.flatMap { range ->
            if (range.last <= start || range.first >= end) listOf(range) else buildList {
                if (range.first < start) add(range.first..start)
                if (range.last > end) add(end..range.last)
            }
        }
        periods.clear()
        periods.addAll(retained)
        previousFix = null
        steps = 0
        persist()
    }

    @Synchronized fun between(start: Long, end: Long): List<LongRange> =
        periods.mapNotNull {
            val from = maxOf(start, it.first)
            val to = minOf(end, it.last)
            (from..to).takeIf { from < to }
        }

    private companion object {
        const val HOLD_MS = 2 * 60_000L
        const val HISTORY_MS = 30 * 86_400_000L
    }
}
