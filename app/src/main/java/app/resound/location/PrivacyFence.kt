package app.resound.location

import android.content.Context
import android.location.Location
import android.os.SystemClock
import app.resound.capture.CaptureService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

internal data class Zone(val lat: Double, val lng: Double, val radius: Int)
internal data class FenceState(val zones: List<Zone> = emptyList(), val enabled: Boolean = false,
    val stop: Boolean = true, val inside: Boolean = false, val unknown: Boolean = true,
    val locked: Boolean = false, val enter: Int = 0, val exit: Int = 60) {
    fun afterFix(hit: Boolean, elapsed: Long): FenceState {
        val confirmed = elapsed >= (if (hit) enter else exit) * 1000L
        return copy(inside = if (confirmed) hit else inside, unknown = false, locked = locked || hit)
    }
    val paused get() = enabled && stop && (inside || unknown)
    val blocked get() = locked || (enabled && (inside || unknown))
}

internal fun boundary(distance: Double, accuracy: Float, radius: Int, inside: Boolean) =
    distance <= radius + accuracy + if (inside) 40 else 0

internal object PrivacyFence {
    val state = MutableStateFlow(FenceState())
    private lateinit var prefs: android.content.SharedPreferences
    private var last = -1L
    private var pending: Boolean? = null
    private var since = 0L
    val blocked get() = state.value.blocked
    fun guard() { if (blocked) throw java.io.IOException("隐私区域已暂停外发") }

    fun init(context: Context) {
        prefs = context.getSharedPreferences("echo-private-zones", Context.MODE_PRIVATE)
        val zones = prefs.getStringSet("zones", emptySet()).orEmpty().sorted().map {
            val parts = it.split(",")
            Zone(parts[0].toDouble(), parts[1].toDouble(), parts[2].toInt())
        }
        state.value = FenceState(zones, prefs.getBoolean("on",false), prefs.getBoolean("stop",true),
            prefs.getBoolean("inside",false), true, prefs.getBoolean("locked",false),
            prefs.getInt("enter",0), prefs.getInt("exit",60))
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            while (isActive) { delay(5000); expire() }
        }
    }
    @Synchronized fun lost() {
        val s = state.value
        if (s.enabled) {
            pending = null
            update(s.copy(unknown = true, locked = true))
        }
    }
    @Synchronized private fun expire() {
        val s = state.value
        if (s.enabled && !s.unknown && SystemClock.elapsedRealtime() - last > 90000) {
            pending = null
            update(s.copy(unknown = true, locked = true))
        }
    }
    @Synchronized fun configure(change: (FenceState) -> FenceState) {
        val old = state.value
        val next = change(old)
        pending = null
        last = -1
        update(next.copy(enabled = next.enabled && next.zones.isNotEmpty(), unknown = true,
            inside = false, locked = old.locked || old.inside || (old.enabled && old.unknown)))
    }
    @Synchronized fun release() {
        val s = state.value
        if (!s.enabled || (!s.inside && !s.unknown && pending != true)) update(s.copy(locked = false))
    }
    private fun update(s: FenceState) {
        if (state.value == s) return
        state.value = s
        prefs.edit().putStringSet("zones",s.zones.map { "${it.lat},${it.lng},${it.radius}" }.toSet())
            .putBoolean("on",s.enabled).putBoolean("stop",s.stop).putBoolean("inside",s.inside)
            .putBoolean("locked",s.locked).putInt("enter",s.enter).putInt("exit",s.exit).commit()
        CaptureService.recheck()
    }
    @Synchronized fun fix(f: Location) {
        val s = state.value
        if (!s.enabled || !f.hasAccuracy() || f.accuracy !in 0f..150f) return
        val at = f.elapsedRealtimeNanos / 1000000
        if (at <= last || SystemClock.elapsedRealtime() - at !in 0L..45000L) return
        last = at
        val hit = s.zones.any { boundary(Track.meters(it.lat,it.lng,f.latitude,f.longitude).toDouble(),f.accuracy,it.radius,s.inside) }
        if (pending != hit) { pending = hit; since = at }
        update(s.afterFix(hit, at - since))
    }
}
