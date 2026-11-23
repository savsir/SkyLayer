package com.savsir.skylayer.engine.video

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.media.Image
import android.media.ImageWriter
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import android.view.SurfaceHolder
import androidx.annotation.RequiresApi
import com.savsir.skylayer.data.local.WallpaperStorage
import com.savsir.skylayer.domain.model.SkyLayerSnapshot
import com.savsir.skylayer.engine.canvas.CssWeatherOverlayRenderer
import com.savsir.skylayer.engine.canvas.EffectCycleTracker
import com.savsir.skylayer.engine.canvas.RenderPolicy
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Shows the wallpaper without drawing the weather effect live: the still wallpaper is pushed as one
 * lossless frame, and each effect cycle is a pre-rendered clip ([EffectClipBaker]) played by the
 * hardware video decoder straight onto the wallpaper surface.
 *
 * A surface accepts one producer at a time and a Canvas producer never lets go of it, so the still
 * frame goes through an [ImageWriter] (which disconnects when closed) and the two producers take
 * turns. All surface work happens on one worker thread.
 *
 * If anything about this path fails on a device, [onVideoUnavailable] is invoked (on the worker
 * thread) and the caller is expected to release this presenter and draw live instead.
 */
@RequiresApi(Build.VERSION_CODES.Q)
internal class VideoWallpaperPresenter(
    private val context: Context,
    private val storage: WallpaperStorage,
    private val clipStore: EffectClipStore,
    private val onVideoUnavailable: () -> Unit
) {
    private val worker = HandlerThread("SkyLayerVideo").apply { start() }
    private val handler = Handler(worker.looper)
    private val evaluateRunnable = Runnable { evaluate() }
    private val prebakeRunnable = Runnable { requestClip() }

    // ---- state, worker thread only ----
    private var holder: SurfaceHolder? = null
    private var width = 0
    private var height = 0
    private var snapshot: SkyLayerSnapshot? = null
    private var visible = false
    private var hiddenSinceMs = 0L
    private var thermalLevel = RenderPolicy.THERMAL_NORMAL
    private var lowPower = false

    private var stillPixels: ByteBuffer? = null
    private var stillKey: String? = null
    private var stillPosted = false

    private var clipKey: String? = null
    private var clip: File? = null
    private var requestedKey: String? = null

    private var cycleActive = false
    private var cycleStartMs = 0L
    private var waitingForClip = false

    private var writer: ImageWriter? = null
    private var player: MediaPlayer? = null
    /** Clip position to continue from after the decoder had to be reattached mid-cycle. */
    private var resumeAtMs: Long? = null

    private var bakeFailures = 0
    private var bakeHoldUntilMs = 0L
    private var playerFailures = 0
    private var failed = false
    private var released = false

    // ---- entry points, any thread ----

    fun updateSnapshot(latest: SkyLayerSnapshot) {
        handler.post {
            snapshot = latest
            onInputsChanged()
        }
    }

    fun onSurfaceChanged(surfaceHolder: SurfaceHolder, w: Int, h: Int) {
        handler.post {
            val sameSurface = surfaceHolder === holder && w == width && h == height &&
                surfaceHolder.surface?.isValid == true
            if (sameSurface) {
                // Some devices report an unchanged surface while unlocking; restarting the decoder
                // there would freeze the clip for a moment and then jump the clouds ahead.
                if (player == null) stillPosted = false
                evaluate()
                return@post
            }
            // Pick the clip up again where it is now, not where the wall clock says it should be
            resumeAtMs = currentPlaybackPositionMs()
            releasePlayer()
            closeWriter()
            holder = surfaceHolder
            if (w != width || h != height) stillKey = null
            width = w
            height = h
            stillPosted = false
            onInputsChanged()
        }
    }

    /** Blocks until this presenter no longer touches the surface. */
    fun onSurfaceDestroyed() {
        runOnWorkerBlocking(SURFACE_RELEASE_TIMEOUT_MS) {
            releasePlayer()
            closeWriter()
            holder = null
            stillPosted = false
        }
    }

    fun onSurfaceRedrawNeeded() {
        runOnWorkerBlocking(REDRAW_TIMEOUT_MS) {
            stillPosted = false
            evaluate()
        }
    }

    fun setVisible(nowVisible: Boolean) {
        handler.post {
            if (visible && !nowVisible) hiddenSinceMs = SystemClock.elapsedRealtime()
            visible = nowVisible
            if (!nowVisible) waitingForClip = false
            evaluate()
        }
    }

    fun setThermalLevel(level: Int) {
        handler.post {
            thermalLevel = level
            evaluate()
        }
    }

    /**
     * The wall clock passed a sunrise or sunset. Day/night is part of the still frame and clip
     * keys, so re-evaluating rebuilds the (night-dimmed or undimmed) still frame right away.
     */
    fun onClockChanged() {
        handler.post { evaluate() }
    }

    /**
     * Battery Saver with the adaptive setting on: clips keep playing, but the compositor is asked
     * for 30 fps (the same cap the live renderer applies) so the panel can refresh less often.
     */
    fun setLowPowerMode(enabled: Boolean) {
        handler.post {
            if (lowPower == enabled) return@post
            lowPower = enabled
            if (player != null) surfaceOrNull()?.let { setFrameRate(it, playbackFrameRate()) }
        }
    }

    /** Starts an effect cycle; requests arriving right after one another are merged. */
    fun startEffects() {
        handler.post {
            val now = SystemClock.elapsedRealtime()
            if (cycleActive && now - cycleStartMs < RESTART_DEBOUNCE_MS) return@post
            cycleActive = true
            cycleStartMs = now
            waitingForClip = false
            resumeAtMs = null
            releasePlayer()
            evaluate()
        }
    }

    fun stopEffects() {
        handler.post {
            cycleActive = false
            waitingForClip = false
            evaluate()
        }
    }

    /** Blocks until the surface is free again, then stops the worker thread. */
    fun release() {
        runOnWorkerBlocking(SURFACE_RELEASE_TIMEOUT_MS) {
            released = true
            handler.removeCallbacksAndMessages(null)
            releasePlayer()
            closeWriter()
            holder = null
        }
        worker.quitSafely()
    }

    // ---- worker thread only below ----

    private fun surfaceOrNull(): Surface? {
        if (width <= 1 || height <= 1) return null
        return holder?.surface?.takeIf { it.isValid }
    }

    private fun onInputsChanged() {
        if (failed || released) return
        val snap = snapshot ?: return
        if (surfaceOrNull() == null) return

        // Daylight is part of the key: the still frame is dimmed at night
        val wantedStillKey = with(snap.config) {
            "$wallpaperVersion|$wallpaperScale|$wallpaperOffsetX|$wallpaperOffsetY|$width|$height|" +
                "${snap.activeIsDaylight}|${snap.activeDaylightPhase}|" +
                "${CssWeatherOverlayRenderer.lightTintColor(snap.activeDaylightPhase)}|" +
                // Frost on the glass and dust haze stay on the plain frame between cycles
                "${snap.activeEffectLevels.frost}|${snap.activeEffectLevels.dust}|" +
                // The weather light (WeatherLight) depends on the effect type
                "${snap.activeEffectType}"
        }
        if (wantedStillKey != stillKey || stillPixels == null) {
            val built = runCatching { buildStillFrame(snap) }
                .onFailure { Log.w(TAG, "still frame could not be rendered", it) }
                .isSuccess
            if (!built) {
                fail("still frame could not be rendered")
                return
            }
            stillKey = wantedStillKey
            stillPosted = false
        }

        val key = EffectClipBaker.clipKey(snap, width, height, clipStore.buildStamp)
        if (key != clipKey) {
            clipKey = key
            clip = clipStore.cached(key)
            resumeAtMs = null
            if (player != null) endPlayback()
            handler.removeCallbacks(prebakeRunnable)
            if (clip == null) {
                // Settings are often changed in quick succession; bake once they settle
                handler.postDelayed(prebakeRunnable, PREBAKE_DELAY_MS)
            }
        }
        evaluate()
    }

    /** Single place that decides what the surface should show right now. */
    private fun evaluate() {
        if (failed || released) return
        handler.removeCallbacks(evaluateRunnable)
        val snap = snapshot ?: return
        if (surfaceOrNull() == null) return

        // Day/night flips with the clock, without a new snapshot
        if (EffectClipBaker.clipKey(snap, width, height, clipStore.buildStamp) != clipKey) {
            onInputsChanged()
            return
        }

        val now = SystemClock.elapsedRealtime()
        if (cycleActive && !waitingForClip && now - cycleStartMs >= cycleLengthMs(snap) - CYCLE_END_MARGIN_MS) {
            cycleActive = false
        }

        val playable = cycleActive && thermalLevel < RenderPolicy.THERMAL_PAUSED
        if (playable && !visible && player != null) {
            // Unlocking hides and re-shows the wallpaper within a moment; keep the decoder running
            // across that gap instead of restarting it, which would flash the still frame.
            val hiddenForMs = now - hiddenSinceMs
            if (hiddenForMs < HIDDEN_GRACE_MS) {
                handler.postDelayed(evaluateRunnable, HIDDEN_GRACE_MS - hiddenForMs)
                return
            }
        }
        val wantPlayback = visible && playable
        if (!wantPlayback) {
            resumeAtMs = null
            if (player != null) endPlayback() else ensureStill()
            return
        }
        if (player != null) return

        val file = clip
        if (file == null) {
            // First cycle after a change: show the still wallpaper and play as soon as the clip exists
            waitingForClip = true
            ensureStill()
            requestClip()
            return
        }
        if (waitingForClip) {
            waitingForClip = false
            cycleStartMs = now - EffectClipBaker.LEAD_IN_MS
        }

        val resumeMs = resumeAtMs
        resumeAtMs = null
        if (resumeMs != null) {
            startPlayer(file, resumeMs)
            return
        }

        // The clip starts LEAD_IN_MS into the cycle (the renderer's quiet start delay)
        val positionMs = now - cycleStartMs - EffectClipBaker.LEAD_IN_MS
        if (positionMs < -PLAYER_STARTUP_MS) {
            ensureStill()
            handler.postDelayed(evaluateRunnable, -positionMs - PLAYER_STARTUP_MS)
            return
        }
        startPlayer(file, positionMs.coerceAtLeast(0L))
    }

    private fun cycleLengthMs(snap: SkyLayerSnapshot): Long {
        val seconds = CssWeatherOverlayRenderer.FADE_START_DELAY_SECONDS +
            snap.settings.effectDuration.seconds +
            CssWeatherOverlayRenderer.FADE_OUT_SECONDS
        return (seconds * 1000f).toLong()
    }

    private fun requestClip() {
        if (failed || released) return
        val snap = snapshot ?: return
        val key = clipKey ?: return
        if (clip != null || requestedKey == key || surfaceOrNull() == null) return
        // Baking costs about one live cycle of rendering; do not add that to a warm device
        if (thermalLevel >= RenderPolicy.THERMAL_REDUCED) return
        // A bake just stalled; prebakeRunnable is already scheduled for when the hold-off ends
        if (SystemClock.elapsedRealtime() < bakeHoldUntilMs) return
        requestedKey = key
        clipStore.request(key, snap, width, height) { file, retryLater ->
            handler.post { onClipResult(key, file, retryLater) }
        }
    }

    private fun onClipResult(key: String, file: File?, retryLater: Boolean) {
        if (requestedKey == key) requestedKey = null
        if (failed || released) return
        if (file == null) {
            waitingForClip = false
            if (retryLater) {
                // The device was busy: the still frame stays up and the bake is tried again later
                bakeHoldUntilMs = SystemClock.elapsedRealtime() + STALL_RETRY_DELAY_MS
                handler.removeCallbacks(prebakeRunnable)
                handler.postDelayed(prebakeRunnable, STALL_RETRY_DELAY_MS)
                return
            }
            if (++bakeFailures >= MAX_BAKE_FAILURES) fail("clip could not be baked")
            return
        }
        bakeFailures = 0
        if (clipKey == key) {
            clip = file
            evaluate()
        }
    }

    /** Lossless still wallpaper, rendered once in software by the regular renderer. */
    private fun buildStillFrame(snap: SkyLayerSnapshot) {
        val renderer = CssWeatherOverlayRenderer(
            context = context,
            storage = storage,
            autoFadeEnabled = true
        )
        try {
            renderer.updateSnapshot(snap)
            renderer.stopEffects()
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            renderer.drawFrame(Canvas(bitmap), width, height)
            val pixels = ByteBuffer.allocateDirect(bitmap.byteCount)
            bitmap.copyPixelsToBuffer(pixels)
            pixels.clear()
            bitmap.recycle()
            stillPixels = pixels
        } finally {
            // Drew only on a software canvas, so its bitmaps can be freed right away
            renderer.release(recycleBitmaps = true)
        }
    }

    private fun ensureStill(attempt: Int = 1) {
        if (stillPosted || player != null || failed || released) return
        val pixels = stillPixels ?: return
        val surface = surfaceOrNull() ?: return
        try {
            val target = writer
                ?: ImageWriter.newInstance(surface, 2, PixelFormat.RGBA_8888).also { writer = it }
            val image = target.dequeueInputImage()
            copyPixels(pixels, width, height, image)
            target.queueInputImage(image)
            stillPosted = true
        } catch (e: Exception) {
            Log.w(TAG, "still frame could not be posted (attempt $attempt)", e)
            closeWriter()
            if (attempt < MAX_STILL_ATTEMPTS) {
                handler.postDelayed({ ensureStill(attempt + 1) }, STILL_RETRY_DELAY_MS)
            } else {
                fail("still frame could not be posted")
            }
        }
    }

    private fun copyPixels(src: ByteBuffer, srcW: Int, srcH: Int, image: Image) {
        val plane = image.planes[0]
        val dst = plane.buffer
        val dstStride = plane.rowStride
        val srcStride = srcW * 4
        val rowBytes = minOf(srcStride, image.width * 4, dstStride)
        val rows = minOf(srcH, image.height)
        for (row in 0 until rows) {
            val from = row * srcStride
            src.limit(from + rowBytes)
            src.position(from)
            dst.position(row * dstStride)
            dst.put(src)
        }
        src.clear()
    }

    private fun startPlayer(file: File, seekMs: Long) {
        val surface = surfaceOrNull() ?: return
        // The still-frame producer has to let go of the surface before the decoder can attach
        closeWriter()
        stillPosted = false
        val mp = MediaPlayer()
        player = mp
        try {
            mp.setSurface(surface)
            mp.setDataSource(file.absolutePath)
            mp.setOnPreparedListener { prepared ->
                if (player !== prepared) return@setOnPreparedListener
                if (seekMs <= SEEK_THRESHOLD_MS) {
                    beginPlayback(prepared, surface)
                } else if (seekMs >= prepared.duration - CYCLE_END_MARGIN_MS) {
                    cycleActive = false
                    endPlayback()
                } else {
                    // Joining a cycle that is already under way (e.g. lock screen -> home screen)
                    prepared.setOnSeekCompleteListener { sought ->
                        if (player === sought) beginPlayback(sought, surface)
                    }
                    prepared.seekTo(seekMs, MediaPlayer.SEEK_CLOSEST)
                }
            }
            mp.setOnCompletionListener { finished ->
                if (player === finished) {
                    playerFailures = 0
                    cycleActive = false
                    endPlayback()
                }
            }
            mp.setOnErrorListener { broken, what, extra ->
                Log.w(TAG, "player error what=$what extra=$extra")
                if (player === broken) onPlayerFailure("player error $what/$extra")
                true
            }
            mp.prepareAsync()
        } catch (e: Exception) {
            Log.w(TAG, "decoder could not attach to the wallpaper surface", e)
            onPlayerFailure("decoder could not attach")
        }
    }

    private fun beginPlayback(mp: MediaPlayer, surface: Surface) {
        setFrameRate(surface, playbackFrameRate())
        runCatching { mp.start() }
            .onSuccess {
                // Follow the clip as it actually plays (start-up latency, a decoder held back
                // while the wallpaper was hidden), so a later rejoin seeks to what is on screen
                runCatching { mp.currentPosition.toLong() }.getOrNull()?.let { position ->
                    cycleStartMs = SystemClock.elapsedRealtime() - EffectClipBaker.LEAD_IN_MS - position
                }
            }
            .onFailure { onPlayerFailure("start failed") }
    }

    /** Where the running clip is, or null when nothing is playing yet. */
    private fun currentPlaybackPositionMs(): Long? {
        val mp = player ?: return null
        if (!cycleActive) return null
        return runCatching { if (mp.isPlaying) mp.currentPosition.toLong() else null }.getOrNull()
    }

    private fun playbackFrameRate(): Float =
        if (lowPower) LOW_POWER_FPS else EffectClipBaker.FPS.toFloat()

    private fun onPlayerFailure(reason: String) {
        cycleActive = false
        endPlayback()
        if (++playerFailures >= MAX_PLAYER_FAILURES) fail(reason)
    }

    private fun endPlayback() {
        releasePlayer()
        ensureStill()
    }

    private fun releasePlayer() {
        val active = player ?: return
        player = null
        runCatching { active.reset() }
        runCatching { active.release() }
        holder?.surface?.takeIf { it.isValid }?.let { setFrameRate(it, 0f) }
    }

    private fun closeWriter() {
        runCatching { writer?.close() }
        writer = null
    }

    private fun setFrameRate(surface: Surface, frameRate: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        runCatching { surface.setFrameRate(frameRate, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE) }
    }

    private fun fail(reason: String) {
        if (failed) return
        failed = true
        Log.w(TAG, "video path disabled, falling back to live rendering: $reason")
        handler.removeCallbacksAndMessages(null)
        releasePlayer()
        closeWriter()
        clipStore.markVideoUnsupported()
        onVideoUnavailable()
    }

    private fun runOnWorkerBlocking(timeoutMs: Long, block: () -> Unit) {
        if (Looper.myLooper() == worker.looper) {
            block()
            return
        }
        val done = CountDownLatch(1)
        val posted = handler.post {
            try {
                block()
            } finally {
                done.countDown()
            }
        }
        if (posted) done.await(timeoutMs, TimeUnit.MILLISECONDS)
    }

    private companion object {
        const val TAG = "SkyLayerVideo"
        const val RESTART_DEBOUNCE_MS = EffectCycleTracker.RESTART_DEBOUNCE_NS / 1_000_000L
        const val PREBAKE_DELAY_MS = 1_500L
        /** After a bake was abandoned because the encoder stalled (device busy). */
        const val STALL_RETRY_DELAY_MS = 60_000L
        const val LOW_POWER_FPS = 30f
        /** Typical time between asking the player to start and its first frame. */
        const val PLAYER_STARTUP_MS = 40L
        const val SEEK_THRESHOLD_MS = 80L
        const val CYCLE_END_MARGIN_MS = 150L
        const val HIDDEN_GRACE_MS = 400L
        const val SURFACE_RELEASE_TIMEOUT_MS = 800L
        const val REDRAW_TIMEOUT_MS = 300L
        const val STILL_RETRY_DELAY_MS = 120L
        const val MAX_STILL_ATTEMPTS = 3
        const val MAX_BAKE_FAILURES = 2
        const val MAX_PLAYER_FAILURES = 3
    }
}
