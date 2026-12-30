package local.camera.android

import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.IBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Makes the photos of a series one after the other, also when the camera is closed meanwhile. */
object Darkroom {
    /** More would not fit into the memory. */
    const val ROOM = 2

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val one = Mutex()
    private val count = MutableStateFlow(0)

    /** How many are not done yet. */
    val waiting: StateFlow<Int> = count.asStateFlow()

    fun develop(context: Context, work: () -> Uri, done: (Result<Uri>) -> Unit) {
        count.update { it + 1 }
        // Android leaves the app alone while a service runs, for as long as this takes
        runCatching { context.startService(Intent(context, Open::class.java)) }
        scope.launch {
            val result = one.withLock { runCatching(work) }
            count.update { it - 1 }
            if (count.value == 0) context.stopService(Intent(context, Open::class.java))
            done(result)
        }
    }

    class Open : Service() {
        override fun onBind(intent: Intent?): IBinder? = null
        override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_NOT_STICKY
    }
}
