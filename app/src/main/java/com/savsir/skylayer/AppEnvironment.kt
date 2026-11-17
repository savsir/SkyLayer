package com.savsir.skylayer

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.savsir.skylayer.engine.SkyLayerWallpaperService

/** Facts about this installation that several components need. */
object AppEnvironment {

    /** When this APK was installed or last updated; 0 if unknown. */
    fun packageUpdateTime(context: Context): Long = runCatching {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, 0)
        }
        info.lastUpdateTime
    }.getOrDefault(0L)

    /**
     * Changes with every install of a new APK, even when versionCode was not bumped (local and
     * contributor builds). Use it for anything that must not survive a code change, such as
     * pre-rendered clips or "this device failed" flags.
     */
    fun buildStamp(context: Context): String =
        "${BuildConfig.VERSION_CODE}-${packageUpdateTime(context)}"

    /** Whether SkyLayer is the live wallpaper on the home screen or the lock screen. */
    fun isSkyLayerWallpaperActive(context: Context): Boolean {
        val wm = WallpaperManager.getInstance(context)
        val serviceComponent = ComponentName(context, SkyLayerWallpaperService::class.java)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val sysComp = runCatching { wm.getWallpaperInfo(WallpaperManager.FLAG_SYSTEM)?.component }.getOrNull()
            val lockComp = runCatching { wm.getWallpaperInfo(WallpaperManager.FLAG_LOCK)?.component }.getOrNull()
            sysComp == serviceComponent || lockComp == serviceComponent
        } else {
            runCatching { wm.wallpaperInfo?.component }.getOrNull() == serviceComponent
        }
    }
}
