package com.savsir.skylayer.engine.video

import android.content.Context
import android.util.Log
import com.savsir.skylayer.BuildConfig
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
    private val inFlight = HashMap<String, MutableList<(File?) -> Unit>>()

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * Set once video playback proved unusable on this device; engines then draw live instead.
     * Persisted, because a native crash during a bake (which no try/catch can see) would otherwise
     * retry the same bake on every process start and crash-loop the app.
     */
    @Volatile
    var videoUnsupported: Boolean = detectUnsupported()
        private set

    fun markVideoUnsupported() {
        videoUnsupported = true
        prefs.edit().putBoolean(KEY_UNSUPPORTED, true).apply()
    }

    private fun detectUnsupported(): Boolean {
        val versionCode = BuildConfig.VERSION_CODE
        if (prefs.getInt(KEY_CHECKED_VERSION, -1) != versionCode) {
            // A new app version may have fixed whatever failed: give the video path another chance
            prefs.edit()
                .putInt(KEY_CHECKED_VERSION, versionCode)
                .putBoolean(KEY_UNSUPPORTED, false)
                .putBoolean(KEY_BAKE_IN_PROGRESS, false)
                .commit()
            return false
        }
        if (prefs.getBoolean(KEY_BAKE_IN_PROGRESS, false)) {
            // The previous process died in the middle of a bake
            Log.w(TAG, "previous clip bake crashed the process; using live rendering")
            prefs.edit()
                .putBoolean(KEY_BAKE_IN_PROGRESS, false)
                .putBoolean(KEY_UNSUPPORTED, true)
                .commit()
            return true
        }
        return prefs.getBoolean(KEY_UNSUPPORTED, false)
    }

    fun cached(key: String): File? {
        val file = fileFor(key)
        if (!file.isFile || file.length() == 0L) return null
        file.setLastModified(System.currentTimeMillis())
        return file
    }

    /** Bakes the clip for [key] unless it exists. [onDone] runs on the baker thread; null = failed. */
    fun request(
        key: String,
        snapshot: SkyLayerSnapshot,
        width: Int,
        height: Int,
        onDone: (File?) -> Unit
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
            val file = cached(key) ?: if (videoUnsupported) null else runCatching {
                directory.mkdirs()
                // Written synchronously so it survives a native crash inside the bake
                prefs.edit().putBoolean(KEY_BAKE_IN_PROGRESS, true).commit()
                val result = try {
                    EffectClipBaker(context, storage).bake(snapshot, width, height, fileFor(key))
                } finally {
                    prefs.edit().putBoolean(KEY_BAKE_IN_PROGRESS, false).commit()
                }
                Log.i(
                    TAG,
                    "baked ${result.mime} ${result.width}x${result.height}, ${result.encodedFrames} frames " +
                        "in ${result.bakeMs} ms, ${result.file.length() / 1024} KiB"
                )
                result.file
            }.onFailure { Log.w(TAG, "clip bake failed", it) }.getOrNull()

            if (file != null) trim(keep = file)
            val callbacks = synchronized(lock) { inFlight.remove(key) }.orEmpty()
            callbacks.forEach { it(file) }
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
        const val KEY_CHECKED_VERSION = "checked_version_code"
        /** Day and night variants of the current weather plus one spare. */
        const val MAX_CLIPS = 3
    }
}
