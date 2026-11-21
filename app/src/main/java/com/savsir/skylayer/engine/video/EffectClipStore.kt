package com.savsir.skylayer.engine.video

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.Log
import com.savsir.skylayer.AppEnvironment
import com.savsir.skylayer.data.local.WallpaperStorage
import com.savsir.skylayer.domain.model.SkyLayerSnapshot
import java.io.File
import java.util.concurrent.Executors

/**
 * Process-wide cache of pre-rendered effect cycles (see [EffectClipBaker]).
 *
 * Clips are baked one at a time on a background thread; concurrent requests for the same key share
 * a single bake. Only the most recently used clips are kept on disk.
 */
internal class EffectClipStore(
    private val context: Context,
    private val storage: WallpaperStorage
) {
    private val directory = File(context.cacheDir, "effect_clips")
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "SkyLayerClipBaker").apply { isDaemon = true }
    }
    private val lock = Any()
    private val inFlight = HashMap<String, MutableList<(File?, Boolean) -> Unit>>()

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Identifies the installed APK; part of every clip key (see [EffectClipBaker.clipKey]). */
    val buildStamp: String = AppEnvironment.buildStamp(context)

    /**
     * Set once video playback proved unusable on this device; engines then draw live instead.
     * Persisted for native crashes during a bake (which no try/catch can see and which would
     * otherwise crash-loop the app) and for failures that keep coming back across processes.
     */
    @Volatile
    var videoUnsupported: Boolean = detectUnsupported()
        private set

    /**
     * Turns the video path off for the rest of this process. It is only persisted once it failed
     * in [MAX_FAILED_SESSIONS] separate processes without a successful bake in between, so a
     * transient problem (surface race, memory pressure) does not disable it until the next update.
     */
    fun markVideoUnsupported() {
        if (videoUnsupported) return
        videoUnsupported = true
        val failedSessions = prefs.getInt(KEY_FAILED_SESSIONS, 0) + 1
        prefs.edit()
            .putInt(KEY_FAILED_SESSIONS, failedSessions)
            .putBoolean(KEY_UNSUPPORTED, failedSessions >= MAX_FAILED_SESSIONS)
            .apply()
    }

    private fun detectUnsupported(): Boolean {
        // Keyed on the install, not versionCode: a rebuilt APK may have fixed whatever failed even
        // when versionCode was not bumped, so give the video path another chance
        if (prefs.getString(KEY_CHECKED_BUILD, null) != buildStamp) {
            prefs.edit()
                .remove(KEY_LEGACY_CHECKED_VERSION)
                .putString(KEY_CHECKED_BUILD, buildStamp)
                .putBoolean(KEY_UNSUPPORTED, false)
                .putBoolean(KEY_BAKE_IN_PROGRESS, false)
                .putInt(KEY_FAILED_SESSIONS, 0)
                .putInt(KEY_UNEXPLAINED_BAKE_DEATHS, 0)
                .commit()
            return false
        }
        if (prefs.getBoolean(KEY_BAKE_IN_PROGRESS, false)) {
            // The previous process died in the middle of a bake. That is only proof of a crash if
            // the platform says so; being killed (low memory, force stop, update) is not.
            val editor = prefs.edit().putBoolean(KEY_BAKE_IN_PROGRESS, false)
            val disable = when (previousProcessCrashed()) {
                true -> true
                false -> false
                null -> {
                    // Exit reason unknown (API < 30): a real crash repeats, a kill rarely does
                    val deaths = prefs.getInt(KEY_UNEXPLAINED_BAKE_DEATHS, 0) + 1
                    editor.putInt(KEY_UNEXPLAINED_BAKE_DEATHS, deaths)
                    deaths >= MAX_UNEXPLAINED_BAKE_DEATHS
                }
            }
            if (disable) {
                Log.w(TAG, "previous clip bake crashed the process; using live rendering")
                editor.putBoolean(KEY_UNSUPPORTED, true)
            }
            editor.commit()
            if (disable) return true
        }
        return prefs.getBoolean(KEY_UNSUPPORTED, false)
    }

    /** @return whether the last process exit was a crash, or null when the platform cannot tell. */
    private fun previousProcessCrashed(): Boolean? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return null
        val reason = runCatching {
            am.getHistoricalProcessExitReasons(context.packageName, 0, 1).firstOrNull()?.reason
        }.getOrNull() ?: return null
        return reason == ApplicationExitInfo.REASON_CRASH_NATIVE ||
            reason == ApplicationExitInfo.REASON_CRASH
    }

    private fun onBakeSucceeded() {
        if (prefs.getInt(KEY_FAILED_SESSIONS, 0) == 0 && prefs.getInt(KEY_UNEXPLAINED_BAKE_DEATHS, 0) == 0) return
        prefs.edit()
            .putInt(KEY_FAILED_SESSIONS, 0)
            .putInt(KEY_UNEXPLAINED_BAKE_DEATHS, 0)
            .apply()
    }

    fun cached(key: String): File? {
        val file = fileFor(key)
        if (!file.isFile || file.length() == 0L) return null
        file.setLastModified(System.currentTimeMillis())
        return file
    }

    /**
     * Bakes the clip for [key] unless it exists. [onDone] runs on the baker thread with the clip,
     * or null when the bake failed; `retryLater` is true when it failed only because the device
     * was too busy (encoder stall), which says nothing about whether the video path works.
     */
    fun request(
        key: String,
        snapshot: SkyLayerSnapshot,
        width: Int,
        height: Int,
        onDone: (file: File?, retryLater: Boolean) -> Unit
    ) {
        synchronized(lock) {
            val waiting = inFlight[key]
            if (waiting != null) {
                waiting.add(onDone)
                return
            }
            inFlight[key] = mutableListOf(onDone)
        }
        executor.execute {
            var stalled = false
            val file = cached(key) ?: if (videoUnsupported) null else runCatching {
                directory.mkdirs()
                // Written synchronously so it survives a native crash inside the bake
                prefs.edit().putBoolean(KEY_BAKE_IN_PROGRESS, true).commit()
                val result = try {
                    EffectClipBaker(context, storage).bake(snapshot, width, height, fileFor(key))
                } finally {
                    prefs.edit().putBoolean(KEY_BAKE_IN_PROGRESS, false).commit()
                }
                onBakeSucceeded()
                Log.i(
                    TAG,
                    "baked ${result.mime} ${result.width}x${result.height}, ${result.encodedFrames} frames " +
                        "in ${result.bakeMs} ms, ${result.file.length() / 1024} KiB"
                )
                result.file
            }.onFailure {
                stalled = it is EncoderStalledException
                if (stalled) Log.i(TAG, "clip bake postponed: ${it.message}")
                else Log.w(TAG, "clip bake failed", it)
            }.getOrNull()

            if (file != null) trim(keep = file)
            val callbacks = synchronized(lock) { inFlight.remove(key) }.orEmpty()
            callbacks.forEach { it(file, stalled) }
        }
    }

    private fun fileFor(key: String) = File(directory, "$key.mp4")

    private fun trim(keep: File) {
        val files = directory.listFiles() ?: return
        files.filter { it.name.endsWith(".tmp") }.forEach { it.delete() }
        files.filter { it.name.endsWith(".mp4") && it != keep }
            .sortedByDescending { it.lastModified() }
            .drop(MAX_CLIPS - 1)
            .forEach { it.delete() }
    }

    private companion object {
        const val TAG = "SkyLayerVideo"
        const val PREFS_NAME = "skylayer_video"
        const val KEY_UNSUPPORTED = "video_unsupported"
        const val KEY_BAKE_IN_PROGRESS = "bake_in_progress"
        const val KEY_CHECKED_BUILD = "checked_build_stamp"
        /** Int key of older versions; removed on first start. */
        const val KEY_LEGACY_CHECKED_VERSION = "checked_version_code"
        const val KEY_FAILED_SESSIONS = "failed_sessions"
        const val KEY_UNEXPLAINED_BAKE_DEATHS = "unexplained_bake_deaths"
        const val MAX_FAILED_SESSIONS = 3
        const val MAX_UNEXPLAINED_BAKE_DEATHS = 2
        /** Day and night variants of the current weather plus one spare. */
        const val MAX_CLIPS = 3
    }
}
