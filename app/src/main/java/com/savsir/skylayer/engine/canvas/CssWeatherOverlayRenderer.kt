package com.savsir.skylayer.engine.canvas

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.util.Log
import com.savsir.skylayer.data.local.WallpaperStorage
import com.savsir.skylayer.domain.model.SkyLayerSnapshot
import com.savsir.skylayer.domain.model.WeatherEffectType
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal data class CloudLayerSpec(
    val tone: CloudTone,
    val driftIndex: Int,
    val topFraction: Float,
    val opacity: Float,
    val flipHorizontal: Boolean = false,
    val heightFraction: Float = 0.34f
)

internal data class EffectRenderProfile(
    val showSun: Boolean = false,
    val sunStrength: Float = 0f,
    val includeLensHalos: Boolean = false,
    val showMoonAndStars: Boolean = false,
    val moonStarsStrength: Float = 0f,
    val moonDiscAlphaScale: Float = 0.78f,
    val cloudLayers: List<CloudLayerSpec> = emptyList(),
    val cloudDriftScale: Float = 1f,
    val parallaxScale: Float = 1f,
    val rainCount: Int = 0,
    val rainSpeedScale: Float = 1f,
    val rainAlphaScale: Float = 1f,
    val rainSlantDeg: Float = 11f,
    val snowCount: Int = 0,
    val showLightning: Boolean = false,
    val fogBandCount: Int = 0
)

/**
 * Full-screen, hardware-accelerated 2D Canvas weather renderer inspired by a clean CSS overlay
 * aesthetic while incorporating multi-layered sky lighting, directional clouds, tapered rain
 * needles, bokeh snow, and optional pre-composited ML Kit subject depth separation.
 */
