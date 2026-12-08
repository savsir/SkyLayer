package com.savsir.skylayer.engine.lockscreen

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.os.Process
import android.provider.Settings
import android.util.Log
import com.savsir.skylayer.data.local.SkyLayerPreferences
import com.savsir.skylayer.engine.SkyLayerWallpaperService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.lsposed.hiddenapibypass.HiddenApiBypass
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper
import java.lang.reflect.Method

/**
 * Binds SkyLayer as the live wallpaper of the lock screen through Shizuku, so the whole thing is
 * automatic with no wallpaper-picker tap.
 *
 * Why this exists: Honor/MagicOS never offers a third-party live wallpaper for the lock screen in
 * its picker, but its keyguard *does* render one once the wallpaper service is bound as the lock
 * component (verified on a Magic 8 Pro, MagicOS 11). Binding a component for a specific screen needs
 * `SET_WALLPAPER_COMPONENT`, a system-signature permission a normal app cannot hold — but the ADB
 * shell holds it, and Shizuku lets the app call system services with that shell identity.
 *
 * Everything here is reflection because [WallpaperManager.setWallpaperComponentWithFlags] and the
 * `IWallpaperManager` AIDL are hidden, and the exact signature differs across Android versions and
 * OEM builds. The call is routed through [ShizukuBinderWrapper] so the system sees the shell uid.
 */
object ShizukuLockWallpaper {

    private const val TAG = "SkyLayerLockShizuku"
    const val PERMISSION_REQUEST_CODE = 4711
    private val reassertMutex = Mutex()

    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    const val SHIZUKU_DOWNLOAD_URL = "https://shizuku.rikka.app/download/"

    sealed interface Result {
        data object Success : Result
        data object ShizukuUnavailable : Result
        data object PermissionDenied : Result
        data class Failed(val reason: String) : Result
    }

    /** Shizuku app installed and its service running (binder alive). */
    fun isShizukuRunning(): Boolean =
        runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun isShizukuInstalled(context: Context): Boolean = runCatching {
        context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        true
    }.getOrDefault(false)

    /** Shizuku older than v11 uses a different permission model this app does not support. */
    fun isShizukuOutdated(): Boolean =
        isShizukuRunning() && runCatching { Shizuku.isPreV11() }.getOrDefault(false)

    fun isPermissionGranted(): Boolean = runCatching {
        isShizukuRunning() &&
            !Shizuku.isPreV11() &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    /** Requests the Shizuku permission; the result arrives on the registered listener. */
    fun requestPermission() {
        runCatching { Shizuku.requestPermission(PERMISSION_REQUEST_CODE) }
    }

    /** Intent that opens the Shizuku app (to start its service), or null if it has no launcher. */
    fun shizukuLaunchIntent(context: Context): Intent? =
        context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)

    /**
     * Waits until the Shizuku binder reaches this process. In a freshly started process (e.g. the
     * boot receiver) the binder arrives asynchronously through ShizukuProvider, so an immediate
     * [isShizukuRunning] check would almost always be false.
     */
    suspend fun awaitBinder(timeoutMs: Long): Boolean {
        if (isShizukuRunning()) return true
        val received = CompletableDeferred<Unit>()
        val listener = Shizuku.OnBinderReceivedListener { received.complete(Unit) }
        Shizuku.addBinderReceivedListener(listener)
        return try {
            // The binder may have landed between the first check and registering the listener
            if (isShizukuRunning()) true
            else withTimeoutOrNull(timeoutMs) { received.await() } != null
        } finally {
            Shizuku.removeBinderReceivedListener(listener)
        }
    }

