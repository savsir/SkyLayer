package com.savsir.skylayer.engine.video

import android.content.Context
import android.util.Log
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

    /** Set once video playback proved unusable on this device; engines then draw live instead. */
    @Volatile
    var videoUnsupported: Boolean = false
        private set

    fun markVideoUnsupported() {
        videoUnsupported = true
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
            val file = cached(key) ?: runCatching {
                directory.mkdirs()
                val result = EffectClipBaker(context, storage).bake(snapshot, width, height, fileFor(key))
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
        /** Day and night variants of the current weather plus one spare. */
        const val MAX_CLIPS = 3
    }
}
