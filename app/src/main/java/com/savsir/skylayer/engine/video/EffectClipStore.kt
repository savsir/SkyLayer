package com.savsir.skylayer.engine.video

import android.content.Context
import android.util.Log
import com.savsir.skylayer.AppEnvironment
import com.savsir.skylayer.domain.model.SkyLayerSnapshot
import java.io.File
import java.util.concurrent.Executors

/**
 * Process-wide cache of pre-rendered effect cycles (see [EffectClipBaker]).
 *
 * Clips are baked one at a time on a background thread; concurrent requests for the same key share
 * a single bake. Only the most recently used clips are kept on disk.
 */
internal class EffectClipStore(private val context: Context) {
    private val directory = File(context.cacheDir, "effect_clips")
    /** Waits for one remote bake at a time ([RemoteClipBaker]); the drawing happens elsewhere. */
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "SkyLayerClipQueue").apply { isDaemon = true }
    }
    private val lock = Any()
    private val inFlight = HashMap<String, MutableList<(File?, Boolean) -> Unit>>()

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Identifies the installed APK; part of every clip key (see [EffectClipBaker.clipKey]). */
    val buildStamp: String = AppEnvironment.buildStamp(context)

    /**
     * Set once video playback proved unusable on this device; engines then draw live instead.
     * Persisted for failures that keep coming back across processes. Bakes run in their own
     * process ([ClipBakeService]), so even a native crash there only shows up here as a failed bake.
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
        synchronized(lock) {
            if (videoUnsupported) return
            videoUnsupported = true
            val failedSessions = prefs.getInt(KEY_FAILED_SESSIONS, 0) + 1
            prefs.edit()
                .putInt(KEY_FAILED_SESSIONS, failedSessions)
                .putBoolean(KEY_UNSUPPORTED, failedSessions >= MAX_FAILED_SESSIONS)
                .apply()
        }
    }

    private fun detectUnsupported(): Boolean {
        // Keyed on the install, not versionCode: a rebuilt APK may have fixed whatever failed even
        // when versionCode was not bumped, so give the video path another chance
        if (prefs.getString(KEY_CHECKED_BUILD, null) != buildStamp) {
            prefs.edit()
                .remove(KEY_LEGACY_CHECKED_VERSION)
                .remove(KEY_LEGACY_BAKE_IN_PROGRESS)
                .remove(KEY_LEGACY_UNEXPLAINED_BAKE_DEATHS)
                .putString(KEY_CHECKED_BUILD, buildStamp)
                .putBoolean(KEY_UNSUPPORTED, false)
                .putInt(KEY_FAILED_SESSIONS, 0)
                .apply()
            return false
        }
        return prefs.getBoolean(KEY_UNSUPPORTED, false)
    }

    private fun onBakeSucceeded() {
        if (prefs.getInt(KEY_FAILED_SESSIONS, 0) == 0) return
        prefs.edit().putInt(KEY_FAILED_SESSIONS, 0).apply()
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
        nowMillis: Long = System.currentTimeMillis(),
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
            val file = cached(key) ?: if (videoUnsupported) null else {
                directory.mkdirs()
                when (val outcome = RemoteClipBaker.bake(context, snapshot, width, height, fileFor(key), nowMillis)) {
                    is RemoteClipBaker.Outcome.Baked -> {
                        onBakeSucceeded()
                        val baked = fileFor(key)
                        Log.i(
                            TAG,
                            "baked ${outcome.mime} ${outcome.width}x${outcome.height}, ${outcome.encodedFrames} " +
                                "frames in ${outcome.bakeMs} ms, ${baked.length() / 1024} KiB"
                        )
                        baked.takeIf { it.isFile && it.length() > 0L }
                    }
                    is RemoteClipBaker.Outcome.Stalled -> {
                        stalled = true
                        Log.i(TAG, "clip bake postponed: ${outcome.reason}")
                        null
                    }
                    is RemoteClipBaker.Outcome.Failed -> {
                        Log.w(TAG, "clip bake failed: ${outcome.reason}")
                        null
                    }
                }
            }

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
        /** Keys of the in-process baker, removed on first start. */
        const val KEY_LEGACY_BAKE_IN_PROGRESS = "bake_in_progress"
        const val KEY_CHECKED_BUILD = "checked_build_stamp"
        /** Int key of older versions; removed on first start. */
        const val KEY_LEGACY_CHECKED_VERSION = "checked_version_code"
        const val KEY_FAILED_SESSIONS = "failed_sessions"
        const val KEY_LEGACY_UNEXPLAINED_BAKE_DEATHS = "unexplained_bake_deaths"
        const val MAX_FAILED_SESSIONS = 3
        /**
         * The current weather's light phases (day, golden, twilight, night) plus one spare, so a
         * day's phases do not evict each other.
         */
        const val MAX_CLIPS = 5
    }
}
