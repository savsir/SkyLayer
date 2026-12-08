package com.savsir.skylayer.engine.video

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.os.SystemClock
import android.view.Surface
import com.savsir.skylayer.data.local.WallpaperStorage
import com.savsir.skylayer.domain.model.SkyLayerSnapshot
import com.savsir.skylayer.engine.canvas.CssWeatherOverlayRenderer
import java.io.File
import java.security.MessageDigest

/**
 * The encoder stopped taking frames, usually because the device is busy. Not a sign that the video
 * path is broken on this device, so the bake is simply tried again later.
 */
internal class EncoderStalledException(framesInFlight: Int) :
    IllegalStateException("Encoder stalled with $framesInFlight frames queued")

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

    fun bake(
        snapshot: SkyLayerSnapshot,
        width: Int,
        height: Int,
        outFile: File,
        frozenNowMillis: Long = System.currentTimeMillis()
    ): Result {
        // Video encoders need even dimensions
        val w = (width and 1.inv()).coerceAtLeast(2)
        val h = (height and 1.inv()).coerceAtLeast(2)
        val startedMs = SystemClock.elapsedRealtime()
        val frozenSnapshot = snapshot.copy(clockOverrideMillis = frozenNowMillis)

        var fakeNowNs = CLOCK_BASE_NS
        val renderer = CssWeatherOverlayRenderer(
            context = context,
            storage = storage,
            autoFadeEnabled = true,
            usePreviewOverride = false,
            smoothPrecipitation = true,
            offlineBake = true,
            clockNs = { fakeNowNs }
        )
        val tmpFile = File(outFile.parentFile, outFile.name + ".tmp")
        tmpFile.delete()

        var codec: MediaCodec? = null
        var inputSurface: Surface? = null
        var muxer: MediaMuxer? = null
        val drain = DrainState()
        var drawn = 0
        var muxerStopped = false
        val mime: String
        val encW: Int
        val encH: Int
        try {
            try {
                renderer.updateSnapshot(frozenSnapshot)
                // Cloud textures are large and CPU-baked; slow devices need a while for the first bake
                check(renderer.awaitEffectAssets(timeoutMs = 20_000L)) {
                    "Timed out waiting for weather effect assets"
                }

                val encoder = createEncoder(w, h)
                    ?: error("No hardware encoder accepts ${w}x$h @ $FPS fps")
                codec = encoder.codec
                mime = encoder.mime
                encW = encoder.width
                encH = encoder.height

                inputSurface = codec.createInputSurface()
                codec.start()
                muxer = MediaMuxer(tmpFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

                val wallStartNs = System.nanoTime()
                var tailFramesLeft = TAIL_FRAMES
                while (drawn < MAX_FRAMES) {
                    awaitEncoderRoom(codec, muxer, drain, drawn)
                    fakeNowNs = CLOCK_BASE_NS + LEAD_IN_START_NS + drawn * FRAME_NS
                    val canvas = inputSurface.lockHardwareCanvas()
                    val keepAnimating = try {
                        renderer.drawFrame(canvas, encW, encH)
                    } finally {
                        inputSurface.unlockCanvasAndPost(canvas)
                    }
                    drain.postTimesNs[drawn] = System.nanoTime()
                    drain.postedFrames = drawn + 1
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
                if (drain.muxerStarted) {
                    muxer.stop()
                    muxerStopped = true
                }
            } finally {
                if (drain.muxerStarted && !muxerStopped) runCatching { muxer?.stop() }
                runCatching { muxer?.release() }
                runCatching { codec?.stop() }
                runCatching { codec?.release() }
                runCatching { inputSurface?.release() }
                // Hardware canvas frames are rendered asynchronously on the RenderThread; recycling the
                // bitmaps here would free pixels it may still read and crash the whole process.
                renderer.release()
            }

            check(muxerStopped && drain.encodedFrames > 0) { "Encoder produced no frames" }
            outFile.delete()
            check(tmpFile.renameTo(outFile)) { "Could not move the clip into place" }
        } finally {
            if (tmpFile.exists()) tmpFile.delete()
        }
        return Result(
            file = outFile,
            mime = mime,
            width = encW,
            height = encH,
            drawnFrames = drawn,
            encodedFrames = drain.encodedFrames,
            bakeMs = SystemClock.elapsedRealtime() - startedMs
        )
    }

    private class DrainState {
        var trackIndex = -1
        var muxerStarted = false
        var encodedFrames = 0
        /** When each drawn frame was handed to the encoder surface (System.nanoTime). */
        val postTimesNs = LongArray(MAX_FRAMES)
        var postedFrames = 0
        var lastSlot = -1
    }

    /**
     * Grid slot (= drawn frame index) of an encoded frame. Its buffer timestamp comes from the
     * monotonic clock when the frame was queued, which is at or shortly after the moment the frame
     * was posted, so the latest post at or before it identifies the frame. Frames the encoder
     * dropped therefore leave a gap instead of pulling later frames forward (which made the clip
     * play too fast and end early). Timestamps that match no post fall back to the next slot.
     */
    private fun slotFor(state: DrainState, presentationTimeUs: Long): Int {
        val ptsNs = presentationTimeUs * 1_000L
        val posted = state.postedFrames
        var slot = -1
        if (posted > 0 && ptsNs >= state.postTimesNs[0] && ptsNs <= state.postTimesNs[posted - 1] + MAX_QUEUE_DELAY_NS) {
            var lo = 0
            var hi = posted - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (state.postTimesNs[mid] <= ptsNs) {
                    slot = mid
                    lo = mid + 1
                } else {
                    hi = mid - 1
                }
            }
        }
        if (slot <= state.lastSlot) slot = state.lastSlot + 1
        state.lastSlot = slot
        return slot
    }

    /**
     * Holds the next frame back until the encoder has caught up.
     *
     * The hardware canvas draws on HWUI's RenderThread. When the encoder stops freeing input
     * buffers, that thread blocks in dequeueBuffer with no way to give up. Bakes run in their own
     * process ([ClipBakeService]) so this no longer freezes the wallpaper, but waiting here keeps
     * the stall observable: if the encoder makes no progress at all, the bake is abandoned and
     * retried later instead of hanging until the client's timeout.
     */
    private fun awaitEncoderRoom(codec: MediaCodec, muxer: MediaMuxer, state: DrainState, drawn: Int) {
        if (drawn - (state.lastSlot + 1) < MAX_FRAMES_IN_FLIGHT) return
        val timeoutMs = if (state.encodedFrames == 0) ENCODER_PRIMING_TIMEOUT_MS else ENCODER_STALL_TIMEOUT_MS
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (drawn - (state.lastSlot + 1) >= MAX_FRAMES_IN_FLIGHT) {
            if (SystemClock.elapsedRealtime() > deadline) {
                throw EncoderStalledException(drawn - (state.lastSlot + 1))
            }
            drainEncoder(codec, muxer, state, endOfStream = false, pollTimeoutUs = 10_000L)
        }
    }

    private fun drainEncoder(
        codec: MediaCodec,
        muxer: MediaMuxer,
        state: DrainState,
        endOfStream: Boolean,
        pollTimeoutUs: Long = 0L
    ) {
        val info = MediaCodec.BufferInfo()
        var idlePolls = 0
        var timeoutUs = if (endOfStream) 10_000L else pollTimeoutUs
        while (true) {
            val index = codec.dequeueOutputBuffer(info, timeoutUs)
            when {
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream || ++idlePolls > 500) return
                }
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (!state.muxerStarted) {
                        state.trackIndex = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                        state.muxerStarted = true
                    }
                }
                index >= 0 -> {
                    if (!endOfStream) timeoutUs = 0L
                    val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    val buffer = codec.getOutputBuffer(index)
                    if (!isConfig && info.size > 0 && state.muxerStarted && buffer != null) {
                        // Exact frame grid instead of the wall-clock timestamps of the canvas path,
                        // keeping each frame at the slot it was drawn for
                        info.presentationTimeUs = slotFor(state, info.presentationTimeUs) * 1_000_000L / FPS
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

    private data class EncoderConfig(
        val codec: MediaCodec,
        val mime: String,
        val width: Int,
        val height: Int
    )

    private fun createEncoder(width: Int, height: Int): EncoderConfig? {
        val codecList = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        val infos = codecList.codecInfos
        for (mime in listOf(MediaFormat.MIMETYPE_VIDEO_HEVC, MediaFormat.MIMETYPE_VIDEO_AVC)) {
            for (info in infos) {
                if (!info.isEncoder) continue
                val isHardware = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    info.isHardwareAccelerated
                } else {
                    !isSoftwareCodecName(info.name)
                }
                if (!isHardware) continue
                if (info.supportedTypes.none { it.equals(mime, ignoreCase = true) }) continue

                val caps = runCatching { info.getCapabilitiesForType(mime) }.getOrNull() ?: continue
                val videoCaps = caps.videoCapabilities ?: continue
                if (MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface !in caps.colorFormats) continue

                val wAlign = videoCaps.widthAlignment.coerceAtLeast(2)
                val hAlign = videoCaps.heightAlignment.coerceAtLeast(2)
                val minW = alignUp(videoCaps.supportedWidths.lower, wAlign)
                val maxW = alignDown(videoCaps.supportedWidths.upper, wAlign)
                if (minW > maxW) continue
                val alignedW = alignDown(width, wAlign).coerceIn(minW, maxW)

                val heightRange = runCatching { videoCaps.getSupportedHeightsFor(alignedW) }.getOrNull()
                    ?: videoCaps.supportedHeights
                val minH = alignUp(heightRange.lower, hAlign)
                val maxH = alignDown(heightRange.upper, hAlign)
                if (minH > maxH) continue
                val alignedH = alignDown(height, hAlign).coerceIn(minH, maxH)

                if (!videoCaps.isSizeSupported(alignedW, alignedH)) continue

                val format = MediaFormat.createVideoFormat(mime, alignedW, alignedH).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, bitRateFor(alignedW, alignedH))
                    setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                    setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                    setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
                    setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                    // B-frames hold input frames back for reordering, which awaitEncoderRoom would
                    // mistake for a stall
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
                    }
                }
                val codec = runCatching { MediaCodec.createByCodecName(info.name) }.getOrNull() ?: continue
                val configured = runCatching {
                    codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                }.isSuccess
                if (configured) return EncoderConfig(codec, mime, alignedW, alignedH)
                runCatching { codec.release() }
            }
        }
        return null
    }

    private fun isSoftwareCodecName(name: String): Boolean {
        val lower = name.lowercase()
        return lower.startsWith("omx.google.") ||
            lower.startsWith("c2.android.") ||
            (!lower.startsWith("omx.") && !lower.startsWith("c2."))
    }

    private fun alignDown(value: Int, alignment: Int): Int =
        (value / alignment) * alignment

    private fun alignUp(value: Int, alignment: Int): Int =
        ((value + alignment - 1) / alignment) * alignment

    companion object {
        const val FPS = 60
        private const val FRAME_NS = 1_000_000_000L / FPS
        private const val CLOCK_BASE_NS = 1_000_000_000L
        /** Skip most of the renderer's 0.5 s start delay; player start-up latency replaces it. */
        const val LEAD_IN_MS = 400L
        private const val LEAD_IN_START_NS = LEAD_IN_MS * 1_000_000L
        private const val TAIL_FRAMES = 3
        private const val MAX_FRAMES = FPS * 15
        /** A buffer timestamp later than the last post by more than this is from another clock. */
        private const val MAX_QUEUE_DELAY_NS = 500_000_000L
        /**
         * Drawn frames the encoder may hold before the next one waits, accommodating hardware
         * encoders with 4-8 frame lookahead without falsely tripping [EncoderStalledException].
         */
        private const val MAX_FRAMES_IN_FLIGHT = 8
        /** Longer stall allowance before the first encoded frame arrives during encoder priming. */
        private const val ENCODER_PRIMING_TIMEOUT_MS = 5_000L
        /** No encoded output for this long while frames are queued: give up on this bake. */
        private const val ENCODER_STALL_TIMEOUT_MS = 2_000L
        /** 128 bits of the SHA-256 digest: collision-free in practice, short as a file name. */
        private const val CLIP_KEY_BYTES = 16

        /** Generous on purpose: visual parity with the live renderer matters more than file size. */
        private fun bitRateFor(width: Int, height: Int): Int =
            (width.toLong() * height * FPS * 0.14).toLong().coerceIn(8_000_000L, 45_000_000L).toInt()

        /**
         * Everything that changes the pixels of a cycle; a different key means a new clip.
         * [buildStamp] ([com.savsir.skylayer.AppEnvironment.buildStamp]) changes with every
         * installed APK, so renderer changes never reuse old clips even without a versionCode bump.
         */
        fun clipKey(
            snapshot: SkyLayerSnapshot,
            width: Int,
            height: Int,
            buildStamp: String,
            density: Float = 1f,
            nowMillis: Long = System.currentTimeMillis()
        ): String {
            val frozen = snapshot.copy(clockOverrideMillis = nowMillis)
            val cfg = frozen.config
            val parts = listOf(
                buildStamp,
                frozen.activeEffectType,
                frozen.activeIsDaylight,
                // Golden hour, twilight and night tint the wallpaper; the tint itself too, so a
                // retuned color never reuses old clips
                frozen.activeDaylightPhase,
                CssWeatherOverlayRenderer.lightTintColor(frozen.activeDaylightPhase),
                // Null whenever the effect shows no moon, so only clear nights split on it
                frozen.activeMoonPhase,
                // The sun's slot through the day, and meteor shower nights
                frozen.activeSunPosition,
                frozen.activeMeteorShower,
                // Coarse, sticky levels only (WeatherLevels): a few km/h or percent more between
                // syncs keeps the clip; fields the effect does not draw are already neutral
                frozen.activeEffectLevels,
                frozen.settings.effectDuration,
                cfg.wallpaperVersion,
                cfg.wallpaperScale,
                cfg.wallpaperOffsetX,
                cfg.wallpaperOffsetY,
                cfg.intensity,
                cfg.depthEnabled,
                cfg.hasSubjectMask,
                // The sky background and its colors; null while the photo is drawn
                frozen.activeSkyPalette?.let { "${it.name}:${it.colors().contentToString()}" },
                width,
                height,
                density
            )
            // A 32-bit hashCode could map two different configurations to the same clip file
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(parts.joinToString("|").toByteArray(Charsets.UTF_8))
            return digest.take(CLIP_KEY_BYTES).joinToString("") { "%02x".format(it) }
        }
    }
}
