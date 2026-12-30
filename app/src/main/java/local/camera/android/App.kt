package local.camera.android

import android.app.Application
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class App : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        // Escale's widget shows the newest photos
        scope.launch { Shots.last(this@App).map { it?.uri }.distinctUntilChanged().drop(1).collect { ShareWithEscale.changed(this@App) } }
        scope.launch {
            fun shortcut(what: String, name: Int, icon: Int) = ShortcutInfo.Builder(this@App, what).setShortLabel(getString(name)).setIcon(Icon.createWithResource(this@App, icon))
                .setIntent(MainActivity.intent(this@App, what).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)).build()
            getSystemService(ShortcutManager::class.java).setDynamicShortcuts(listOf(
                shortcut("photo", R.string.photo, R.drawable.ic_shortcut_photo), shortcut("selfie", R.string.selfie, R.drawable.ic_shortcut_selfie),
                shortcut("video", R.string.video, R.drawable.ic_shortcut_video), shortcut("night", R.string.night, R.drawable.ic_shortcut_night),
            ))
        }
    }
}