class CssWeatherOverlayRenderer(
    private val context: Context,
    private val storage: WallpaperStorage,
    private val autoFadeEnabled: Boolean = false,
    private val usePreviewOverride: Boolean = false,
    private val smoothPrecipitation: Boolean = false,
    /** Time source; replaced by a synthetic clock when frames are rendered offline. */
    private val clockNs: () -> Long = System::nanoTime
) {
    private val snapshotRef = AtomicReference(SkyLayerSnapshot())
    private val snapshotReceived = AtomicBoolean(false)

    private val cycleTracker = EffectCycleTracker(clockNs)
    @Volatile
    private var lowPowerHint: Boolean = false
    @Volatile
    private var thermalLevel: Int = RenderPolicy.THERMAL_NORMAL
    private var cachedProfile: EffectRenderProfile? = null
    private var cachedProfileEffect: WeatherEffectType? = null
    private var cachedProfileDaylight: Boolean = false
    private var cachedProfileIntensity: Float = Float.NaN
    private var cachedProfileWind: Float = Float.NaN
    private val cloudBitmapRefs = arrayOfNulls<Bitmap>(CloudTone.entries.size * 2)
    private val fogBitmapRefs = arrayOfNulls<Bitmap>(4)
    private var renderedCycleGeneration: Int = 0
    private val startTimeNs: Long = clockNs()
    private var lastFrameNs: Long = startTimeNs
    private var animationTimeSeconds: Float = 0f
    private var smoothedEffectAlpha: Float = if (autoFadeEnabled) 0f else 1f

    private var viewportWidth: Int = 0
    private var viewportHeight: Int = 0
    private val density: Float = context.resources.displayMetrics.density.coerceAtLeast(1f)

    // Cached source-resolution wallpaper & tightly-cropped subject cutout
    private var cachedWallpaperVersion: Long = -1L
    private var rawWallpaperBitmap: Bitmap? = null
    private var rawSubjectCutoutBitmap: Bitmap? = null
    private var rawCutoutOffsetX: Int = 0
    private var rawCutoutOffsetY: Int = 0
    private var hasSubjectCutout: Boolean = false
    private val wallpaperMatrix = Matrix()
    private val cutoutDrawMatrix = Matrix()

    // 1:1 viewport-fitted static caches to avoid per-frame bilinear Matrix scaling & overdraw
    private var vpCacheW: Int = 0
    private var vpCacheH: Int = 0
    private var vpCacheVersion: Long = -1L
    private var vpCacheScale: Float = Float.NaN
    private var vpCacheOffX: Float = Float.NaN
    private var vpCacheOffY: Float = Float.NaN
    private var viewportWallpaperBitmap: Bitmap? = null
    private var viewportCutoutBitmap: Bitmap? = null
    private var viewportCutoutLeft: Float = 0f
    private var viewportCutoutTop: Float = 0f
    private var vpCutoutOffscreen: Boolean = false

    @Volatile
    private var overrideTransformActive: Boolean = false
    @Volatile
    private var overrideScale: Float = 1f
    @Volatile
    private var overrideOffsetX: Float = 0f
    @Volatile
    private var overrideOffsetY: Float = 0f

    // Pre-baked particle & ray bitmaps (zero per-frame allocations)
    private var rainNeedleDayBitmap: Bitmap? = null
    private var rainNeedleNightBitmap: Bitmap? = null
    private var snowFlakeDayBitmap: Bitmap? = null
    private var snowFlakeNightBitmap: Bitmap? = null
    private var starPinpointBitmap: Bitmap? = null
    private var moonDiscBitmap: Bitmap? = null
    private var sunRayBitmap: Bitmap? = null

    // Reusable drawing primitives
    private val fastBlitPaint = Paint()
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shapePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val flashCutoutPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    // Night dimming: one full-screen rect over the wallpaper, and the same tint applied to the
    // subject cutout's own pixels so it does not pop out brighter than the dimmed scene behind it.
    private val nightDimPaint = Paint().apply { color = NIGHT_DIM_COLOR }
    private val nightDimFilter = PorterDuffColorFilter(NIGHT_DIM_COLOR, PorterDuff.Mode.SRC_ATOP)
    private val nightFastBlitPaint = Paint().apply { colorFilter = nightDimFilter }
    private val nightCutoutPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = nightDimFilter
    }
    private var lastFlashTintAlpha: Int = -1

    private val drawMatrix = Matrix()
    private val drawRect = RectF()
    private val tempBoundsRectF = RectF()

    // Cached shaders invalidated only on viewport resize
    private var shaderCacheW: Int = 0
    private var shaderCacheH: Int = 0
    private var dayBackdropShader: Shader? = null
    private var nightBackdropShader: Shader? = null
    private var sunGlowShader: Shader? = null
    private var lensFlareShader: Shader? = null
    private var moonGlowOuterShader: Shader? = null
    private var lightningFlashShader: Shader? = null
    private var fogHazeDayShader: Shader? = null
    private var fogHazeNightShader: Shader? = null
    private var nightSkyAmbienceShader: Shader? = null

    fun updateSnapshot(snapshot: SkyLayerSnapshot) {
        snapshotRef.set(snapshot)
        snapshotReceived.set(true)
    }

    fun setLiveTransformOverride(scale: Float, offsetX: Float, offsetY: Float) {
        overrideScale = scale.coerceIn(MIN_WALLPAPER_SCALE, MAX_WALLPAPER_SCALE)
        overrideOffsetX = offsetX
        overrideOffsetY = offsetY
        overrideTransformActive = true
    }

    fun clearLiveTransformOverride() {
        overrideTransformActive = false
    }

    fun currentSourceAspectDimensions(): Pair<Int, Int>? {
        val bmp = rawWallpaperBitmap ?: return null
        if (bmp.isRecycled) return null
        return bmp.width to bmp.height
    }

    fun hasSnapshot(): Boolean = snapshotReceived.get()

    fun currentSnapshot(): SkyLayerSnapshot = snapshotRef.get()

    fun restartEffects() {
        cycleTracker.restart()
    }

    fun stopEffects() {
        cycleTracker.stop()
    }

    /** Thread-safe hints that scale frame pacing and particle density (battery saver / thermal). */
    fun setPerformanceHints(lowPower: Boolean, thermalLevel: Int) {
        lowPowerHint = lowPower
        this.thermalLevel = thermalLevel
    }

    /**
     * Blocks until the asynchronously baked cloud/fog textures of the current effect are ready.
     * Offline rendering needs them from the very first frame; live rendering just fades them in.
     */
    internal fun awaitEffectAssets(timeoutMs: Long): Boolean {
        val snapshot = snapshotRef.get()
        val effectType = if (usePreviewOverride) snapshot.studioPreviewEffectType else snapshot.activeEffectType
        val isDaylight = if (usePreviewOverride) snapshot.studioPreviewIsDaylight else snapshot.activeIsDaylight
        val profile = profileFor(
            effectType,
            isDaylight,
            snapshot.config.intensity,
            snapshot.weather.windSpeedKmh.toFloat()
        )
        val fogBands = profile.fogBandCount.coerceAtMost(4)
        val deadlineNs = System.nanoTime() + timeoutMs * 1_000_000L
        while (true) {
            var ready = true
            for (layer in profile.cloudLayers) {
                if (getOrRequestCloudBitmap(layer.tone, isDaylight) == null) ready = false
            }
            for (i in 0 until fogBands) {
                if (getOrRequestFogBitmap(i % 2, isDaylight) == null) ready = false
            }
            if (ready) return true
            if (System.nanoTime() >= deadlineNs) return false
            Thread.sleep(15L)
        }
    }

    fun recommendedFrameIntervalMs(lowPower: Boolean): Long {
        val snapshot = snapshotRef.get()
        val effect = if (usePreviewOverride) snapshot.studioPreviewEffectType else snapshot.activeEffectType
        return RenderPolicy.frameIntervalMs(effect, lowPower || lowPowerHint, thermalLevel, smoothPrecipitation)
    }

    /**
     * Renders one full-screen frame onto [canvas] at dimensions ([width], [height]).
     * Returns true if animation should continue for subsequent frames.
     */
    fun drawFrame(canvas: Canvas, width: Int, height: Int): Boolean {
        val safeW = width.coerceAtLeast(1)
        val safeH = height.coerceAtLeast(1)
        viewportWidth = safeW
        viewportHeight = safeH

        val snapshot = snapshotRef.get()
        val cfg = snapshot.config
        val effectType = if (usePreviewOverride) snapshot.studioPreviewEffectType else snapshot.activeEffectType
        val isDaylight = if (usePreviewOverride) snapshot.studioPreviewIsDaylight else snapshot.activeIsDaylight

        ensureParticleBitmaps()
        ensureWallpaperAssets(
            wallpaperPath = cfg.wallpaperPath,
            maskPath = cfg.maskPath,
            hasSubjectMask = cfg.hasSubjectMask,
            version = cfg.wallpaperVersion
        )
        ensureCachedShaders(safeW, safeH)

        val activeScale = if (overrideTransformActive) overrideScale else cfg.wallpaperScale
        val activeOffX = if (overrideTransformActive) overrideOffsetX else cfg.wallpaperOffsetX
        val activeOffY = if (overrideTransformActive) overrideOffsetY else cfg.wallpaperOffsetY
        val wp = rawWallpaperBitmap
        if (wp != null && !wp.isRecycled) {
            fillWallpaperTransformMatrix(
                srcW = wp.width,
                srcH = wp.height,
                dstW = safeW,
                dstH = safeH,
                userScale = activeScale,
                offsetXNorm = activeOffX,
                offsetYNorm = activeOffY,
                outMatrix = wallpaperMatrix
            )
            if (hasSubjectCutout) {
                cutoutDrawMatrix.set(wallpaperMatrix)
                cutoutDrawMatrix.preTranslate(rawCutoutOffsetX.toFloat(), rawCutoutOffsetY.toFloat())
            }
        }
        val useDepthCutout = cfg.depthEnabled && hasSubjectCutout && rawSubjectCutoutBitmap != null
        if (!overrideTransformActive) {
            ensureViewportCache(
                safeW = safeW,
                safeH = safeH,
                version = cfg.wallpaperVersion,
                scale = activeScale,
                offX = activeOffX,
                offY = activeOffY,
                needsCutout = useDepthCutout
            )
        }

        val nowNs = clockNs()
        val dtSeconds = ((nowNs - lastFrameNs) / 1_000_000_000.0).toFloat().coerceIn(0.001f, 0.1f)
        lastFrameNs = nowNs

        val currentGeneration = cycleTracker.generation
        if (currentGeneration != renderedCycleGeneration) {
            renderedCycleGeneration = currentGeneration
            smoothedEffectAlpha = 0f
        }

        val cycleElapsedSeconds = ((nowNs - cycleTracker.cycleStartNs) / 1_000_000_000.0).toFloat().coerceAtLeast(0f)
        val effectAlpha = if (autoFadeEnabled) {
            if (cycleTracker.isStopped) {
                smoothedEffectAlpha = 0f
                0f
            } else {
                val targetAlpha = computeEffectAlpha(
                    elapsedSeconds = cycleElapsedSeconds,
                    durationSeconds = snapshot.settings.effectDuration.seconds.toFloat()
                )
                smoothedEffectAlpha = targetAlpha
                targetAlpha
            }
        } else {
            1f
        }

        val isEffectActive = effectAlpha > 0.001f
        val isPendingFadeIn = autoFadeEnabled &&
            !cycleTracker.isStopped &&
            cycleElapsedSeconds < FADE_START_DELAY_SECONDS

        if (isEffectActive) {
            animationTimeSeconds = (animationTimeSeconds + dtSeconds) % 3600f
        }
        val t = if (autoFadeEnabled) animationTimeSeconds else ((nowNs - startTimeNs) / 1_000_000_000.0).toFloat()

        // 1. Base Wallpaper (untouched by day, lightly dimmed at night)
        drawBaseWallpaper(canvas, safeW, safeH, isDaylight)

        if (!isEffectActive) {
            return isPendingFadeIn
        }

        // Severe device heat: leave only the plain wallpaper and let the render thread sleep.
        val thermal = thermalLevel
        if (thermal >= RenderPolicy.THERMAL_PAUSED) {
            return false
        }

        val profile = resolveProfile(
            effectType = effectType,
            isDaylight = isDaylight,
            intensity = cfg.intensity,
            windSpeedKmh = snapshot.weather.windSpeedKmh.toFloat()
        )
        val particleScale = RenderPolicy.particleScale(lowPowerHint, thermal)
        val rainTotal = (profile.rainCount * particleScale).roundToInt()
        val snowTotal = (profile.snowCount * particleScale).roundToInt()

        // Stationary celestial sky elements (moon & stars remain fixed without parallax sway)
        if (profile.showMoonAndStars) {
            drawMoonAndStarsLayer(
                canvas = canvas,
                width = safeW,
                height = safeH,
                t = t,
                strength = profile.moonStarsStrength * effectAlpha,
                moonDiscAlphaScale = profile.moonDiscAlphaScale
            )
        } else if (!isDaylight && profile.fogBandCount == 0) {
            // Subtle nocturnal upper-sky tint for overcast, rain, storm, and snow at night
            shapePaint.shader = nightSkyAmbienceShader
            shapePaint.alpha = (255f * effectAlpha * (0.60f + 0.40f * cfg.intensity)).roundToInt().coerceIn(0, 255)
            // The gradient is fully transparent below NIGHT_AMBIENCE_END of the height; skip those pixels
            canvas.drawRect(0f, 0f, safeW.toFloat(), safeH * NIGHT_AMBIENCE_END, shapePaint)
            shapePaint.shader = null
        }

        // Subtle CSS-style breathing parallax across clouds, rays & precipitation
        val pxPeriod = if (profile.parallaxScale < 0.5f) 34.0 else 16.0
        val parallaxPhase = (sin(2.0 * PI * (t / pxPeriod)).toFloat() * 0.5f + 0.5f)
        val pxScale = 1f + 0.025f * profile.parallaxScale * parallaxPhase
        val pxTx = -8f * density * profile.parallaxScale * parallaxPhase
        val pxTy = -5f * density * profile.parallaxScale * parallaxPhase

        // 2. Back Weather Layer (behind subject cutout)
        canvas.save()
        canvas.translate(safeW * 0.5f + pxTx, safeH * 0.5f + pxTy)
        canvas.scale(pxScale, pxScale)
        canvas.translate(-safeW * 0.5f, -safeH * 0.5f)

        if (profile.showSun) {
            drawSunLayer(canvas, safeW, safeH, t, profile.sunStrength * effectAlpha, profile.includeLensHalos)
        }
        if (profile.cloudLayers.isNotEmpty()) {
            drawCloudLayers(
                canvas = canvas,
                width = safeW,
                height = safeH,
                t = t,
                layers = profile.cloudLayers,
                alphaScale = effectAlpha * (0.55f + 0.45f * cfg.intensity),
                isDaylight = isDaylight,
                driftScale = profile.cloudDriftScale
            )
        }

        var flashStrength = 0f
        if (profile.showLightning) {
            flashStrength = drawLightningLayer(
                canvas = canvas,
                width = safeW,
                height = safeH,
                t = t,
                alphaScale = effectAlpha * (0.55f + 0.45f * cfg.intensity),
                isDaylight = isDaylight
            )
        }

        if (rainTotal > 0) {
            val farCount = if (useDepthCutout) (rainTotal * 0.32f).roundToInt() else 0
            if (farCount > 0) {
                drawRainParticles(
                    canvas = canvas,
                    width = safeW,
                    height = safeH,
                    t = t,
                    startIndex = 0,
                    count = farCount,
                    speedScale = profile.rainSpeedScale * 0.85f,
                    slantDeg = profile.rainSlantDeg,
                    alphaScale = profile.rainAlphaScale * 0.65f * effectAlpha,
                    isDaylight = isDaylight
                )
            }
        }

        if (snowTotal > 0) {
            val farSnow = if (useDepthCutout) (snowTotal * 0.30f).roundToInt() else 0
            if (farSnow > 0) {
                drawSnowParticles(
                    canvas = canvas,
                    width = safeW,
                    height = safeH,
                    t = t,
                    startIndex = 0,
                    count = farSnow,
                    alphaScale = effectAlpha * 0.72f,
                    isDaylight = isDaylight
                )
            }
        }
        canvas.restore()

        // 3. Foreground Subject Cutout (1:1 viewport-cropped bitmap when settled, or matrix-aligned during pinch)
        if (useDepthCutout) {
            drawSubjectCutout(canvas, flashStrength, isDaylight)
        }

        // 4. Front Weather Layer (in front of subject cutout, full-screen edge-to-edge)
        canvas.save()
        canvas.translate(safeW * 0.5f + pxTx, safeH * 0.5f + pxTy)
        canvas.scale(pxScale, pxScale)
        canvas.translate(-safeW * 0.5f, -safeH * 0.5f)

        if (rainTotal > 0) {
            val farOffset = if (useDepthCutout) (rainTotal * 0.32f).roundToInt() else 0
            drawRainParticles(
                canvas = canvas,
                width = safeW,
                height = safeH,
                t = t,
                startIndex = farOffset,
                count = rainTotal - farOffset,
                speedScale = profile.rainSpeedScale,
                slantDeg = profile.rainSlantDeg,
                alphaScale = profile.rainAlphaScale * effectAlpha,
                isDaylight = isDaylight
            )
        }

        if (snowTotal > 0) {
            val farOffset = if (useDepthCutout) (snowTotal * 0.30f).roundToInt() else 0
            drawSnowParticles(
                canvas = canvas,
                width = safeW,
                height = safeH,
                t = t,
                startIndex = farOffset,
                count = snowTotal - farOffset,
                alphaScale = effectAlpha,
                isDaylight = isDaylight
            )
        }

        if (profile.fogBandCount > 0) {
            drawFogLayers(
                canvas = canvas,
                width = safeW,
                height = safeH,
                t = t,
                bandCount = profile.fogBandCount,
                alphaScale = effectAlpha * (0.50f + 0.50f * cfg.intensity),
                isDaylight = isDaylight
            )
        }

        canvas.restore()
        return true
    }

    private fun drawSubjectCutout(canvas: Canvas, flashStrength: Float, isDaylight: Boolean) {
        if (!overrideTransformActive) {
            if (vpCutoutOffscreen) return
            val vpCutout = viewportCutoutBitmap
            if (vpCutout != null && !vpCutout.isRecycled) {
                val blit = if (isDaylight) fastBlitPaint else nightFastBlitPaint
                canvas.drawBitmap(vpCutout, viewportCutoutLeft, viewportCutoutTop, blit)
                if (flashStrength > 0.08f) {
                    prepareFlashCutoutPaint(flashStrength)
                    canvas.drawBitmap(vpCutout, viewportCutoutLeft, viewportCutoutTop, flashCutoutPaint)
                }
                return
            }
        }
        val cutout = rawSubjectCutoutBitmap ?: return
        if (cutout.isRecycled) return
        canvas.drawBitmap(cutout, cutoutDrawMatrix, if (isDaylight) bitmapPaint else nightCutoutPaint)
        if (flashStrength > 0.08f) {
            prepareFlashCutoutPaint(flashStrength)
            canvas.drawBitmap(cutout, cutoutDrawMatrix, flashCutoutPaint)
        }
    }

    private fun prepareFlashCutoutPaint(flashStrength: Float) {
        val tintAlpha = (flashStrength * 68f).roundToInt().coerceIn(0, 80)
        if (tintAlpha != lastFlashTintAlpha) {
            lastFlashTintAlpha = tintAlpha
            flashCutoutPaint.colorFilter = PorterDuffColorFilter(
                Color.argb(tintAlpha, 210, 232, 255),
                PorterDuff.Mode.SRC_ATOP
            )
        }
    }

    private fun drawBaseWallpaper(canvas: Canvas, width: Int, height: Int, isDaylight: Boolean) {
        val vpWp = if (!overrideTransformActive) viewportWallpaperBitmap else null
        if (vpWp != null && !vpWp.isRecycled) {
            canvas.drawBitmap(vpWp, 0f, 0f, fastBlitPaint)
            if (!isDaylight) canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), nightDimPaint)
            return
        }
        val wp = rawWallpaperBitmap
        if (wp != null && !wp.isRecycled) {
            canvas.drawBitmap(wp, wallpaperMatrix, bitmapPaint)
            if (!isDaylight) canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), nightDimPaint)
            return
        }
        // The built-in night backdrop gradient is already dark; it gets no extra dimming
        shapePaint.shader = if (isDaylight) dayBackdropShader else nightBackdropShader
        shapePaint.alpha = 255
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), shapePaint)
        shapePaint.shader = null
    }

    private fun drawSunLayer(
        canvas: Canvas,
        width: Int,
        height: Int,
        t: Float,
        strength: Float,
        includeHalos: Boolean
    ) {
        if (strength <= 0.005f) return
        val minDim = minOf(width, height).toFloat()
        val sunX = width * 0.08f
        val sunY = height * 0.03f

        // Slowly rotating sun-rays fanning out across the full screen. A single layer: the former
        // counter-rotating second layer cost one more full-screen blend per frame.
        val rayRadius = hypot(width.toFloat(), height.toFloat()) * 0.90f
        val rot = (t * 0.64f) % 360f

        sunRayBitmap?.let { bmp ->
            if (!bmp.isRecycled) {
                canvas.save()
                canvas.rotate(rot, sunX, sunY)
                drawRect.set(sunX - rayRadius, sunY - rayRadius, sunX + rayRadius, sunY + rayRadius)
                bitmapPaint.alpha = (250f * strength).roundToInt().coerceIn(0, 255)
                canvas.drawBitmap(bmp, null, drawRect, bitmapPaint)
                canvas.restore()
            }
        }
        bitmapPaint.alpha = 255

        // Pulsing warm radial sun glow
        val pulse = 1f + 0.06f * (sin(2.0 * PI * (t / 6.0)).toFloat() * 0.5f + 0.5f)
        val glowRadius = minDim * 0.62f * pulse
        canvas.save()
        canvas.translate(sunX, sunY)
        canvas.scale(pulse, pulse)
        canvas.translate(-sunX, -sunY)
        shapePaint.shader = sunGlowShader
        shapePaint.alpha = ((0.92f + 0.08f * (pulse - 1f) / 0.06f) * 255f * strength).roundToInt().coerceIn(0, 255)
        canvas.drawCircle(sunX, sunY, glowRadius / pulse, shapePaint)
        canvas.restore()
        shapePaint.shader = null

        // Soft CSS-style subtle optical lens flare near upper-left sun glow (feathered to 0, no hard rings)
        if (includeHalos) {
            val flareX = sunX + width * 0.14f
            val flareY = sunY + height * 0.085f
            shapePaint.shader = lensFlareShader
            shapePaint.alpha = (255f * strength).roundToInt().coerceIn(0, 255)
            canvas.drawCircle(flareX, flareY, 22f * density, shapePaint)
            shapePaint.shader = null
        }
    }

    private fun drawMoonAndStarsLayer(
        canvas: Canvas,
        width: Int,
        height: Int,
        t: Float,
        strength: Float,
        moonDiscAlphaScale: Float
    ) {
        if (strength <= 0.005f) return

        // Stationary pinpoint stars with gentle breathing opacity
        val starBmp = starPinpointBitmap
        if (starBmp != null && !starBmp.isRecycled) {
            for (star in STARS) {
                val sx = star.xFrac * width
                val sy = star.yFrac * height
                val twinkleWave = sin(2.0 * PI * (t / star.periodSec) + star.phase).toFloat() * 0.5f + 0.5f
                val twinkle = 0.56f + 0.44f * twinkleWave
                val verticalFade = 1f - CloudBitmapBaker.smoothstep(0.34f, 0.60f, star.yFrac)
                val alpha = (twinkle * star.magnitude * verticalFade * strength * 225f)
                    .roundToInt()
                    .coerceIn(0, 255)
                if (alpha <= 3) continue

                val halfSize = star.sizeDp * density * 2.15f
                drawRect.set(sx - halfSize, sy - halfSize, sx + halfSize, sy + halfSize)
                particlePaint.alpha = alpha
                canvas.drawBitmap(starBmp, null, drawRect, particlePaint)
            }
            particlePaint.alpha = 255
        }

        // Top-left atmospheric moon halo + textured lunar disc
        val moonX = 46f * density
        val moonY = 54f * density
        val pulse = 1f + 0.04f * (sin(2.0 * PI * (t / 10.0)).toFloat() * 0.5f + 0.5f)

        canvas.save()
        canvas.translate(moonX, moonY)
        canvas.scale(pulse, pulse)
        canvas.translate(-moonX, -moonY)
        shapePaint.shader = moonGlowOuterShader
        shapePaint.alpha = (210f * strength).roundToInt().coerceIn(0, 255)
        canvas.drawCircle(moonX, moonY, 145f * density, shapePaint)
        canvas.restore()
        shapePaint.shader = null

        val moonBmp = moonDiscBitmap
        if (moonBmp != null && !moonBmp.isRecycled) {
            val halfMoon = 20f * density
            drawRect.set(moonX - halfMoon, moonY - halfMoon, moonX + halfMoon, moonY + halfMoon)
            bitmapPaint.alpha = (255f * moonDiscAlphaScale * strength).roundToInt().coerceIn(0, 255)
            canvas.drawBitmap(moonBmp, null, drawRect, bitmapPaint)
            bitmapPaint.alpha = 255
        }
    }

    private fun drawCloudLayers(
        canvas: Canvas,
        width: Int,
        height: Int,
        t: Float,
        layers: List<CloudLayerSpec>,
        alphaScale: Float,
        isDaylight: Boolean,
        driftScale: Float
    ) {
        val cloudW = width * 1.42f
        val baseLeft = -width * 0.21f
        val ampScale = driftScale.coerceIn(0.15f, 1.2f)
        val speedScale = if (driftScale < 0.5f) 0.42f else 1f

        for (layer in layers) {
            val bmp = getOrRequestCloudBitmap(layer.tone, isDaylight) ?: continue
            if (bmp.isRecycled) continue

            val dxFrac: Float
            val dyDp: Float
            val scaleY: Float
            when (layer.driftIndex) {
                1 -> {
                    val p = sin(2.0 * PI * (t * speedScale / 22.0)).toFloat()
                    dxFrac = 0.060f * ampScale * p
                    dyDp = 3.0f * density * ampScale * p
                    scaleY = 1f + 0.03f * ampScale * (p * 0.5f + 0.5f)
                }
                2 -> {
                    val p = sin(2.0 * PI * (t * speedScale / 31.0) + 1.2).toFloat()
                    dxFrac = -0.068f * ampScale * p
                    dyDp = 4.0f * density * ampScale * p
                    scaleY = 1f + 0.025f * ampScale * (1f - (p * 0.5f + 0.5f))
                }
                else -> {
                    val p = sin(2.0 * PI * (t * speedScale / 40.0) + 2.4).toFloat()
                    dxFrac = 0.055f * ampScale * p
                    dyDp = 2.5f * density * ampScale * p
                    scaleY = 1f
                }
            }

            val cloudH = height * layer.heightFraction * scaleY
            val top = height * layer.topFraction + dyDp
            val left = baseLeft + width * dxFrac
            drawRect.set(left, top, left + cloudW, top + cloudH)
            bitmapPaint.alpha = (255f * layer.opacity * alphaScale).roundToInt().coerceIn(0, 255)
            if (layer.flipHorizontal) {
                canvas.save()
                canvas.scale(-1f, 1f, drawRect.centerX(), drawRect.centerY())
                canvas.drawBitmap(bmp, null, drawRect, bitmapPaint)
                canvas.restore()
            } else {
                canvas.drawBitmap(bmp, null, drawRect, bitmapPaint)
            }
        }
        bitmapPaint.alpha = 255
    }

    private fun drawRainParticles(
        canvas: Canvas,
        width: Int,
        height: Int,
        t: Float,
        startIndex: Int,
        count: Int,
        speedScale: Float,
        slantDeg: Float,
        alphaScale: Float,
        isDaylight: Boolean
    ) {
        val needle = if (isDaylight) rainNeedleDayBitmap else rainNeedleNightBitmap
        if (needle == null || needle.isRecycled || count <= 0) return

        val slantRad = Math.toRadians(slantDeg.toDouble()).toFloat()
        val travelY = height * 1.24f
        val travelX = -travelY * sin(slantRad)
        val spawnSpanX = width * 1.16f + abs(travelX)
        val startBaseX = -width * 0.04f + if (travelX > 0f) -travelX else 0f
        val tintMultiplier = if (isDaylight) 1f else 0.84f

        val endIndex = (startIndex + count).coerceAtMost(RAIN_DROPS.size)
        for (i in startIndex until endIndex) {
            val drop = RAIN_DROPS[i]
            val dur = drop.durationSec / speedScale.coerceAtLeast(0.4f)
            val progress = (((t / dur) + drop.phase) % 1f + 1f) % 1f

            // CSS rainfall envelope: quick fade-in at 8%, steady through 88%, fade-out at bottom
            val env = when {
                progress < 0.08f -> progress / 0.08f
                progress > 0.88f -> ((1f - progress) / 0.12f).coerceAtLeast(0f)
                else -> 1f
            }
            val alpha = (drop.baseAlpha * env * alphaScale * tintMultiplier * 255f).roundToInt().coerceIn(0, 255)
            if (alpha <= 2) continue

            val startX = startBaseX + drop.xFrac * spawnSpanX
            val startY = -height * 0.12f
            val x = startX + travelX * progress
            val y = startY + travelY * progress

            val targetW = drop.widthDp * density
            val targetH = drop.lengthDp * density
            if (y + targetH < -16f || y - targetH > height + 16f || x + targetH < -16f || x - targetH > width + 16f) {
                continue
            }

            drawMatrix.reset()
            drawMatrix.setScale(targetW / needle.width.toFloat(), targetH / needle.height.toFloat())
            drawMatrix.postRotate(slantDeg)
            drawMatrix.postTranslate(x, y)

            particlePaint.alpha = alpha
            canvas.drawBitmap(needle, drawMatrix, particlePaint)
        }
        particlePaint.alpha = 255
    }

    private fun drawSnowParticles(
        canvas: Canvas,
        width: Int,
        height: Int,
        t: Float,
        startIndex: Int,
        count: Int,
        alphaScale: Float,
        isDaylight: Boolean
    ) {
        val flakeBmp = if (isDaylight) snowFlakeDayBitmap else snowFlakeNightBitmap
        if (flakeBmp == null || flakeBmp.isRecycled || count <= 0) return

        val tintScale = if (isDaylight) 1f else 0.88f
        val endIndex = (startIndex + count).coerceAtMost(SNOW_FLAKES.size)

        for (i in startIndex until endIndex) {
            val flake = SNOW_FLAKES[i]
            val progress = (((t / flake.durationSec) + flake.phase) % 1f + 1f) % 1f
            val env = when {
                progress < 0.10f -> progress / 0.10f
                progress > 0.88f -> ((1f - progress) / 0.12f).coerceAtLeast(0f)
                else -> 1f
            }
            val alpha = (flake.opacity * env * alphaScale * tintScale * 255f).roundToInt().coerceIn(0, 255)
            if (alpha <= 2) continue

            val sway = sin(progress * PI * 2.0 + flake.phase * 6.28).toFloat() * flake.driftDp * density
            val x = flake.xFrac * width + sway
            val y = -height * 0.08f + height * 1.18f * progress
            val sizePx = flake.sizeDp * density
            val halfSize = sizePx * 0.5f
            if (y + halfSize < 0f || y - halfSize > height || x + halfSize < 0f || x - halfSize > width) {
                continue
            }

            drawRect.set(x - halfSize, y - halfSize, x + halfSize, y + halfSize)
            particlePaint.alpha = alpha
            canvas.drawBitmap(flakeBmp, null, drawRect, particlePaint)
        }
        particlePaint.alpha = 255
    }

    private fun drawLightningLayer(
        canvas: Canvas,
        width: Int,
        height: Int,
        t: Float,
        alphaScale: Float,
        isDaylight: Boolean
    ): Float {
        if (alphaScale <= 0.01f) return 0f

        // Subtle, natural sheet-lightning flash across the screen (stronger contrast at night)
        val cycleLen = 5.4f
        val cycleIdx = (t / cycleLen).toInt()
        val phase = (t % cycleLen) / cycleLen

        val triggerOffset = 0.14f + pseudoRand(cycleIdx, 701) * 0.36f
        val local = phase - triggerOffset
        val pulse1 = when {
            local in 0f..0.018f -> local / 0.018f
            local in 0.018f..0.055f -> 1f - (local - 0.018f) / 0.037f
            else -> 0f
        }
        val local2 = local - 0.048f
        val pulse2 = when {
            local2 in 0f..0.015f -> (local2 / 0.015f) * 0.70f
            local2 in 0.015f..0.068f -> (1f - (local2 - 0.015f) / 0.053f) * 0.70f
            else -> 0f
        }
        val flicker = max(pulse1, pulse2).coerceIn(0f, 1f)
        if (flicker <= 0.01f) return 0f

        val shiftX = (pseudoRand(cycleIdx, 733) - 0.5f) * width * 0.45f
        val flashGain = if (isDaylight) 0.66f else 0.88f
        canvas.save()
        canvas.translate(shiftX, 0f)
        shapePaint.shader = lightningFlashShader
        shapePaint.alpha = (flicker * flashGain * alphaScale * 255f).roundToInt().coerceIn(0, 255)
        canvas.drawRect(-shiftX, 0f, width.toFloat() - shiftX, height.toFloat(), shapePaint)
        canvas.restore()
        shapePaint.shader = null

        return flicker * alphaScale
    }

    private fun drawFogLayers(
        canvas: Canvas,
        width: Int,
        height: Int,
        t: Float,
        bandCount: Int,
        alphaScale: Float,
        isDaylight: Boolean
    ) {
        if (alphaScale <= 0.005f) return

        // Soft full-screen atmospheric mist veil (clean & ethereal, no blotchy clouds)
        shapePaint.shader = if (isDaylight) fogHazeDayShader else fogHazeNightShader
        shapePaint.alpha = (255f * alphaScale).roundToInt().coerceIn(0, 255)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), shapePaint)
        shapePaint.shader = null

        if (bandCount <= 0) return
        val fogW = width * 1.75f
        val fogH = height * 0.38f
        val bands = bandCount.coerceAtMost(4)

        for (i in 0 until bands) {
            val bmp = getOrRequestFogBitmap(i % 2, isDaylight) ?: continue
            if (bmp.isRecycled) continue

            val dir = if (i % 2 == 0) 1f else -1f
            val period = 26.0 + i * 5.0
            val wave = sin(2.0 * PI * (t / period) + i * 1.35).toFloat()
            val dx = width * 0.08f * wave * dir
            val dy = 6f * density * sin(2.0 * PI * (t / 22.0) + i * 0.9).toFloat()

            val yFrac = 0.02f + i * 0.23f
            val left = -width * 0.375f + dx
            val top = height * yFrac + dy

            drawRect.set(left, top, left + fogW, top + fogH)
            bitmapPaint.alpha = (255f * (0.72f + 0.22f * (wave * 0.5f + 0.5f)) * alphaScale)
                .roundToInt()
                .coerceIn(0, 255)
            if (i % 2 == 1) {
                canvas.save()
                canvas.scale(-1f, 1f, drawRect.centerX(), drawRect.centerY())
                canvas.drawBitmap(bmp, null, drawRect, bitmapPaint)
                canvas.restore()
            } else {
                canvas.drawBitmap(bmp, null, drawRect, bitmapPaint)
            }
        }
        bitmapPaint.alpha = 255
    }

    private fun ensureWallpaperAssets(
        wallpaperPath: String?,
        maskPath: String?,
        hasSubjectMask: Boolean,
        version: Long
    ) {
        if (version == cachedWallpaperVersion) {
            return
        }
        cachedWallpaperVersion = version
        invalidateViewportCache()

        // Previous frames may still be rendering on a hardware canvas: drop, never recycle
        rawWallpaperBitmap = null
        rawSubjectCutoutBitmap = null
        rawCutoutOffsetX = 0
        rawCutoutOffsetY = 0
        hasSubjectCutout = false

        val rawWallpaper = storage.loadBitmap(wallpaperPath) ?: return
        rawWallpaperBitmap = rawWallpaper

        if (hasSubjectMask) {
            val rawMask = storage.loadBitmap(maskPath)
            if (rawMask != null) {
                val maskBounds = findMaskBounds(rawMask)
                if (maskBounds != null) {
                    val scaleX = rawWallpaper.width.toFloat() / rawMask.width.coerceAtLeast(1)
                    val scaleY = rawWallpaper.height.toFloat() / rawMask.height.coerceAtLeast(1)
                    val cropLeft = (floor(maskBounds.left * scaleX).toInt() - 2).coerceIn(0, rawWallpaper.width - 1)
                    val cropTop = (floor(maskBounds.top * scaleY).toInt() - 2).coerceIn(0, rawWallpaper.height - 1)
                    val cropRight = (ceil((maskBounds.right + 1) * scaleX).toInt() + 2).coerceIn(cropLeft + 1, rawWallpaper.width)
                    val cropBottom = (ceil((maskBounds.bottom + 1) * scaleY).toInt() + 2).coerceIn(cropTop + 1, rawWallpaper.height)
                    val cropW = (cropRight - cropLeft).coerceAtLeast(1)
                    val cropH = (cropBottom - cropTop).coerceAtLeast(1)

                    val cutout = Bitmap.createBitmap(cropW, cropH, Bitmap.Config.ARGB_8888)
                    val cutoutCanvas = Canvas(cutout)
                    val srcRect = Rect(cropLeft, cropTop, cropRight, cropBottom)
                    val dstRect = Rect(0, 0, cropW, cropH)
                    cutoutCanvas.drawBitmap(rawWallpaper, srcRect, dstRect, null)
                    val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
                    }
                    if (rawMask.width == rawWallpaper.width && rawMask.height == rawWallpaper.height) {
                        cutoutCanvas.drawBitmap(rawMask, srcRect, dstRect, maskPaint)
                    } else {
                        val scaleMatrix = Matrix().apply {
                            setScale(scaleX, scaleY)
                            postTranslate(-cropLeft.toFloat(), -cropTop.toFloat())
                        }
                        cutoutCanvas.drawBitmap(rawMask, scaleMatrix, maskPaint)
                    }
                    rawCutoutOffsetX = cropLeft
                    rawCutoutOffsetY = cropTop
                    rawSubjectCutoutBitmap = cutout
                    hasSubjectCutout = true
                }
                rawMask.recycle()
            }
        }
    }

    private fun findMaskBounds(mask: Bitmap): Rect? {
        val w = mask.width
        val h = mask.height
        if (w <= 0 || h <= 0) return null
        val row = IntArray(w)
        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        for (y in 0 until h) {
            mask.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                if (((row[x] ushr 24) and 0xFF) > 2) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        return if (maxX >= minX && maxY >= minY) Rect(minX, minY, maxX, maxY) else null
    }

    private fun ensureViewportCache(
        safeW: Int,
        safeH: Int,
        version: Long,
        scale: Float,
        offX: Float,
        offY: Float,
        needsCutout: Boolean
    ) {
        val wp = rawWallpaperBitmap
        if (wp == null || wp.isRecycled) {
            invalidateViewportCache()
            return
        }

        val transformMatches = vpCacheW == safeW &&
            vpCacheH == safeH &&
            vpCacheVersion == version &&
            vpCacheScale == scale &&
            vpCacheOffX == offX &&
            vpCacheOffY == offY

        val wpValid = viewportWallpaperBitmap?.let { !it.isRecycled } == true
        val cutoutValid = !needsCutout || vpCutoutOffscreen || (viewportCutoutBitmap?.let { !it.isRecycled } == true)
        if (transformMatches && wpValid && cutoutValid) {
            return
        }

        // Replaced bitmaps are only dropped: earlier hardware-canvas frames may still read them
        if (!transformMatches || !wpValid) {
            viewportWallpaperBitmap =Bitmap.createBitmap(safeW, safeH, Bitmap.Config.ARGB_8888).apply {
                val c = Canvas(this)
                c.drawColor(Color.BLACK)
                c.drawBitmap(wp, wallpaperMatrix, bitmapPaint)
                setHasAlpha(false)
            }
        }

        if (needsCutout && (!transformMatches || (!vpCutoutOffscreen && (viewportCutoutBitmap == null || viewportCutoutBitmap?.isRecycled == true)))) {
            viewportCutoutBitmap = null
            vpCutoutOffscreen = false
            val cutout = rawSubjectCutoutBitmap
            if (cutout != null && !cutout.isRecycled) {
                tempBoundsRectF.set(0f, 0f, cutout.width.toFloat(), cutout.height.toFloat())
                cutoutDrawMatrix.mapRect(tempBoundsRectF)
                val dstLeft = floor(tempBoundsRectF.left.toDouble()).toInt().coerceIn(0, safeW)
                val dstTop = floor(tempBoundsRectF.top.toDouble()).toInt().coerceIn(0, safeH)
                val dstRight = ceil(tempBoundsRectF.right.toDouble()).toInt().coerceIn(0, safeW)
                val dstBottom = ceil(tempBoundsRectF.bottom.toDouble()).toInt().coerceIn(0, safeH)
                val dstW = dstRight - dstLeft
                val dstH = dstBottom - dstTop
                if (dstW > 0 && dstH > 0) {
                    viewportCutoutBitmap = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888).apply {
                        val c = Canvas(this)
                        c.translate(-dstLeft.toFloat(), -dstTop.toFloat())
                        c.drawBitmap(cutout, cutoutDrawMatrix, bitmapPaint)
                    }
                    viewportCutoutLeft = dstLeft.toFloat()
                    viewportCutoutTop = dstTop.toFloat()
                } else {
                    vpCutoutOffscreen = true
                }
            }
        } else if (!needsCutout) {
            viewportCutoutBitmap = null
            vpCutoutOffscreen = false
        }

        vpCacheW = safeW
        vpCacheH = safeH
        vpCacheVersion = version
        vpCacheScale = scale
        vpCacheOffX = offX
        vpCacheOffY = offY
    }

    /** [recycle] only when every frame was drawn on a software canvas (see [release]). */
    private fun invalidateViewportCache(recycle: Boolean = false) {
        if (recycle) {
            viewportWallpaperBitmap?.recycle()
            viewportCutoutBitmap?.recycle()
        }
        viewportWallpaperBitmap = null
        viewportCutoutBitmap = null
        vpCutoutOffscreen = false
        vpCacheW = 0
        vpCacheH = 0
        vpCacheVersion = -1L
        vpCacheScale = Float.NaN
        vpCacheOffX = Float.NaN
        vpCacheOffY = Float.NaN
    }

    private fun getOrRequestCloudBitmap(tone: CloudTone, isDaylight: Boolean): Bitmap? {
        val idx = tone.ordinal * 2 + if (isDaylight) 1 else 0
        cloudBitmapRefs[idx]?.let { if (!it.isRecycled) return it }
        val fetched = AtmosphericCache.getOrRequestCloudBitmap(tone, isDaylight)
        cloudBitmapRefs[idx] = fetched
        return fetched
    }

    private fun getOrRequestFogBitmap(variant: Int, isDaylight: Boolean): Bitmap? {
        val idx = (variant and 1) * 2 + if (isDaylight) 1 else 0
        fogBitmapRefs[idx]?.let { if (!it.isRecycled) return it }
        val fetched = AtmosphericCache.getOrRequestFogBitmap(variant, isDaylight)
        fogBitmapRefs[idx] = fetched
        return fetched
    }

    private fun resolveProfile(
        effectType: WeatherEffectType,
        isDaylight: Boolean,
        intensity: Float,
        windSpeedKmh: Float
    ): EffectRenderProfile {
        val cached = cachedProfile
        if (cached != null &&
            cachedProfileEffect == effectType &&
            cachedProfileDaylight == isDaylight &&
            cachedProfileIntensity == intensity &&
            cachedProfileWind == windSpeedKmh
        ) {
            return cached
        }
        val fresh = profileFor(effectType, isDaylight, intensity, windSpeedKmh)
        cachedProfile = fresh
        cachedProfileEffect = effectType
        cachedProfileDaylight = isDaylight
        cachedProfileIntensity = intensity
        cachedProfileWind = windSpeedKmh
        return fresh
    }

    private fun ensureParticleBitmaps() {
        if (rainNeedleDayBitmap == null || rainNeedleDayBitmap?.isRecycled == true) {
            rainNeedleDayBitmap = bakeRainNeedleBitmap(isDaylight = true)
        }
        if (rainNeedleNightBitmap == null || rainNeedleNightBitmap?.isRecycled == true) {
            rainNeedleNightBitmap = bakeRainNeedleBitmap(isDaylight = false)
        }

        if (snowFlakeDayBitmap == null || snowFlakeDayBitmap?.isRecycled == true) {
            snowFlakeDayBitmap = bakeSnowFlakeBitmap(isDaylight = true)
        }
        if (snowFlakeNightBitmap == null || snowFlakeNightBitmap?.isRecycled == true) {
            snowFlakeNightBitmap = bakeSnowFlakeBitmap(isDaylight = false)
        }

        if (starPinpointBitmap == null || starPinpointBitmap?.isRecycled == true) {
            val size = 24
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val r = size * 0.5f
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    r, r, r,
                    intArrayOf(
                        Color.argb(255, 255, 255, 255),
                        Color.argb(175, 235, 244, 255),
                        Color.argb(38, 195, 220, 255),
                        Color.argb(0, 195, 220, 255)
                    ),
                    floatArrayOf(0f, 0.24f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            c.drawCircle(r, r, r, p)
            starPinpointBitmap = bmp
        }

        if (moonDiscBitmap == null || moonDiscBitmap?.isRecycled == true) {
            moonDiscBitmap = bakeMoonBitmap()
        }
        if (sunRayBitmap == null || sunRayBitmap?.isRecycled == true) {
            sunRayBitmap = bakeSunRayBitmap(warmAlpha = 52)
        }
    }

    private fun ensureCachedShaders(width: Int, height: Int) {
        if (shaderCacheW == width && shaderCacheH == height) return
        shaderCacheW = width
        shaderCacheH = height

        val minDim = minOf(width, height).toFloat()
        val maxDim = hypot(width.toFloat(), height.toFloat())

        dayBackdropShader = LinearGradient(
            0f, 0f, 0f, height.toFloat(),
            Color.rgb(36, 74, 132),
            Color.rgb(88, 128, 184),
            Shader.TileMode.CLAMP
        )
        nightBackdropShader = LinearGradient(
            0f, 0f, 0f, height.toFloat(),
            Color.rgb(10, 20, 41),
            Color.rgb(24, 34, 62),
            Shader.TileMode.CLAMP
        )

        val sunX = width * 0.08f
        val sunY = height * 0.03f
        val glowR = minDim * 0.62f
        sunGlowShader = RadialGradient(
            sunX, sunY, glowR,
            intArrayOf(
                Color.argb(255, 255, 255, 255),
                Color.argb(245, 255, 252, 235),
                Color.argb(198, 255, 240, 185),
                Color.argb(96, 255, 215, 120),
                Color.argb(30, 255, 190, 80),
                Color.argb(0, 255, 190, 80)
            ),
            floatArrayOf(0f, 0.11f, 0.22f, 0.38f, 0.56f, 0.78f),
            Shader.TileMode.CLAMP
        )

        val flareX = sunX + width * 0.14f
        val flareY = sunY + height * 0.085f
        lensFlareShader = RadialGradient(
            flareX, flareY, 22f * density,
            intArrayOf(
                Color.argb(56, 255, 235, 185),
                Color.argb(28, 150, 215, 255),
                Color.argb(0, 150, 215, 255)
            ),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )

        val moonX = 46f * density
        val moonY = 54f * density
        moonGlowOuterShader = RadialGradient(
            moonX, moonY, 145f * density,
            intArrayOf(
                Color.argb(92, 224, 236, 255),
                Color.argb(38, 180, 204, 240),
                Color.argb(12, 130, 162, 214),
                Color.argb(0, 130, 162, 214)
            ),
            floatArrayOf(0f, 0.34f, 0.64f, 0.92f),
            Shader.TileMode.CLAMP
        )

        lightningFlashShader = RadialGradient(
            width * 0.50f,
            height * 0.16f,
            maxDim * 1.25f,
            intArrayOf(
                Color.argb(215, 238, 246, 255),
                Color.argb(135, 215, 232, 255),
                Color.argb(62, 195, 220, 255)
            ),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )

        fogHazeDayShader = LinearGradient(
            0f, 0f, 0f, height.toFloat(),
            intArrayOf(
                Color.argb(58, 226, 234, 244),
                Color.argb(38, 218, 228, 240),
                Color.argb(54, 222, 231, 242),
                Color.argb(24, 220, 228, 238)
            ),
            floatArrayOf(0f, 0.34f, 0.68f, 1f),
            Shader.TileMode.CLAMP
        )
        fogHazeNightShader = LinearGradient(
            0f, 0f, 0f, height.toFloat(),
            intArrayOf(
                Color.argb(74, 22, 34, 62),
                Color.argb(46, 26, 40, 70),
                Color.argb(56, 24, 38, 66),
                Color.argb(24, 18, 28, 52)
            ),
            floatArrayOf(0f, 0.34f, 0.68f, 1f),
            Shader.TileMode.CLAMP
        )
        nightSkyAmbienceShader = LinearGradient(
            0f, 0f, 0f, height.toFloat(),
            intArrayOf(
                Color.argb(54, 12, 22, 48),
                Color.argb(22, 16, 28, 58),
                Color.argb(0, 16, 28, 58)
            ),
            floatArrayOf(0f, 0.42f, NIGHT_AMBIENCE_END),
            Shader.TileMode.CLAMP
        )
    }

    private fun bakeRainNeedleBitmap(isDaylight: Boolean): Bitmap {
        val w = 16
        val h = 128
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = w * 0.5f

        val tailR = if (isDaylight) 210 else 150
        val tailG = if (isDaylight) 230 else 182
        val tailB = if (isDaylight) 252 else 232
        val tipR = if (isDaylight) 252 else 210
        val tipG = if (isDaylight) 254 else 228
        val tipB = 255

        val auraPath = android.graphics.Path().apply {
            moveTo(cx - 0.5f, 4f)
            lineTo(cx + 0.5f, 4f)
            lineTo(cx + 3.4f, h - 10f)
            lineTo(cx, h - 2f)
            lineTo(cx - 3.4f, h - 10f)
            close()
        }
        val auraPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                intArrayOf(
                    Color.argb(0, tailR, tailG, tailB),
                    Color.argb(if (isDaylight) 46 else 38, tailR, tailG, tailB),
                    Color.argb(if (isDaylight) 92 else 74, tipR, tipG, tipB),
                    Color.argb(0, tipR, tipG, tipB)
                ),
                floatArrayOf(0f, 0.45f, 0.88f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        c.drawPath(auraPath, auraPaint)

        val corePath = android.graphics.Path().apply {
            moveTo(cx - 0.25f, 8f)
            lineTo(cx + 0.25f, 8f)
            lineTo(cx + 1.55f, h - 11f)
            lineTo(cx, h - 4f)
            lineTo(cx - 1.55f, h - 11f)
            close()
        }
        val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                intArrayOf(
                    Color.argb(0, tailR, tailG, tailB),
                    Color.argb(if (isDaylight) 125 else 102, tailR, tailG, tailB),
                    Color.argb(if (isDaylight) 235 else 198, tipR, tipG, tipB),
                    Color.argb(0, tipR, tipG, tipB)
                ),
                floatArrayOf(0.05f, 0.52f, 0.90f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        c.drawPath(corePath, corePaint)

        val tipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(if (isDaylight) 245 else 212, tipR, tipG, tipB)
        }
        c.drawCircle(cx, h - 10.5f, 1.65f, tipPaint)
        return bmp
    }

    private fun bakeSnowFlakeBitmap(isDaylight: Boolean): Bitmap {
        val size = 48
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val r = size * 0.5f
        val coreR = if (isDaylight) 255 else 222
        val coreG = if (isDaylight) 255 else 235
        val coreB = 255
        val haloR = if (isDaylight) 225 else 168
        val haloG = if (isDaylight) 238 else 198
        val haloB = if (isDaylight) 255 else 245
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                r, r, r,
                intArrayOf(
                    Color.argb(if (isDaylight) 255 else 235, coreR, coreG, coreB),
                    Color.argb(if (isDaylight) 225 else 195, coreR, coreG, coreB),
                    Color.argb(if (isDaylight) 90 else 75, haloR, haloG, haloB),
                    Color.argb(0, haloR, haloG, haloB)
                ),
                floatArrayOf(0f, 0.36f, 0.70f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        c.drawCircle(r, r, r, p)
        return bmp
    }

    private fun bakeMoonBitmap(): Bitmap {
        val size = 128
        val pixels = IntArray(size * size)
        val half = size * 0.5f
        val discRadius = size * 0.40f

        for (y in 0 until size) {
            val dy = (y - half) / discRadius
            for (x in 0 until size) {
                val dx = (x - half) / discRadius
                val r = sqrt(dx * dx + dy * dy)
                if (r > 1.18f) continue

                // Feathered atmospheric outer halo blending smoothly into night sky
                val discEdge = 1f - CloudBitmapBaker.smoothstep(0.84f, 1.04f, r)
                val aura = (1f - CloudBitmapBaker.smoothstep(0.75f, 1.18f, r)) * 0.24f
                val alpha = max(discEdge, aura).coerceIn(0f, 1f)
                if (alpha <= 0.002f) continue

                // Subtle 3D spherical lighting toward top-left + gentle lunar maria surface texture
                val nx = (x / size.toFloat())
                val ny = (y / size.toFloat())
                val maria = CloudBitmapBaker.fbm2d(nx * 4.2f + 1.1f, ny * 4.2f + 2.7f, seed = 89, octaves = 3)
                val fineSurface = CloudBitmapBaker.fbm2d(nx * 9.5f, ny * 9.5f, seed = 137, octaves = 2)
                val textureFactor = 0.78f + 0.16f * maria + 0.06f * fineSurface

                val directionalLight = ((-dx * 0.56f - dy * 0.46f) + 0.62f).coerceIn(0.24f, 1.0f)
                val limbDarkening = (1f - r * r * 0.22f).coerceIn(0.68f, 1f)
                val lum = (directionalLight * textureFactor * limbDarkening).coerceIn(0.20f, 1.0f)

                val red = (148 + (246 - 148) * lum).roundToInt().coerceIn(0, 255)
                val green = (168 + (250 - 168) * lum).roundToInt().coerceIn(0, 255)
                val blue = (204 + (255 - 204) * lum).roundToInt().coerceIn(0, 255)
                val a = (alpha * 240f).roundToInt().coerceIn(0, 255)
                pixels[y * size + x] = Color.argb(a, red, green, blue)
            }
        }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
    }

    private fun bakeSunRayBitmap(warmAlpha: Int): Bitmap {
        val size = 256
        val r = size * 0.5f
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val sweepPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = android.graphics.SweepGradient(
                r, r,
                intArrayOf(
                    Color.argb(0, 255, 248, 220),
                    Color.argb(warmAlpha, 255, 248, 220),
                    Color.argb(0, 255, 248, 220),
                    Color.argb((warmAlpha * 0.75f).roundToInt(), 255, 235, 175),
                    Color.argb(0, 255, 235, 175),
                    Color.argb(warmAlpha, 255, 250, 230),
                    Color.argb(0, 255, 250, 230),
                    Color.argb(0, 255, 250, 230)
                ),
                floatArrayOf(0.00f, 0.05f, 0.11f, 0.18f, 0.25f, 0.34f, 0.44f, 1.0f)
            )
        }
        c.drawCircle(r, r, r, sweepPaint)

        val fadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            shader = RadialGradient(
                r, r, r,
                intArrayOf(
                    Color.argb(255, 255, 255, 255),
                    Color.argb(180, 255, 255, 255),
                    Color.argb(0, 255, 255, 255)
                ),
                floatArrayOf(0f, 0.35f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        c.drawCircle(r, r, r, fadePaint)
        return bmp
    }

    private fun fillWallpaperTransformMatrix(
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int,
        userScale: Float,
        offsetXNorm: Float,
        offsetYNorm: Float,
        outMatrix: Matrix
    ) {
        val (scale, dx, dy) = computeTransformParams(
            srcW = srcW,
            srcH = srcH,
            dstW = dstW,
            dstH = dstH,
            userScale = userScale,
            offsetXNorm = offsetXNorm,
            offsetYNorm = offsetYNorm
        )
        outMatrix.reset()
        outMatrix.setScale(scale, scale)
        outMatrix.postTranslate(dx, dy)
    }

    /**
     * @param recycleBitmaps false when frames were drawn on a hardware canvas that may still be
     * rendering asynchronously on the RenderThread: recycling then would free pixels the
     * RenderThread is about to read (native crash). Dropping the references lets GC free them once
     * HWUI is done with them. Every live path (wallpaper surface, Compose preview, encoder) draws
     * on a hardware canvas, so only a renderer that drew solely on software canvases may pass true.
     */
    fun release(recycleBitmaps: Boolean = false) {
        cloudBitmapRefs.fill(null)
        fogBitmapRefs.fill(null)
        invalidateViewportCache(recycle = recycleBitmaps)

        fun Bitmap?.drop() {
            if (recycleBitmaps) this?.recycle()
        }

        rawWallpaperBitmap.drop()
        rawWallpaperBitmap = null
        rawSubjectCutoutBitmap.drop()
        rawSubjectCutoutBitmap = null
        rawCutoutOffsetX = 0
        rawCutoutOffsetY = 0
        hasSubjectCutout = false
        cachedWallpaperVersion = -1L

        rainNeedleDayBitmap.drop()
        rainNeedleDayBitmap = null
        rainNeedleNightBitmap.drop()
        rainNeedleNightBitmap = null
        snowFlakeDayBitmap.drop()
        snowFlakeDayBitmap = null
        snowFlakeNightBitmap.drop()
        snowFlakeNightBitmap = null
        starPinpointBitmap.drop()
        starPinpointBitmap = null
        moonDiscBitmap.drop()
        moonDiscBitmap = null
        sunRayBitmap.drop()
        sunRayBitmap = null
        shaderCacheW = 0
        shaderCacheH = 0
    }

    internal companion object {
        const val FADE_START_DELAY_SECONDS = 0.50f
        const val FADE_IN_SECONDS = 0.35f
        const val FADE_OUT_SECONDS = 0.80f
        private const val NIGHT_AMBIENCE_END = 0.85f

        /** Light navy-black veil over the user's wallpaper at night (alpha 41/255 ≈ 16%). */
        val NIGHT_DIM_COLOR: Int = Color.argb(41, 6, 10, 24)
        const val MIN_WALLPAPER_SCALE = 1f
        const val MAX_WALLPAPER_SCALE = 3.5f

        data class WallpaperTransformParams(
            val totalScale: Float,
            val translateX: Float,
            val translateY: Float
        )

        fun clampNormalizedOffsets(
            srcW: Int,
            srcH: Int,
            dstW: Int,
            dstH: Int,
            userScale: Float,
            offsetXNorm: Float,
            offsetYNorm: Float
        ): Pair<Float, Float> {
            val safeSrcW = srcW.coerceAtLeast(1).toFloat()
            val safeSrcH = srcH.coerceAtLeast(1).toFloat()
            val safeDstW = dstW.coerceAtLeast(1).toFloat()
            val safeDstH = dstH.coerceAtLeast(1).toFloat()

            val baseCoverScale = max(safeDstW / safeSrcW, safeDstH / safeSrcH)
            val clampedScale = userScale.coerceIn(MIN_WALLPAPER_SCALE, MAX_WALLPAPER_SCALE)
            val totalScale = baseCoverScale * clampedScale

            val maxPanXNorm = max(0f, (safeSrcW * totalScale - safeDstW) * 0.5f) / safeDstW
            val maxPanYNorm = max(0f, (safeSrcH * totalScale - safeDstH) * 0.5f) / safeDstH

            return offsetXNorm.coerceIn(-maxPanXNorm, maxPanXNorm) to
                offsetYNorm.coerceIn(-maxPanYNorm, maxPanYNorm)
        }

        fun computeTransformParams(
            srcW: Int,
            srcH: Int,
            dstW: Int,
            dstH: Int,
            userScale: Float,
            offsetXNorm: Float,
            offsetYNorm: Float
        ): WallpaperTransformParams {
            val safeSrcW = srcW.coerceAtLeast(1).toFloat()
            val safeSrcH = srcH.coerceAtLeast(1).toFloat()
            val safeDstW = dstW.coerceAtLeast(1).toFloat()
            val safeDstH = dstH.coerceAtLeast(1).toFloat()

            val baseCoverScale = max(safeDstW / safeSrcW, safeDstH / safeSrcH)
            val clampedScale = userScale.coerceIn(MIN_WALLPAPER_SCALE, MAX_WALLPAPER_SCALE)
            val totalScale = baseCoverScale * clampedScale

            val scaledW = safeSrcW * totalScale
            val scaledH = safeSrcH * totalScale
            val maxPanX = max(0f, (scaledW - safeDstW) * 0.5f)
            val maxPanY = max(0f, (scaledH - safeDstH) * 0.5f)

            val clampedX = (offsetXNorm * safeDstW).coerceIn(-maxPanX, maxPanX)
            val clampedY = (offsetYNorm * safeDstH).coerceIn(-maxPanY, maxPanY)

            return WallpaperTransformParams(
                totalScale = totalScale,
                translateX = (safeDstW - scaledW) * 0.5f + clampedX,
                translateY = (safeDstH - scaledH) * 0.5f + clampedY
            )
        }

        private data class StarSpec(
            val xFrac: Float,
            val yFrac: Float,
            val sizeDp: Float,
            val periodSec: Float,
            val phase: Float,
            val magnitude: Float
        )

        private data class RainDropSpec(
            val xFrac: Float,
            val phase: Float,
            val durationSec: Float,
            val widthDp: Float,
            val lengthDp: Float,
            val baseAlpha: Float
        )

        private data class SnowFlakeSpec(
            val xFrac: Float,
            val phase: Float,
            val durationSec: Float,
            val sizeDp: Float,
            val driftDp: Float,
            val opacity: Float
        )

        private val STARS: List<StarSpec> = List(34) { idx ->
            val r1 = pseudoRand(idx, 11)
            val r2 = pseudoRand(idx, 23)
            val r3 = pseudoRand(idx, 37)
            val r4 = pseudoRand(idx, 53)
            StarSpec(
                xFrac = 0.06f + r1 * 0.89f,
                yFrac = 0.03f + r2 * 0.52f,
                sizeDp = 0.85f + r3 * 0.65f,
                periodSec = 3.0f + r4 * 3.2f,
                phase = r1 * 6.283f,
                magnitude = if (idx < 6) 0.90f + r3 * 0.10f else 0.44f + r4 * 0.42f
            )
        }

        private val RAIN_DROPS: List<RainDropSpec> = List(145) { idx ->
            val isForeground = idx % 3 == 0
            val r1 = pseudoRand(idx, 101)
            val r2 = pseudoRand(idx, 131)
            val r3 = pseudoRand(idx, 157)
            val r4 = pseudoRand(idx, 181)
            RainDropSpec(
                xFrac = r1,
                phase = r2,
                durationSec = if (isForeground) 1.08f + r3 * 0.36f else 1.48f + r3 * 0.48f,
                widthDp = if (isForeground) 2.9f + r3 * 0.8f else 1.8f + r3 * 0.5f,
                lengthDp = if (isForeground) 62f + r4 * 26f else 38f + r4 * 18f,
                baseAlpha = if (isForeground) 0.88f else 0.44f
            )
        }

        private val SNOW_FLAKES: List<SnowFlakeSpec> = List(92) { idx ->
            val isNear = idx % 3 == 0
            val r1 = pseudoRand(idx, 211)
            val r2 = pseudoRand(idx, 241)
            val r3 = pseudoRand(idx, 271)
            val r4 = pseudoRand(idx, 307)
            SnowFlakeSpec(
                xFrac = -0.04f + r1 * 1.08f,
                phase = r2,
                durationSec = if (isNear) 6.5f + r3 * 3.8f else 10.5f + r3 * 7.5f,
                sizeDp = if (isNear) 9.5f + r4 * 6.5f else 4.5f + r4 * 4.0f,
                driftDp = -36f + r4 * 72f,
                opacity = if (isNear) 0.90f else 0.50f + r3 * 0.38f
            )
        }

        private fun pseudoRand(index: Int, salt: Int): Float {
            var h = index * 374761393 + salt * 668265263
            h = (h xor (h ushr 13)) * 1274126177
            h = h xor (h ushr 16)
            return (h and 0xFFFF) / 65535f
        }

        /**
         * Evaluates CSS cubic-bezier(0.22, 1.0, 0.36, 1.0) progress for normalized time [t].
         */
        internal fun cubicBezierEaseOut(t: Float): Float {
            val xTarget = t.coerceIn(0f, 1f)
            var lo = 0f
            var hi = 1f
            var s = xTarget
            for (i in 0 until 8) {
                val inv = 1f - s
                val x = 3f * inv * inv * s * 0.22f + 3f * inv * s * s * 0.36f + s * s * s
                if (x < xTarget) lo = s else hi = s
                s = (lo + hi) * 0.5f
            }
            val inv = 1f - s
            return (3f * inv * inv * s * 1.0f + 3f * inv * s * s * 1.0f + s * s * s).coerceIn(0f, 1f)
        }

        fun computeEffectAlpha(elapsedSeconds: Float, durationSeconds: Float): Float {
            if (elapsedSeconds < FADE_START_DELAY_SECONDS) return 0f
            val activeElapsed = elapsedSeconds - FADE_START_DELAY_SECONDS
            if (activeElapsed >= durationSeconds + FADE_OUT_SECONDS) return 0f
            if (activeElapsed > durationSeconds) {
                val outT = ((activeElapsed - durationSeconds) / FADE_OUT_SECONDS).coerceIn(0f, 1f)
                return (1f - cubicBezierEaseOut(outT)).coerceIn(0f, 1f)
            }
            if (activeElapsed < FADE_IN_SECONDS) {
                val inT = (activeElapsed / FADE_IN_SECONDS).coerceIn(0f, 1f)
                return 1f - (1f - inT) * (1f - inT)
            }
            return 1f
        }

        internal fun profileFor(
            effectType: WeatherEffectType,
            isDaylight: Boolean,
            intensity: Float,
            windSpeedKmh: Float
        ): EffectRenderProfile {
            val safeIntensity = intensity.coerceIn(0f, 1f)
            val windBoost = (windSpeedKmh / 45f).coerceIn(0f, 1f) * 4.5f
            val slant = 11f + windBoost

            return when (effectType) {
                WeatherEffectType.CLEAR_DAY -> EffectRenderProfile(
                    showSun = true,
                    sunStrength = 0.65f + 0.35f * safeIntensity,
                    includeLensHalos = true
                )
                WeatherEffectType.CLEAR_NIGHT -> EffectRenderProfile(
                    showMoonAndStars = true,
                    moonStarsStrength = 0.65f + 0.35f * safeIntensity,
                    moonDiscAlphaScale = 0.80f
                )
                WeatherEffectType.PARTLY_CLOUDY -> EffectRenderProfile(
                    showSun = isDaylight,
                    sunStrength = if (isDaylight) 0.56f + 0.28f * safeIntensity else 0f,
                    includeLensHalos = false,
                    showMoonAndStars = !isDaylight,
                    moonStarsStrength = if (!isDaylight) 0.42f + 0.22f * safeIntensity else 0f,
                    moonDiscAlphaScale = 0.54f,
                    cloudLayers = listOf(
                        CloudLayerSpec(CloudTone.LIGHT, driftIndex = 2, topFraction = -0.02f, opacity = 0.42f, flipHorizontal = true, heightFraction = 0.21f),
                        CloudLayerSpec(CloudTone.LIGHT, driftIndex = 1, topFraction = 0.00f, opacity = 0.78f, flipHorizontal = false, heightFraction = 0.24f)
                    ),
                    cloudDriftScale = 0.25f,
                    parallaxScale = 0.28f
                )
                WeatherEffectType.CLOUDY -> EffectRenderProfile(
                    cloudLayers = listOf(
                        CloudLayerSpec(CloudTone.HEAVY, driftIndex = 1, topFraction = -0.03f, opacity = 0.90f, flipHorizontal = false, heightFraction = 0.38f),
                        CloudLayerSpec(CloudTone.MEDIUM, driftIndex = 2, topFraction = 0.00f, opacity = 0.80f, flipHorizontal = true, heightFraction = 0.36f),
                        CloudLayerSpec(CloudTone.LIGHT, driftIndex = 3, topFraction = -0.05f, opacity = 0.68f, flipHorizontal = false, heightFraction = 0.30f)
                    )
                )
                WeatherEffectType.FOG -> EffectRenderProfile(
                    cloudLayers = emptyList(),
                    fogBandCount = (3 + safeIntensity.roundToInt()).coerceIn(3, 4)
                )
                WeatherEffectType.DRIZZLE -> EffectRenderProfile(
                    cloudLayers = listOf(
                        CloudLayerSpec(CloudTone.MEDIUM, driftIndex = 1, topFraction = -0.03f, opacity = 0.84f, flipHorizontal = false, heightFraction = 0.34f),
                        CloudLayerSpec(CloudTone.LIGHT, driftIndex = 2, topFraction = -0.04f, opacity = 0.62f, flipHorizontal = true, heightFraction = 0.30f)
                    ),
                    rainCount = (22 + 24 * safeIntensity).roundToInt().coerceIn(16, 48),
                    rainSpeedScale = 0.78f,
                    rainAlphaScale = 0.72f,
                    rainSlantDeg = slant * 0.85f
                )
                WeatherEffectType.RAIN -> EffectRenderProfile(
                    cloudLayers = listOf(
                        CloudLayerSpec(CloudTone.HEAVY, driftIndex = 1, topFraction = -0.03f, opacity = 0.88f, flipHorizontal = false, heightFraction = 0.36f),
                        CloudLayerSpec(CloudTone.MEDIUM, driftIndex = 2, topFraction = -0.02f, opacity = 0.74f, flipHorizontal = true, heightFraction = 0.34f)
                    ),
                    rainCount = (54 + 42 * safeIntensity).roundToInt().coerceIn(40, 100),
                    rainSpeedScale = 1.0f,
                    rainAlphaScale = 0.94f,
                    rainSlantDeg = slant
                )
                WeatherEffectType.HEAVY_RAIN -> EffectRenderProfile(
                    cloudLayers = listOf(
                        CloudLayerSpec(CloudTone.STORM, driftIndex = 1, topFraction = -0.03f, opacity = 0.82f, flipHorizontal = false, heightFraction = 0.38f),
                        CloudLayerSpec(CloudTone.HEAVY, driftIndex = 2, topFraction = -0.04f, opacity = 0.86f, flipHorizontal = true, heightFraction = 0.35f)
                    ),
                    rainCount = (92 + 50 * safeIntensity).roundToInt().coerceIn(72, 145),
                    rainSpeedScale = 1.24f,
                    rainAlphaScale = 1.0f,
                    rainSlantDeg = slant + 1.5f
                )
                WeatherEffectType.THUNDERSTORM -> EffectRenderProfile(
                    cloudLayers = listOf(
                        CloudLayerSpec(CloudTone.STORM, driftIndex = 1, topFraction = -0.02f, opacity = 0.94f, flipHorizontal = false, heightFraction = 0.40f),
                        CloudLayerSpec(CloudTone.HEAVY, driftIndex = 2, topFraction = -0.04f, opacity = 0.76f, flipHorizontal = true, heightFraction = 0.36f)
                    ),
                    rainCount = (88 + 52 * safeIntensity).roundToInt().coerceIn(70, 145),
                    rainSpeedScale = 1.22f,
                    rainAlphaScale = 1.0f,
                    rainSlantDeg = slant + 2.0f,
                    showLightning = true
                )
                WeatherEffectType.SNOW -> EffectRenderProfile(
                    cloudLayers = listOf(
                        CloudLayerSpec(CloudTone.MEDIUM, driftIndex = 1, topFraction = -0.03f, opacity = 0.80f, flipHorizontal = false, heightFraction = 0.34f),
                        CloudLayerSpec(CloudTone.LIGHT, driftIndex = 2, topFraction = -0.04f, opacity = 0.68f, flipHorizontal = true, heightFraction = 0.30f)
                    ),
                    snowCount = (54 + 38 * safeIntensity).roundToInt().coerceIn(45, 92)
                )
            }
        }
    }
}

/**
 * Process-wide cache for CPU-baked cloud & fog bitmaps so Studio preview and
 * SkyLayerWallpaperService share baked textures instead of running FBM noise baking twice.
 */
private object AtmosphericCache {
    private val lock = Any()
    private val bakeExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "SkyLayerAtmoBaker").apply { isDaemon = true }
    }
    private val cloudBitmaps = HashMap<Pair<CloudTone, Boolean>, Bitmap>(8)
    private val fogBitmaps = HashMap<Pair<Int, Boolean>, Bitmap>(4)
    private val pendingCloudBakes = HashSet<Pair<CloudTone, Boolean>>()
    private val pendingFogBakes = HashSet<Pair<Int, Boolean>>()

    /** Failed bakes (e.g. out of memory) are not retried on every frame, only after a pause. */
    private const val RETRY_AFTER_FAILURE_MS = 30_000L
    private val failedAtMs = HashMap<Any, Long>()

    fun getOrRequestCloudBitmap(tone: CloudTone, isDaylight: Boolean): Bitmap? =
        getOrRequest(tone to isDaylight, cloudBitmaps, pendingCloudBakes) {
            CloudBitmapBaker.bakeCloudBitmap(tone, isDaylight)
        }

    fun getOrRequestFogBitmap(variant: Int, isDaylight: Boolean): Bitmap? {
        val seed = if (variant == 0) 211 else 337
        return getOrRequest(variant to isDaylight, fogBitmaps, pendingFogBakes) {
            CloudBitmapBaker.bakeFogBitmap(isDaylight, seed = seed)
        }
    }

    private fun <K : Any> getOrRequest(
        key: K,
        cache: HashMap<K, Bitmap>,
        pending: HashSet<K>,
        bake: () -> Bitmap
    ): Bitmap? {
        synchronized(lock) {
            val existing = cache[key]
            if (existing != null && !existing.isRecycled) return existing
            val failedAt = failedAtMs[key]
            if (failedAt != null && SystemClock.elapsedRealtime() - failedAt < RETRY_AFTER_FAILURE_MS) return null
            if (!pending.add(key)) return null
        }
        bakeExecutor.execute {
            // An exception escaping this task would kill the whole process
            var baked: Bitmap? = null
            try {
                baked = bake()
            } catch (t: Throwable) {
                Log.w("SkyLayerAtmo", "atmosphere bake failed for $key", t)
            } finally {
                val result = baked
                synchronized(lock) {
                    pending.remove(key)
                    if (result != null) {
                        // The old bitmap may still be in use by a hardware canvas: drop, never recycle
                        cache[key] = result
                        failedAtMs.remove(key)
                    } else {
                        failedAtMs[key] = SystemClock.elapsedRealtime()
                    }
                }
            }
        }
        return null
    }
}
