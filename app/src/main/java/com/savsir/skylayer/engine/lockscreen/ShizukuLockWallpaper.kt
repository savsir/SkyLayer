package com.savsir.skylayer.engine.lockscreen

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.os.IBinder
import android.util.Log
import com.savsir.skylayer.engine.SkyLayerWallpaperService
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper
import java.lang.reflect.Method

/**
 * Binds SkyLayer as the live wallpaper of the lock screen (and optionally the home screen) through
 * Shizuku, so the whole thing is automatic with no wallpaper-picker tap.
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

    /** Which screens to bind SkyLayer to. Values match WallpaperManager.FLAG_SYSTEM / FLAG_LOCK. */
    enum class Target(val which: Int) {
        LOCK(WallpaperManager.FLAG_LOCK),
        BOTH(WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK)
    }

    sealed interface Result {
        data object Success : Result
        data object ShizukuUnavailable : Result
        data object PermissionDenied : Result
        data class Failed(val reason: String) : Result
    }

    /** Shizuku app installed and its service running (binder alive). */
    fun isShizukuRunning(): Boolean =
        runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun isPermissionGranted(): Boolean = runCatching {
        isShizukuRunning() &&
            !Shizuku.isPreV11() &&
            Shizuku.checkSelfPermission() == android.content.pm.PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    /** Requests the Shizuku permission; the result arrives on the registered listener. */
    fun requestPermission() {
        runCatching { Shizuku.requestPermission(PERMISSION_REQUEST_CODE) }
    }

    /**
     * Binds SkyLayer to [target]. Blocking IPC — call off the main thread.
     */
    fun apply(context: Context, target: Target): Result {
        if (!isShizukuRunning()) return Result.ShizukuUnavailable
        if (!isPermissionGranted()) return Result.PermissionDenied

        val service = SystemServiceHelper.getSystemService(Context.WALLPAPER_SERVICE)
            ?: return Result.Failed("wallpaper service handle is null")
        val binder: IBinder = ShizukuBinderWrapper(service)

        return runCatching {
            val iwm = asInterface(binder)
            val component = ComponentName(context, SkyLayerWallpaperService::class.java)
            val callingPackage = shellPackage(context)
            val userId = currentUserId()
            invokeSetComponent(iwm, component, callingPackage, target.which, userId)
            Result.Success
        }.getOrElse { t ->
            Log.w(TAG, "could not bind lock wallpaper via Shizuku", t)
            Result.Failed(t.cause?.message ?: t.message ?: t.javaClass.simpleName)
        }
    }

    // --- reflection plumbing ------------------------------------------------

    private fun asInterface(binder: IBinder): Any {
        val stub = Class.forName("android.app.IWallpaperManager\$Stub")
        val asInterface = stub.getMethod("asInterface", IBinder::class.java)
        return asInterface.invoke(null, binder)
            ?: error("IWallpaperManager.asInterface returned null")
    }

    /**
     * Finds and calls the best matching setWallpaperComponent* method. Covers the signatures seen
     * across Android 13–16 and OEM builds:
     *  - setWallpaperComponentChecked(WallpaperDescription, String pkg, int which, int userId)  [A16+]
     *  - setWallpaperComponentChecked(ComponentName, String pkg, int which, int userId)
     *  - setWallpaperComponent(ComponentName, String pkg, int which, int userId)
     *  - setWallpaperComponent(ComponentName, String pkg, int userId)                            [older]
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
        // Prefer the "checked" variants and the ones that take a `which` flag (4 params).
        val ordered = methods.sortedWith(
            compareByDescending<Method> { it.name == "setWallpaperComponentChecked" }
                .thenByDescending { it.parameterTypes.size }
        )
        var lastError: Throwable? = null
        for (m in ordered) {
            val types = m.parameterTypes
            val args = buildArgs(types, component, callingPackage, which, userId) ?: continue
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
        if (types.isEmpty()) return null
        val first = when {
            types[0] == ComponentName::class.java -> component
            types[0].name == "android.app.wallpaper.WallpaperDescription" ->
                buildDescription(component) ?: return null
            else -> return null
        }
        return when (types.size) {
            // (first, String pkg, int which, int userId)
            4 -> if (types[1] == String::class.java && types[2] == Int::class.javaPrimitiveType &&
                types[3] == Int::class.javaPrimitiveType
            ) arrayOf(first, callingPackage, which, userId) else null
            // (ComponentName, String pkg, int userId) — no per-screen flag; only valid for a full set
            3 -> if (first is ComponentName && types[1] == String::class.java &&
                types[2] == Int::class.javaPrimitiveType
            ) arrayOf(first, callingPackage, userId) else null
            else -> null
        }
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

    private fun currentUserId(): Int = runCatching {
        val uh = Class.forName("android.os.UserHandle")
        uh.getMethod("myUserId").invoke(null) as Int
    }.getOrDefault(0)

    private const val SHELL_UID = 2000
    private const val ROOT_UID = 0
    private const val SHELL_PACKAGE = "com.android.shell"
}
