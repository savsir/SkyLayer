package com.savsir.skylayer.engine.lockscreen

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.savsir.skylayer.SkyLayerApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch

/**
 * Re-binds SkyLayer to the lock screen after a reboot, so the Shizuku lock-screen wallpaper keeps
 * working. It only tries when the user turned the feature on; if Shizuku is not running yet (the
 * common case right after boot without root) the attempt is a no-op and [com.savsir.skylayer
 * .MainActivity] retries the next time the app is opened.
 */
class LockWallpaperBootReceiver : BroadcastReceiver() {

    @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED &&
            intent?.action != Intent.ACTION_LOCKED_BOOT_COMPLETED
        ) return
        if (!ShizukuLockWallpaper.isShizukuRunning()) return

        val app = context.applicationContext as? SkyLayerApp ?: return
        val pending = goAsync()
        GlobalScope.launch(Dispatchers.IO) {
            try {
                val targetName = app.container.preferences.getLockShizukuTarget() ?: return@launch
                val target = runCatching { ShizukuLockWallpaper.Target.valueOf(targetName) }.getOrNull()
                    ?: return@launch
                val result = ShizukuLockWallpaper.apply(context, target)
                Log.i("SkyLayerLockShizuku", "boot re-bind $target -> $result")
            } finally {
                pending.finish()
            }
        }
    }
}
