package com.savsir.skylayer.engine.video

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.SystemClock
import android.view.Surface
import com.savsir.skylayer.BuildConfig
import com.savsir.skylayer.data.local.WallpaperStorage
import com.savsir.skylayer.domain.model.SkyLayerSnapshot
import com.savsir.skylayer.domain.model.WeatherEffectType
import com.savsir.skylayer.engine.canvas.CssWeatherOverlayRenderer
import java.io.File
import java.security.MessageDigest
import kotlin.math.roundToInt

/**
 * Renders one full weather effect cycle offline with the regular
 * [CssWeatherOverlayRenderer] (driven by a synthetic clock) into a hardware video encoder, so the
 * wallpaper can later play the cycle back through the hardware decoder instead of drawing it live.
 *
 * Frames are drawn with `lockHardwareCanvas` on the encoder's input surface. That path cannot set
 * buffer timestamps, so frames are produced in real time and the timestamps are rewritten to an
 * exact 60 fps grid while muxing.
 */
internal class EffectClipBaker(
    private val context: Context,
    private val storage: WallpaperStorage
) {
    data class Result(
        val file: File,
        val mime: String,
        val width: Int,
        val height: Int,
        val drawnFrames: Int,
        val encodedFrames: Int,
        val bakeMs: Long
    )

    fun bake(snapshot: SkyLayerSnapshot, width: Int, height: Int, outFile: File): Result {
        // Video encoders need even dimensions
        val w = (width and 1.inv()).coerceAtLeast(2)
        val h = (height and 1.inv()).coerceAtLeast(2)
        val startedMs = SystemClock.elapsedRealtime()

        var fakeNowNs = CLOCK_BASE_NS
        val renderer = CssWeatherOverlayRenderer(
            context = context,
            storage = storage,
            autoFadeEnabled = true,
            usePreviewOverride = false,
            smoothPrecipitation = true,
            clockNs = { fakeNowNs }
        )
        renderer.updateSnapshot(snapshot)
        renderer.awaitEffectAssets(timeoutMs = 8_000L)

        val (codec, mime) = createEncoder(w, h)
            ?: error("No hardware encoder accepts ${w}x$h @ $FPS fps")
        val tmpFile = File(outFile.parentFile, outFile.name + ".tmp")
        tmpFile.delete()

        var inputSurface: Surface? = null
        var muxer: MediaMuxer? = null
        val drain = DrainState()
        var drawn = 0
        try {
            inputSurface = codec.createInputSurface()
            codec.start()
            muxer = MediaMuxer(tmpFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            val wallStartNs = System.nanoTime()
            var tailFramesLeft = TAIL_FRAMES
            while (drawn < MAX_FRAMES) {
                fakeNowNs = CLOCK_BASE_NS + LEAD_IN_START_NS + drawn * FRAME_NS
                val canvas = inputSurface.lockHardwareCanvas()
                val keepAnimating = try {
                    renderer.drawFrame(canvas, w, h)
                } finally {
                    inputSurface.unlockCanvasAndPost(canvas)
                }
                drawn++
                drainEncoder(codec, muxer, drain, endOfStream = false)

                // The cycle is over once the renderer stops asking for frames; keep a few plain
                // wallpaper frames so the clip ends on the untouched image.
                if (!keepAnimating && --tailFramesLeft <= 0) break

                val sleepNs = wallStartNs + drawn * FRAME_NS - System.nanoTime()
                if (sleepNs > 0L) Thread.sleep(sleepNs / 1_000_000L, (sleepNs % 1_000_000L).toInt())
            }

            codec.signalEndOfInputStream()
            drainEncoder(codec, muxer, drain, endOfStream = true)
        } finally {
            runCatching { if (drain.muxerStarted) muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { codec.stop() }
            runCatching { codec.release() }
            runCatching { inputSurface?.release() }
            // Hardware canvas frames are rendered asynchronously on the RenderThread; recycling the
            // bitmaps here would free pixels it may still read and crash the whole process.
            renderer.release()
        }

        check(drain.encodedFrames > 0) { "Encoder produced no frames" }
        outFile.delete()
        check(tmpFile.renameTo(outFile)) { "Could not move the clip into place" }
        return Result(
            file = outFile,
            mime = mime,
            width = w,
            height = h,
            drawnFrames = drawn,
            encodedFrames = drain.encodedFrames,
            bakeMs = SystemClock.elapsedRealtime() - startedMs
        )
    }

    private class DrainState {
        var trackIndex = -1
        var muxerStarted = false
        var encodedFrames = 0
    }

    private fun drainEncoder(codec: MediaCodec, muxer: MediaMuxer, state: DrainState, endOfStream: Boolean) {
        val info = MediaCodec.BufferInfo()
        var idlePolls = 0
        while (true) {
            val index = codec.dequeueOutputBuffer(info, if (endOfStream) 10_000L else 0L)
            when {
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream || ++idlePolls > 500) return
                }
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    state.trackIndex = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                    state.muxerStarted = true
                }
                index >= 0 -> {
                    val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    val buffer = codec.getOutputBuffer(index)
                    if (!isConfig && info.size > 0 && state.muxerStarted && buffer != null) {
                        // Exact frame grid instead of the wall-clock timestamps of the canvas path
                        info.presentationTimeUs = state.encodedFrames * 1_000_000L / FPS
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        muxer.writeSampleData(state.trackIndex, buffer, info)
                        state.encodedFrames++
                    }
                    codec.releaseOutputBuffer(index, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return
                }
            }
        }
    }

    private fun createEncoder(width: Int, height: Int): Pair<MediaCodec, String>? {
        val codecList = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        for (mime in listOf(MediaFormat.MIMETYPE_VIDEO_HEVC, MediaFormat.MIMETYPE_VIDEO_AVC)) {
            val format = MediaFormat.createVideoFormat(mime, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitRateFor(width, height))
                setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
                setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
            }
            val name = codecList.findEncoderForFormat(format) ?: continue
            val codec = runCatching { MediaCodec.createByCodecName(name) }.getOrNull() ?: continue
            val configured = runCatching {
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }.isSuccess
            if (configured) return codec to mime
            runCatching { codec.release() }
        }
        return null
    }

    companion object {
        const val FPS = 60
        private const val FRAME_NS = 1_000_000_000L / FPS
        private const val CLOCK_BASE_NS = 1_000_000_000L
        /** Skip most of the renderer's 0.5 s start delay; player start-up latency replaces it. */
        const val LEAD_IN_MS = 400L
        private const val LEAD_IN_START_NS = LEAD_IN_MS * 1_000_000L
        private const val TAIL_FRAMES = 3
        private const val MAX_FRAMES = FPS * 15
        /** 128 bits of the SHA-256 digest: collision-free in practice, short as a file name. */
        private const val CLIP_KEY_BYTES = 16

        /** Generous on purpose: visual parity with the live renderer matters more than file size. */
        private fun bitRateFor(width: Int, height: Int): Int =
            (width.toLong() * height * FPS * 0.14).toLong().coerceIn(8_000_000L, 45_000_000L).toInt()

        /**
         * Wind only tilts rain (11° calm to 15.5° at 45 km/h and above). Other effects ignore it,
         * and for rain a step of about one degree is not visible, so small wind changes between
         * weather syncs must not trigger a new bake.
         */
        private fun windBucket(snapshot: SkyLayerSnapshot): Int = when (snapshot.activeEffectType) {
            WeatherEffectType.DRIZZLE,
            WeatherEffectType.RAIN,
            WeatherEffectType.HEAVY_RAIN,
            WeatherEffectType.THUNDERSTORM ->
                (snapshot.weather.windSpeedKmh / 45.0).coerceIn(0.0, 1.0).times(4.5).roundToInt()
            else -> 0
        }

        /** Everything that changes the pixels of a cycle; a different key means a new clip. */
        fun clipKey(snapshot: SkyLayerSnapshot, width: Int, height: Int): String {
            val cfg = snapshot.config
            val parts = listOf(
                BuildConfig.VERSION_CODE,
                snapshot.activeEffectType,
                snapshot.activeIsDaylight,
                // Clips baked before night dimming (or with another dim level) must not be reused
                CssWeatherOverlayRenderer.NIGHT_DIM_COLOR,
                windBucket(snapshot),
                snapshot.settings.effectDuration,
                cfg.wallpaperVersion,
                cfg.wallpaperScale,
                cfg.wallpaperOffsetX,
                cfg.wallpaperOffsetY,
                cfg.intensity,
                cfg.depthEnabled,
                cfg.hasSubjectMask,
                width,
                height
            )
            // A 32-bit hashCode could map two different configurations to the same clip file
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(parts.joinToString("|").toByteArray(Charsets.UTF_8))
            return digest.take(CLIP_KEY_BYTES).joinToString("") { "%02x".format(it) }
        }
    }
}
