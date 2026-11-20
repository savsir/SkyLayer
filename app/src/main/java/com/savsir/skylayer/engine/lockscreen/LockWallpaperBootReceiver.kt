package com.savsir.skylayer.engine.lockscreen

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.savsir.skylayer.SkyLayerApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch

/**
 * Re-binds SkyLayer to the lock screen after a reboot, in case the OEM reset it. Shizuku's binder
 * reaches a freshly started process asynchronously, so this waits for it for a while (rooted
 * Shizuku starts at boot). Without root Shizuku is usually not running yet; then
 * [com.savsir.skylayer.MainActivity] retries the next time the app is opened.
 */
class LockWallpaperBootReceiver : BroadcastReceiver() {

    @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return

        val app = context.applicationContext as? SkyLayerApp ?: return
        val pending = goAsync()
        GlobalScope.launch(Dispatchers.IO) {
            try {
                val prefs = app.container.preferences
                if (!prefs.isLockShizukuEnabled()) return@launch
                if (!ShizukuLockWallpaper.awaitBinder(BINDER_WAIT_MS)) return@launch
                ShizukuLockWallpaper.reassertIfNeeded(app, prefs)
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        // Well under the ~60 s limit for a background broadcast handled with goAsync()
        const val BINDER_WAIT_MS = 30_000L
    }
}
