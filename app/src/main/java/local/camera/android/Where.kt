package local.camera.android

import android.Manifest.permission
import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock

/** Where the phone is, for photos that should keep it. Asked for only while the camera is open and the setting is on. */
object Where {
    @Volatile
    private var last: Location? = null

    /** The place, if it is known and not old. */
    val now: Location? get() = last?.takeIf { SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos < OLD }

    fun allowed(context: Context) = context.has(permission.ACCESS_COARSE_LOCATION) || context.has(permission.ACCESS_FINE_LOCATION)

    @SuppressLint("MissingPermission")
    fun ask(context: Context) {
        if (!Settings.of(context).place || !allowed(context)) return
        val manager = context.getSystemService(LocationManager::class.java)
        val providers = manager.getProviders(true)
        // What is known already is better than nothing until the answer comes
        providers.mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.elapsedRealtimeNanos }?.let(::keep)
        val provider = listOf(LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).firstOrNull { it in providers } ?: return
        runCatching { manager.getCurrentLocation(provider, null, context.mainExecutor) { it?.let(::keep) } }
    }

    fun forget() {
        last = null
    }

    private fun keep(found: Location) {
        if (found.elapsedRealtimeNanos >= (last?.elapsedRealtimeNanos ?: 0)) last = found
    }

    private const val OLD = 10 * 60 * 1_000_000_000L
}