    /** Binds SkyLayer to the lock screen. Blocking IPC — call off the main thread. */
    fun apply(context: Context): Result {
        if (!isShizukuRunning()) return Result.ShizukuUnavailable
        if (!isPermissionGranted()) return Result.PermissionDenied

        val service = SystemServiceHelper.getSystemService(Context.WALLPAPER_SERVICE)
            ?: return Result.Failed("wallpaper service handle is null")
        val binder: IBinder = ShizukuBinderWrapper(service)

        return runCatching {
            exemptHiddenApis()
            val iwm = asInterface(binder)
            val component = ComponentName(context, SkyLayerWallpaperService::class.java)
            invokeSetComponent(iwm, component, shellPackage(context), WallpaperManager.FLAG_LOCK, currentUserId())
            Result.Success
        }.getOrElse { t ->
            Log.w(TAG, "could not bind lock wallpaper via Shizuku", t)
            Result.Failed(t.cause?.message ?: t.message ?: t.javaClass.simpleName)
        }
    }

    /**
     * Removes SkyLayer from the lock screen, so it follows the home screen again. Only touches the
     * lock wallpaper when it is still ours (checkable on API 34+); otherwise the user already
     * replaced it and only the setting is cleared. On API < 34, [isLockOurs] returns null so
     * `WallpaperManager.clear(FLAG_LOCK)` is called directly.
     */
    suspend fun remove(context: Context, prefs: SkyLayerPreferences) {
        if (isLockOurs(context) != false) {
            runCatching { WallpaperManager.getInstance(context).clear(WallpaperManager.FLAG_LOCK) }
                .onFailure { Log.w(TAG, "could not clear lock wallpaper", it) }
        }
        prefs.setLockShizukuEnabled(false)
        prefs.setLockShizukuBootCount(null)
    }

    /** Records a successful bind so [reassertIfNeeded] knows it already holds for this boot. */
    suspend fun markApplied(context: Context, prefs: SkyLayerPreferences) {
        prefs.setLockShizukuEnabled(true)
        prefs.setLockShizukuBootCount(bootCount(context))
    }

    /**
     * Keeps the lock-screen binding across reboots without fighting the user:
     *  - after a reboot (boot count changed) it re-binds once, in case the OEM reset it;
     *  - within the same boot, if the lock screen now shows something else (API 34+), the user
     *    picked another wallpaper on purpose, so the feature is switched off instead.
     *
     * Blocking IPC — call off the main thread. Returns whether the feature is still enabled.
     */
    suspend fun reassertIfNeeded(context: Context, prefs: SkyLayerPreferences): Boolean =
        reassertMutex.withLock {
            if (!prefs.isLockShizukuEnabled()) return@withLock false
            val boot = bootCount(context)
            if (boot != prefs.getLockShizukuBootCount()) {
                if (isLockOurs(context) == true) {
                    prefs.setLockShizukuBootCount(boot)
                    return@withLock true
                }
                // Not granted yet (Shizuku not started since boot): try again on the next app open
                if (!isPermissionGranted()) return@withLock true
                val result = apply(context)
                Log.i(TAG, "re-bind after reboot -> $result")
                if (result is Result.Success) prefs.setLockShizukuBootCount(boot)
                return@withLock true
            }
            if (isLockOurs(context) == false) {
                prefs.setLockShizukuEnabled(false)
                prefs.setLockShizukuBootCount(null)
                return@withLock false
            }
            true
        }

    /** Whether the lock screen currently shows SkyLayer; null when it cannot be read (< API 34). */
    private fun isLockOurs(context: Context): Boolean? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
        return runCatching {
            val info = WallpaperManager.getInstance(context).getWallpaperInfo(WallpaperManager.FLAG_LOCK)
            info?.component == ComponentName(context, SkyLayerWallpaperService::class.java)
        }.getOrNull()
    }

    private fun bootCount(context: Context): Int =
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)

    // --- reflection plumbing ------------------------------------------------

    @Volatile
    private var hiddenApisExempted = false

    /** Lifts the hidden-API restriction for the wallpaper AIDL, which some ROMs enforce strictly. */
    private fun exemptHiddenApis() {
        if (hiddenApisExempted || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        hiddenApisExempted = runCatching {
            HiddenApiBypass.addHiddenApiExemptions("Landroid/app/IWallpaperManager", "Landroid/app/wallpaper/")
        }.getOrDefault(false)
    }

    private fun asInterface(binder: IBinder): Any {
        val stub = Class.forName("android.app.IWallpaperManager\$Stub")
        val asInterface = stub.getMethod("asInterface", IBinder::class.java)
        return asInterface.invoke(null, binder)
            ?: error("IWallpaperManager.asInterface returned null")
    }

    /**
     * Finds and calls the best matching setWallpaperComponent* method. Only signatures that take a
     * `which` flag are used; the older `setWallpaperComponent(ComponentName, String, int userId)`
     * always sets the home screen, so falling back to it would silently change the wrong screen.
     *  - setWallpaperComponentChecked(WallpaperDescription, String pkg, int which, int userId)  [A16+]
     *  - setWallpaperComponentChecked(ComponentName, String pkg, int which, int userId)
     *  - setWallpaperComponent(ComponentName, String pkg, int which, int userId)
     */
    private fun invokeSetComponent(
        iwm: Any,
        component: ComponentName,
        callingPackage: String,
        which: Int,
        userId: Int
    ) {
        val methods = iwm.javaClass.methods.filter {
            it.name == "setWallpaperComponentChecked" || it.name == "setWallpaperComponent"
        }
        val ordered = methods.sortedWith(
            compareByDescending<Method> { it.name == "setWallpaperComponentChecked" }
                .thenByDescending { it.parameterTypes.firstOrNull()?.name == "android.app.wallpaper.WallpaperDescription" }
                .thenByDescending { it.parameterTypes.firstOrNull() == ComponentName::class.java }
        )
        var lastError: Throwable? = null
        for (m in ordered) {
            val args = buildArgs(m.parameterTypes, component, callingPackage, which, userId) ?: continue
            try {
                m.invoke(iwm, *args)
                return
            } catch (t: Throwable) {
                lastError = t.cause ?: t
            }
        }
        throw lastError ?: NoSuchMethodException("no usable setWallpaperComponent* on IWallpaperManager")
    }

    /** Builds an argument array for [types], or null if the signature is not one we understand. */
    private fun buildArgs(
        types: Array<Class<*>>,
        component: ComponentName,
        callingPackage: String,
        which: Int,
        userId: Int
    ): Array<Any?>? {
        if (types.size != 4) return null
        val intType = Int::class.javaPrimitiveType
        if (types[1] != String::class.java || types[2] != intType || types[3] != intType) return null
        val first = when {
            types[0] == ComponentName::class.java -> component
            types[0].name == "android.app.wallpaper.WallpaperDescription" ->
                buildDescription(component) ?: return null
            else -> return null
        }
        return arrayOf(first, callingPackage, which, userId)
    }

    private fun buildDescription(component: ComponentName): Any? = runCatching {
        val builderClass = Class.forName("android.app.wallpaper.WallpaperDescription\$Builder")
        val builder = builderClass.getConstructor().newInstance()
        builderClass.getMethod("setComponent", ComponentName::class.java).invoke(builder, component)
        builderClass.getMethod("build").invoke(builder)
    }.getOrNull()

    /** A package name that belongs to the uid Shizuku runs as (shell or root), for the caller check. */
    private fun shellPackage(context: Context): String {
        val uid = runCatching { Shizuku.getUid() }.getOrDefault(SHELL_UID)
        val fromPm = runCatching {
            context.packageManager.getPackagesForUid(uid)?.firstOrNull()
        }.getOrNull()
        return fromPm ?: if (uid == ROOT_UID) "android" else SHELL_PACKAGE
    }

    /** Same as the hidden UserHandle.myUserId(), without reflection. */
    private fun currentUserId(): Int = Process.myUid() / PER_USER_RANGE

    private const val PER_USER_RANGE = 100_000
    private const val SHELL_UID = 2000
    private const val ROOT_UID = 0
    private const val SHELL_PACKAGE = "com.android.shell"
}
