package com.savsir.skylayer.engine.canvas

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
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
import com.savsir.skylayer.domain.model.DaylightPhase
import com.savsir.skylayer.domain.model.EffectLevels
import com.savsir.skylayer.domain.model.MoonPhase
import com.savsir.skylayer.domain.model.SkyLayerSnapshot
import com.savsir.skylayer.domain.model.SkyPalette
import com.savsir.skylayer.domain.model.SunPosition
import com.savsir.skylayer.domain.model.WeatherEffectType
import com.savsir.skylayer.domain.model.WeatherLevels
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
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
    /** Occasional meteors; only for a clear night sky. */
    val showShootingStars: Boolean = false,
    val moonStarsStrength: Float = 0f,
    val moonDiscAlphaScale: Float = 1.0f,
    val cloudLayers: List<CloudLayerSpec> = emptyList(),
    val cloudDriftScale: Float = 1f,
    val parallaxScale: Float = 1f,
    val rainCount: Int = 0,
    val rainSpeedScale: Float = 1f,
    val rainAlphaScale: Float = 1f,
    val rainSlantDeg: Float = 3f,
    /** Water drops sitting on (and now and then running down) the screen glass during rain. */
    val glassDropCount: Int = 0,
    /** Snowflakes landing on the glass and melting into small beads. */
    val glassFlakeCount: Int = 0,
    /** Drops left after rain: they only dry up, none run down the glass. */
    val glassDropsDrying: Boolean = false,
    val snowCount: Int = 0,
    /** Ice pellets falling fast and bouncing off the ground. */
    val hailCount: Int = 0,
    /** How far wind carries snow sideways over one fall, as a fraction of the screen width. */
    val snowWindFrac: Float = 0f,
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
    /** True only for frames baked into a video clip; enables the full particle budget. */
    private val offlineBake: Boolean = false,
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
    private var cachedProfileLevels: EffectLevels? = null
    private val cloudBitmapRefs = arrayOfNulls<Bitmap>(CloudTone.entries.size * 2)
    private val fogBitmapRefs = arrayOfNulls<Bitmap>(4)
    private val startTimeNs: Long = clockNs()
    private var lastFrameNs: Long = startTimeNs
    private var animationTimeSeconds: Float = 0f

    private var viewportWidth: Int = 0
    private var viewportHeight: Int = 0
    private val density: Float = context.resources.displayMetrics.density.coerceAtLeast(1f)

    // Cached source-resolution wallpaper & tightly-cropped subject cutout
    private var cachedWallpaperVersion: Long = -1L
    private var failedWallpaperVersion: Long = Long.MIN_VALUE
    private var failedWallpaperRetries: Int = 0
    private var failedWallpaperRetryAtNs: Long = 0L
    private var cutoutEvaluatedForCurrentWallpaper: Boolean = false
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
    /** The sky [viewportWallpaperBitmap] holds; null when it holds the photo. */
    private var vpSkyPalette: SkyPalette? = null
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
    private var rainSplashDayBitmap: Bitmap? = null
    private var rainSplashNightBitmap: Bitmap? = null
    /** Irregular bead shapes, see [bakeGlassDropBitmap]. */
    private val glassDropBitmaps = arrayOfNulls<Bitmap>(GLASS_DROP_SHAPES)
    /** Outline of each bead shape in its texture's coordinates, for the lens inside it. */
    private val glassDropOutlines = arrayOfNulls<Path>(GLASS_DROP_SHAPES)
    /** Soft snow clumps that stick to the glass before they melt, in a few shapes. */
    private val glassFlakeBitmaps = arrayOfNulls<Bitmap>(GLASS_FLAKE_SHAPES)
    /**
     * The lens in each bead: the viewport wallpaper through a [BitmapShader], shrunk and turned
     * upside down like the image a real drop focuses. [lensSource] is the bitmap it reads.
     */
    private val lensPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var lensShader: BitmapShader? = null
    private var lensSource: Bitmap? = null
    private val lensCanvasMatrix = Matrix()
    private val lensLocalMatrix = Matrix()
    private val drawMatrixInverse = Matrix()
    /**
     * What the beads show when the effect has clouds: the lit viewport wallpaper, the night tint
     * and the clouds, at [LENS_SCENE_SCALE] (a drop shrinks it anyway). Three buffers, so the one
     * redrawn is never one of the last two frames HWUI may still read; [lensScene] is the current
     * one (null = the lens reads the plain viewport wallpaper).
     */
    private val lensSceneBitmaps = arrayOfNulls<Bitmap>(3)
    private val lensSceneShaders = arrayOfNulls<BitmapShader>(3)
    private var lensSceneIndex: Int = 0
    private var lensScene: Bitmap? = null
    private var lensSceneViewport: Bitmap? = null
    private var lensSceneTime: Float = Float.NaN
    private var lensSceneFlash: Float = 0f
    private var lensSceneWeatherLightStep: Int = -1
    private var lensSceneLightPhase: DaylightPhase? = null
    private var lensSceneIsDaylight: Boolean = false
    private var lensSceneCloudAlpha: Float = Float.NaN
    private var lensSceneEffectType: WeatherEffectType? = null
    private val lensSceneCanvas = Canvas()
    /** Light phase of the frame, so the lens gets the same light as the scene around it. */
    private var frameLightPhase: DaylightPhase = DaylightPhase.DAY
    private var snowFlakeDayBitmap: Bitmap? = null
    private var snowFlakeNightBitmap: Bitmap? = null
    private var snowBokehDayBitmap: Bitmap? = null
    private var snowBokehNightBitmap: Bitmap? = null
    /** Indexed by [StarSpec.tint]: cool blue-white, neutral white, warm yellow. */
    private val starBitmaps = arrayOfNulls<Bitmap>(STAR_TINTS)
    private var moonDiscBitmap: Bitmap? = null
    /** Effect whose weather light ([WeatherLight]) the frame's wallpaper and subject get. */
    private var frameWeatherLight: WeatherEffectType = WeatherEffectType.CLEAR_DAY
    private val weatherBlitPaint = Paint()
    private val weatherBitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    /**
     * How much of the weather light the frame gets, in [WEATHER_LIGHT_STEPS] steps: it follows
     * the effect's fade, so the plain wallpaper between cycles keeps its own colors. Steps keep
     * the number of filters made during a fade small.
     */
    private var frameWeatherLightStep: Int = 0
    /**
     * The same fade as a 0..1 strength, for everything else laid over the wallpaper during the
     * effect (light-phase veil, dust, frost): between cycles the wallpaper is left as it is.
     */
    private val frameOverlayStrength: Float
        get() = frameWeatherLightStep / WEATHER_LIGHT_STEPS.toFloat()
    private var weatherPaintEffect: WeatherEffectType? = null
    private var weatherPaintStep: Int = -1
    /** Weather light of [weatherPaintEffect] at [weatherPaintStep]; null when it changes nothing. */
    private var weatherMatrix: FloatArray? = null
    /** Subject cutout paints with weather light and light-phase veil combined, by look. */
    private val cutoutBlitPaints = HashMap<Int, Paint>()
    private val cutoutBitmapPaints = HashMap<Int, Paint>()
    /** Heat shimmer strength of the frame (0 = none) and its time. */
    private var frameShimmer: Float = 0f
    private var frameTime: Float = 0f
    /** The ground strip of the viewport wallpaper the shimmer bends, cut from [heatStripSource]. */
    private var heatStripBitmap: Bitmap? = null
    private var heatStripSource: Bitmap? = null
    private var heatStripTop: Int = 0
    private val heatMeshVerts = FloatArray((HEAT_MESH_COLS + 1) * (HEAT_MESH_ROWS + 1) * 2)
    /** Where the sun stands in the frame (null: the classic upper-left corner). */
    private var frameSunPosition: SunPosition? = null
    /** A meteor shower night: several extra meteor lanes streaming from one radiant. */
    private var frameMeteorShower: Boolean = false
    /** Moonlight on the cloud edges facing the moon (0 = none): partly cloudy, moonlit nights. */
    private var frameSilverLining: Float = 0f
    private val silverTintPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = PorterDuffColorFilter(Color.rgb(222, 230, 248), PorterDuff.Mode.SRC_IN)
    }
    private val silverCutPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
    }
    private val silverMaskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }
    private val silverLayerPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN) }
    /** Radial mask around (0, 0); moved onto the moon with [silverMaskMatrix]. */
    private var silverMaskShader: Shader? = null
    private var silverMaskDensity: Float = 0f
    private val silverMaskMatrix = Matrix()
    /** Snow piled at the bottom of the glass, 0 none … 3 (from the snowfall's intensity). */
    private var frameSnowPile: Int = 0
    private var snowPileBitmap: Bitmap? = null
    private var snowPileLevel: Int = 0
    private val snowPilePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    /** Frost and dust levels of the frame being drawn (from its EffectLevels). */
    private var frameFrostLevel: Int = 0
    private var frameDustLevel: Int = 0
    /** Frost texture ([bakeFrostBitmap]) for [frostBitmapLevel] at [frostBitmapAspect]. */
    private var frostBitmap: Bitmap? = null
    private var frostBitmapLevel: Int = 0
    private var frostBitmapAspect: Float = 0f
    private val frostPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val frostRect = Rect()
    /** Dust haze gradient for [dustShaderKey] (level, height, day). */
    private val dustPaint = Paint()
    private var dustShaderKey: Long = Long.MIN_VALUE
    /**
     * The viewport cutout with the dust haze already on it, so the subject redrawn over the
     * effects matches the dusty wallpaper behind it (the mask also holds bits of sky, e.g.
     * between branches, which would otherwise show through clear).
     */
    private var dustedCutoutBitmap: Bitmap? = null
    private var dustedCutoutSource: Bitmap? = null
    private var dustedCutoutKey: Long = Long.MIN_VALUE
    private val dustAtopPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP) }
    /** Full-moon pixels, baked once; each phase is cut from them ([applyMoonPhase]). */
    private var moonAlbedoPixels: IntArray? = null
    private var moonDiscPhase: MoonPhase? = null
    /** The phase [ensureMoonDisc] should show; set from the snapshot every frame. */
    private var wantedMoonPhase: MoonPhase = FULL_MOON
    private var sunRayBitmap: Bitmap? = null
    /** Indexed by [FlareGhostSpec.style]. */
    private val flareGhostBitmaps = arrayOfNulls<Bitmap>(FLARE_GHOST_STYLES)
    /** Textures already handed to the GPU ahead of their first draw (render thread only). */
    private val preparedBitmaps = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Bitmap, Boolean>())
    /** The effect is fading in or out; frames are paced faster so the ramp does not step. */
    @Volatile
    private var effectFading: Boolean = false

    // Reusable drawing primitives
    private val fastBlitPaint = Paint()
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    /** Light (sun glow, flare ghosts, lightning-lit clouds) that brightens instead of veiling. */
    private val screenPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
    }
    private val cloudFlashPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
        colorFilter = PorterDuffColorFilter(Color.rgb(222, 234, 255), PorterDuff.Mode.SRC_IN)
    }
    /** Rain streaks and splashes brighten what is behind them (screen) instead of greying it. */
    private val rainPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
    }
    private val shapePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val flashCutoutPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    // Time-of-day light (golden, twilight, night): one full-screen veil over the wallpaper, and
    // the same tint applied to the subject cutout's own pixels so it does not pop out of the
    // tinted scene behind it. Indexed by DaylightPhase.ordinal; DAY draws no veil.
    private val lightVeilPaint = Paint()
    private var lastFlashTintAlpha: Int = -1

    private val drawMatrix = Matrix()
    private val drawRect = RectF()
    private val tempBoundsRectF = RectF()

    // Cached shaders invalidated only on viewport resize
    private var backdropShaderW: Int = 0
    private var backdropShaderH: Int = 0
    private var shaderCacheW: Int = 0
    private var shaderCacheH: Int = 0
    private var dayBackdropShader: Shader? = null
    private var nightBackdropShader: Shader? = null
    private var sunGlowShader: Shader? = null
    private var lensFlareShader: Shader? = null
    private var moonGlowOuterShader: Shader? = null
    private var moonCoronaShader: Shader? = null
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
            if (usePreviewOverride) snapshot.studioPreviewEffectLevels else snapshot.activeEffectLevels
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
        return RenderPolicy.frameIntervalMs(
            effect,
            lowPower || lowPowerHint,
            thermalLevel,
            smoothPrecipitation,
            fading = effectFading
        )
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
        val effectLevels = if (usePreviewOverride) snapshot.studioPreviewEffectLevels else snapshot.activeEffectLevels
        val skyPalette = if (usePreviewOverride) snapshot.studioPreviewSkyPalette else snapshot.activeSkyPalette
        val lightPhase = when {
            // The sky already has the colors of the hour; a veil would tint it twice
            skyPalette != null -> DaylightPhase.DAY
            usePreviewOverride -> snapshot.studioPreviewDaylightPhase
            else -> snapshot.activeDaylightPhase
        }
        frameLightPhase = lightPhase
        frameSunPosition = if (usePreviewOverride) snapshot.studioPreviewSunPosition else snapshot.activeSunPosition
        frameMeteorShower = if (usePreviewOverride) snapshot.studioPreviewMeteorShower else snapshot.activeMeteorShower
        frameFrostLevel = effectLevels.frost
        frameDustLevel = effectLevels.dust
        frameWeatherLight = effectType
        wantedMoonPhase = (if (usePreviewOverride) snapshot.studioPreviewMoonPhase else snapshot.activeMoonPhase)
            ?: FULL_MOON

        val thermal = thermalLevel
        val thermalPaused = thermal >= RenderPolicy.THERMAL_PAUSED

        val nowNs = clockNs()
        val dtSeconds = ((nowNs - lastFrameNs) / 1_000_000_000.0).toFloat().coerceIn(0.001f, 0.1f)
        lastFrameNs = nowNs

        val cycleElapsedSeconds = ((nowNs - cycleTracker.cycleStartNs) / 1_000_000_000.0).toFloat().coerceAtLeast(0f)
        val effectAlpha = if (thermalPaused) {
            0f
        } else if (autoFadeEnabled) {
            if (cycleTracker.isStopped) {
                0f
            } else {
                computeEffectAlpha(
                    elapsedSeconds = cycleElapsedSeconds,
                    durationSeconds = snapshot.settings.effectDuration.seconds.toFloat()
                )
            }
        } else {
            1f
        }

        val isEffectActive = !thermalPaused && effectAlpha > 0.001f
        val isPendingFadeIn = !thermalPaused &&
            autoFadeEnabled &&
            !cycleTracker.isStopped &&
            cycleElapsedSeconds < FADE_START_DELAY_SECONDS
        val needsEffectAssets = isEffectActive || isPendingFadeIn

        if (needsEffectAssets) {
            ensureParticleBitmaps()
        }
        ensureWallpaperAssets(
            wallpaperPath = cfg.wallpaperPath.takeIf { skyPalette == null },
            maskPath = cfg.maskPath.takeIf { skyPalette == null },
            hasSubjectMask = cfg.hasSubjectMask && skyPalette == null,
            loadMask = needsEffectAssets && cfg.depthEnabled,
            version = if (skyPalette == null) cfg.wallpaperVersion else SKY_ASSETS_VERSION
        )
        if (needsEffectAssets) {
            ensureCachedShaders(safeW, safeH)
        }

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
        val useDepthCutout = needsEffectAssets && cfg.depthEnabled && hasSubjectCutout && rawSubjectCutoutBitmap != null
        if (skyPalette != null) {
            ensureSkyViewport(safeW, safeH, skyPalette)
        } else if (!overrideTransformActive) {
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

        if (isEffectActive) {
            animationTimeSeconds = (animationTimeSeconds + dtSeconds) % 3600f
        }
        val t = if (autoFadeEnabled) animationTimeSeconds else ((nowNs - startTimeNs) / 1_000_000_000.0).toFloat()

        // Heat shimmer moves, so it belongs to the effect: it fades in and out with it, and so
        // does the weather light
        frameWeatherLightStep = if (isEffectActive) (effectAlpha * WEATHER_LIGHT_STEPS).roundToInt() else 0
        frameTime = t
        val moon = wantedMoonPhase
        frameSilverLining = if (isEffectActive && effectType == WeatherEffectType.PARTLY_CLOUDY && !isDaylight) {
            moon.illumination
        } else {
            0f
        }
        frameSnowPile = if (isEffectActive && effectType == WeatherEffectType.SNOW) effectLevels.precipitation + 1 else 0
        frameShimmer = if (isEffectActive && isDaylight && effectLevels.heat > 0) {
            effectAlpha * (0.6f + 0.4f * cfg.intensity)
        } else {
            0f
        }

        // 1. Base Wallpaper (weather light, dust, then the light of the time of day)
        drawBaseWallpaper(canvas, safeW, safeH, isDaylight, lightPhase)

        effectFading = !thermalPaused && autoFadeEnabled && isEffectActive && effectAlpha < 0.999f

        // Severe device heat: leave only the plain wallpaper and let the render thread sleep.
        if (thermalPaused) {
            return false
        }

        if (!isEffectActive) {
            if (isPendingFadeIn) {
                // Upload the large sun/cloud textures while the effect is still invisible; done on
                // its first visible frame, the upload stalls the start of the fade-in.
                prepareEffectTextures(
                    profile = resolveProfile(
                        effectType = effectType,
                        isDaylight = isDaylight,
                        intensity = cfg.intensity,
                        levels = effectLevels
                    ),
                    isDaylight = isDaylight
                )
            }
            drawFrost(canvas, safeW, safeH, isDaylight)
            return isPendingFadeIn
        }

        val profile = resolveProfile(
            effectType = effectType,
            isDaylight = isDaylight,
            intensity = cfg.intensity,
            levels = effectLevels
        )
        val particleScale = RenderPolicy.particleScale(lowPowerHint, thermal, offlineBake)
        val rainTotal = (profile.rainCount * particleScale).roundToInt()
        val snowTotal = (profile.snowCount * particleScale).roundToInt()
        val glassDropTotal = (profile.glassDropCount * particleScale).roundToInt()
        val hailTotal = (profile.hailCount * particleScale).roundToInt()
        val glassFlakeTotal = (profile.glassFlakeCount * particleScale).roundToInt()

        var nightAmbienceAlpha = 0
        // Stationary celestial sky elements (moon & stars remain fixed without parallax sway)
        if (profile.showMoonAndStars) {
            drawMoonAndStarsLayer(
                canvas = canvas,
                width = safeW,
                height = safeH,
                t = t,
                strength = profile.moonStarsStrength * effectAlpha,
                moonDiscAlphaScale = profile.moonDiscAlphaScale,
                showShootingStars = profile.showShootingStars
            )
        } else if (!isDaylight && profile.fogBandCount == 0) {
            // Subtle nocturnal upper-sky tint for overcast, rain, storm, and snow at night
            shapePaint.shader = nightSkyAmbienceShader
            nightAmbienceAlpha = (255f * effectAlpha * (0.60f + 0.40f * cfg.intensity)).roundToInt().coerceIn(0, 255)
            shapePaint.alpha = nightAmbienceAlpha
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
        // A flash lights the clouds from inside and catches in the rain, not only the sky behind
        val lightningAlpha = effectAlpha * (0.55f + 0.45f * cfg.intensity)
        val flicker = if (profile.showLightning && lightningAlpha > 0.01f) lightningFlicker(t) else 0f
        val flashStrength = flicker * lightningAlpha
        val cloudAlpha = effectAlpha * (0.55f + 0.45f * cfg.intensity)
        if (profile.cloudLayers.isNotEmpty()) {
            drawCloudLayers(
                canvas = canvas,
                width = safeW,
                height = safeH,
                t = t,
                layers = profile.cloudLayers,
                alphaScale = cloudAlpha,
                isDaylight = isDaylight,
                driftScale = profile.cloudDriftScale,
                flash = flashStrength
            )
        }
        if (flicker > 0f) {
            drawLightningFlash(canvas, safeW, safeH, t, flicker, lightningAlpha, isDaylight)
        }
        val rainFlashBoost = 1f + 0.8f * flashStrength
        // Bottom edge of the screen in the coordinates of the swaying (parallax) weather layers
        val rainGroundY = safeH * 0.5f + (safeH * 0.5f - pxTy) / pxScale

        // With depth separation the far tier falls behind the subject, the rest in front of it
        if (rainTotal > 0 && useDepthCutout) {
            drawRainParticles(
                canvas = canvas,
                width = safeW,
                height = safeH,
                t = t,
                count = rainTotal,
                tierMask = RAIN_MASK_FAR,
                speedScale = profile.rainSpeedScale,
                slantDeg = profile.rainSlantDeg,
                alphaScale = profile.rainAlphaScale * effectAlpha * rainFlashBoost,
                isDaylight = isDaylight,
                groundY = rainGroundY
            )
        }

        if (snowTotal > 0 && useDepthCutout) {
            drawSnowParticles(
                canvas = canvas,
                width = safeW,
                height = safeH,
                t = t,
                count = snowTotal,
                tierMask = SNOW_MASK_FAR,
                windFrac = profile.snowWindFrac,
                alphaScale = effectAlpha,
                isDaylight = isDaylight
            )
        }

        // With depth separation the subject stands in the fog: the haze and the upper (far) banks
        // lie behind it, only the ground banks and a thin haze pass in front (step 4)
        val fogAlpha = effectAlpha * (0.50f + 0.50f * cfg.intensity)
        if (profile.fogBandCount > 0 && useDepthCutout) {
            drawFogLayers(
                canvas = canvas,
                width = safeW,
                height = safeH,
                t = t,
                bands = 0 until FOG_FAR_BANDS,
                hazeScale = FOG_FAR_HAZE,
                alphaScale = fogAlpha,
                isDaylight = isDaylight
            )
        }
        canvas.restore()

        // 3. Foreground Subject Cutout (1:1 viewport-cropped bitmap when settled, or matrix-aligned during pinch)
        if (useDepthCutout) {
            drawSubjectCutout(canvas, flashStrength, lightPhase)
        }

        // 4. Front Weather Layer (in front of subject cutout, full-screen edge-to-edge)
        canvas.save()
        canvas.translate(safeW * 0.5f + pxTx, safeH * 0.5f + pxTy)
        canvas.scale(pxScale, pxScale)
        canvas.translate(-safeW * 0.5f, -safeH * 0.5f)

        if (rainTotal > 0) {
            drawRainParticles(
                canvas = canvas,
                width = safeW,
                height = safeH,
                t = t,
                count = rainTotal,
                tierMask = if (useDepthCutout) RAIN_MASK_FRONT else RAIN_MASK_ALL,
                speedScale = profile.rainSpeedScale,
                slantDeg = profile.rainSlantDeg,
                alphaScale = profile.rainAlphaScale * effectAlpha * rainFlashBoost,
                isDaylight = isDaylight,
                groundY = rainGroundY
            )
        }

        if (snowTotal > 0) {
            drawSnowParticles(
                canvas = canvas,
                width = safeW,
                height = safeH,
                t = t,
                count = snowTotal,
                tierMask = if (useDepthCutout) SNOW_MASK_FRONT else SNOW_MASK_ALL,
                windFrac = profile.snowWindFrac,
                alphaScale = effectAlpha,
                isDaylight = isDaylight
            )
        }

        if (hailTotal > 0) {
            drawHailStones(
                canvas = canvas,
                width = safeW,
                height = safeH,
                t = t,
                count = hailTotal,
                slantDeg = profile.rainSlantDeg,
                alphaScale = effectAlpha * rainFlashBoost.coerceAtMost(1.3f),
                isDaylight = isDaylight
            )
        }

        if (profile.fogBandCount > 0) {
            val bandCount = profile.fogBandCount.coerceAtMost(4)
            drawFogLayers(
                canvas = canvas,
                width = safeW,
                height = safeH,
                t = t,
                bands = if (useDepthCutout) FOG_FAR_BANDS until bandCount else 0 until bandCount,
                hazeScale = if (useDepthCutout) FOG_NEAR_HAZE else 1f,
                alphaScale = if (useDepthCutout) fogAlpha * FOG_NEAR_ALPHA else fogAlpha,
                isDaylight = isDaylight
            )
        }

        canvas.restore()

        // 5. Drops on the glass: fixed to the screen, outside the parallax sway. With clouds
        // behind them the beads show those too, not only the wallpaper.
        lensScene = if ((glassDropTotal > 0 || glassFlakeTotal > 0) && profile.cloudLayers.isNotEmpty()) {
            refreshLensScene(
                width = safeW,
                height = safeH,
                t = t,
                effectType = effectType,
                profile = profile,
                cloudAlpha = cloudAlpha,
                isDaylight = isDaylight,
                flash = flashStrength,
                nightAmbienceAlpha = nightAmbienceAlpha,
                pxScale = pxScale,
                pxTx = pxTx,
                pxTy = pxTy
            )
        } else {
            null
        }
        if (glassDropTotal > 0) {
            drawGlassDrops(
                canvas = canvas,
                width = safeW,
                height = safeH,
                t = t,
                count = glassDropTotal,
                alphaScale = effectAlpha * rainFlashBoost.coerceAtMost(1.3f),
                isDaylight = isDaylight,
                drying = profile.glassDropsDrying
            )
        }
        if (glassFlakeTotal > 0) {
            drawGlassFlakes(
                canvas = canvas,
                width = safeW,
                height = safeH,
                t = t,
                count = glassFlakeTotal,
                alphaScale = effectAlpha,
                isDaylight = isDaylight
            )
        }
        // 6. Snow piled at the bottom of the glass, then frost over everything; both fade in and
        // out with the effect
        drawSnowPile(canvas, safeW, safeH, isDaylight)
        drawFrost(canvas, safeW, safeH, isDaylight)
        return true
    }

    private fun drawSubjectCutout(canvas: Canvas, flashStrength: Float, lightPhase: DaylightPhase) {
        if (!overrideTransformActive) {
            if (vpCutoutOffscreen) return
            val vpCutout = viewportCutoutBitmap
            if (vpCutout != null && !vpCutout.isRecycled) {
                val blit = cutoutPaint(lightPhase, filtered = false)
                val dusted = if (frameDustLevel > 0 && frameOverlayStrength > 0f) dustedCutout(vpCutout) else null
                if (dusted != null) {
                    if (frameOverlayStrength >= 0.995f) {
                        blit.alpha = 255
                        canvas.drawBitmap(dusted, viewportCutoutLeft, viewportCutoutTop, blit)
                    } else {
                        blit.alpha = 255
                        canvas.drawBitmap(vpCutout, viewportCutoutLeft, viewportCutoutTop, blit)
                        blit.alpha = (frameOverlayStrength * 255f).roundToInt().coerceIn(0, 255)
                        canvas.drawBitmap(dusted, viewportCutoutLeft, viewportCutoutTop, blit)
                        blit.alpha = 255
                    }
                } else {
                    canvas.drawBitmap(vpCutout, viewportCutoutLeft, viewportCutoutTop, blit)
                }
                if (flashStrength > 0.08f) {
                    prepareFlashCutoutPaint(flashStrength)
                    canvas.drawBitmap(vpCutout, viewportCutoutLeft, viewportCutoutTop, flashCutoutPaint)
                }
                return
            }
        }
        val cutout = rawSubjectCutoutBitmap ?: return
        if (cutout.isRecycled) return
        canvas.drawBitmap(cutout, cutoutDrawMatrix, cutoutPaint(lightPhase, filtered = true))
        if (flashStrength > 0.08f) {
            prepareFlashCutoutPaint(flashStrength)
            canvas.drawBitmap(cutout, cutoutDrawMatrix, flashCutoutPaint)
        }
    }

    /**
     * Desert dust: a warm, ochre haze over the wallpaper, thicker towards the ground, faded with
     * the effect like the rest of its overlays. The subject cutout drawn later over the effects
     * gets the same haze ([dustedCutout]), so it matches the wallpaper behind it.
     */
    private fun drawDustHaze(canvas: Canvas, width: Int, height: Int, isDaylight: Boolean) {
        val level = frameDustLevel.coerceIn(0, DUST_HAZE_ALPHA.size - 1)
        if (level == 0) return
        val key = (level.toLong() shl 40) or (height.toLong() shl 1) or (if (isDaylight) 1L else 0L)
        if (key != dustShaderKey) {
            val strength = DUST_HAZE_ALPHA[level] * (if (isDaylight) 1f else DUST_NIGHT_SCALE)
            fun dust(alpha: Float) = Color.argb((alpha * 255f).roundToInt().coerceIn(0, 255), 200, 136, 70)
            dustPaint.shader = LinearGradient(
                0f, 0f, 0f, height.toFloat(),
                intArrayOf(dust(strength * 0.75f), dust(strength * 0.9f), dust(strength)),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            dustShaderKey = key
        }
        dustPaint.alpha = (frameOverlayStrength * 255f).roundToInt().coerceIn(0, 255)
        if (dustPaint.alpha == 0) return
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), dustPaint)
        dustPaint.alpha = 255
    }

    /** Brings [weatherMatrix] and the weather paints up to the frame's light; returns the matrix. */
    /** [lightTintColor] of [phase] at the frame's overlay strength. */
    private fun scaledTint(phase: DaylightPhase): Int {
        val tint = lightTintColor(phase)
        val alpha = ((tint ushr 24) * frameOverlayStrength).roundToInt().coerceIn(0, 255)
        return (alpha shl 24) or (tint and 0x00FFFFFF)
    }

    private fun updateWeatherPaints(): FloatArray? {
        val effect = frameWeatherLight
        val step = frameWeatherLightStep.coerceIn(0, WEATHER_LIGHT_STEPS)
        if (weatherPaintEffect != effect || weatherPaintStep != step) {
            val matrix = if (step == 0) null else WeatherLight.matrixFor(effect)?.let {
                if (step == WEATHER_LIGHT_STEPS) it else WeatherLight.scaled(it, step / WEATHER_LIGHT_STEPS.toFloat())
            }
            val filter = matrix?.let { ColorMatrixColorFilter(it) }
            weatherBlitPaint.colorFilter = filter
            weatherBitmapPaint.colorFilter = filter
            weatherMatrix = matrix
            weatherPaintEffect = effect
            weatherPaintStep = step
        }
        return weatherMatrix
    }

    private fun wallpaperBlitPaint(): Paint =
        if (updateWeatherPaints() == null) fastBlitPaint else weatherBlitPaint

    private fun wallpaperBitmapPaint(): Paint =
        if (updateWeatherPaints() == null) bitmapPaint else weatherBitmapPaint

    /**
     * The subject redrawn over the effects gets what the wallpaper behind it got: the weather
     * light, then the light phase's veil, in one color matrix.
     */
    private fun cutoutPaint(lightPhase: DaylightPhase, filtered: Boolean): Paint {
        val matrix = updateWeatherPaints()
        val veiled = lightPhase != DaylightPhase.DAY && frameWeatherLightStep > 0
        if (matrix == null && !veiled) return if (filtered) bitmapPaint else fastBlitPaint
        val look = frameWeatherLight.ordinal * DaylightPhase.entries.size + lightPhase.ordinal
        val key = look * (WEATHER_LIGHT_STEPS + 1) + frameWeatherLightStep.coerceIn(0, WEATHER_LIGHT_STEPS)
        val cache = if (filtered) cutoutBitmapPaints else cutoutBlitPaints
        return cache.getOrPut(key) {
            val combined = if (veiled) WeatherLight.withVeil(matrix, scaledTint(lightPhase)) else matrix!!
            val flags = if (filtered) Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG else 0
            Paint(flags).apply { colorFilter = ColorMatrixColorFilter(combined) }
        }
    }

    /**
     * Heat shimmer: the ground strip of the wallpaper bent by fine, rising waves, drawn over
     * the plain strip and faded with the effect. Strongest at the bottom, nothing at its top
     * edge, so it blends in without a seam. Only with the settled viewport bitmap.
     */
    private fun drawHeatShimmer(canvas: Canvas, viewport: Bitmap) {
        val strength = frameShimmer
        if (strength <= 0.01f) return
        var strip = heatStripBitmap
        if (strip == null || strip.isRecycled || heatStripSource !== viewport) {
            val top = (viewport.height * HEAT_STRIP_TOP).roundToInt().coerceIn(0, viewport.height - 1)
            // The old bitmap is only dropped, never recycled: the RenderThread may still draw it
            strip = Bitmap.createBitmap(viewport, 0, top, viewport.width, viewport.height - top)
            heatStripBitmap = strip
            heatStripSource = viewport
            heatStripTop = top
        }
        val w = strip.width.toFloat()
        val h = strip.height.toFloat()
        val amp = HEAT_AMPLITUDE_DP * density
        val wavelength = HEAT_WAVELENGTH_DP * density
        val t = frameTime
        var i = 0
        for (row in 0..HEAT_MESH_ROWS) {
            val yLocal = h * row / HEAT_MESH_ROWS
            val weight = CloudBitmapBaker.smoothstep(0f, 0.55f, yLocal / h)
            for (col in 0..HEAT_MESH_COLS) {
                val x = w * col / HEAT_MESH_COLS
                // Waves rise (phase moves up the screen) and drift a little sideways
                val phase = 2f * PI.toFloat() * (yLocal / wavelength + t * HEAT_SPEED) + col * 0.7f
                val dx = if (col == 0 || col == HEAT_MESH_COLS) 0f else amp * weight * sin(phase)
                val dy = amp * 0.35f * weight * sin(phase * 0.7f + 1.3f)
                heatMeshVerts[i++] = x + dx
                heatMeshVerts[i++] = heatStripTop + yLocal + if (row == 0) 0f else dy
            }
        }
        val paint = weatherBlitPaintFor(strength)
        canvas.drawBitmapMesh(strip, HEAT_MESH_COLS, HEAT_MESH_ROWS, heatMeshVerts, 0, null, 0, paint)
        paint.alpha = 255
    }

    /** A paint with the wallpaper's weather light (if any) at [alpha]; reset its alpha after use. */
    private fun weatherBlitPaintFor(alpha: Float): Paint {
        val paint = if (updateWeatherPaints() == null) heatPlainPaint else weatherBitmapPaint
        paint.alpha = (alpha * 255f).roundToInt().coerceIn(0, 255)
        return paint
    }

    private val heatPlainPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    /**
     * [cutout] with the same dust gradient the wallpaper got in [drawDustHaze] (which runs first
     * every frame, so [dustPaint] holds the current shader), applied only to its own pixels.
     * Null without dust.
     */
    private fun dustedCutout(cutout: Bitmap): Bitmap? {
        if (frameDustLevel <= 0) return null
        val shader = dustPaint.shader ?: return null
        val current = dustedCutoutBitmap
        if (current != null && !current.isRecycled && dustedCutoutSource === cutout && dustedCutoutKey == dustShaderKey) {
            return current
        }
        // The old bitmap is only dropped, never recycled: the RenderThread may still draw it
        val dusted = Bitmap.createBitmap(cutout.width, cutout.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(dusted)
        c.drawBitmap(cutout, 0f, 0f, null)
        // The gradient is in screen coordinates; shift it so it lines up with the wallpaper's
        c.translate(-viewportCutoutLeft, -viewportCutoutTop)
        dustAtopPaint.shader = shader
        c.drawRect(
            viewportCutoutLeft,
            viewportCutoutTop,
            viewportCutoutLeft + cutout.width,
            viewportCutoutTop + cutout.height,
            dustAtopPaint
        )
        dustAtopPaint.shader = null
        dustedCutoutBitmap = dusted
        dustedCutoutSource = cutout
        dustedCutoutKey = dustShaderKey
        return dusted
    }

    /**
     * Moonlight catching the edges of a cloud that face the moon: in an offscreen layer the
     * cloud is drawn in silver, then cut by a copy of itself shifted away from the moon (what
     * remains is the rim facing it), then masked to the moon's surroundings and screened on.
     */
    private fun drawSilverLining(canvas: Canvas, bmp: Bitmap, layer: CloudLayerSpec, alphaScale: Float) {
        // A flipped layer is drawn on a mirrored canvas: find the moon in those coordinates
        val moonX = if (layer.flipHorizontal) drawRect.centerX() * 2f - MOON_X_DP * density else MOON_X_DP * density
        val moonY = MOON_Y_DP * density
        val radius = SILVER_REACH_DP * density
        if (silverMaskShader == null || silverMaskDensity != density) {
            silverMaskShader = RadialGradient(
                0f, 0f, radius,
                intArrayOf(Color.WHITE, Color.argb(150, 255, 255, 255), Color.TRANSPARENT),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
            silverMaskDensity = density
        }
        val alpha = (255f * frameSilverLining * layer.opacity * alphaScale * SILVER_STRENGTH).roundToInt().coerceIn(0, 255)
        if (alpha <= 4) return
        silverLayerPaint.alpha = alpha
        val saved = canvas.saveLayer(moonX - radius, moonY - radius, moonX + radius, moonY + radius, silverLayerPaint)
        // drawRect holds the cloud's rect; a flipped layer is already flipped on the canvas
        canvas.drawBitmap(bmp, null, drawRect, silverTintPaint)
        // The moon is up and to the left of the clouds: shift the cut copy down and right on the
        // screen (left on a mirrored canvas)
        val shift = SILVER_RIM_DP * density
        val dx = if (layer.flipHorizontal) -shift * 0.7f else shift * 0.7f
        canvas.save()
        canvas.translate(dx, shift * 0.7f)
        canvas.drawBitmap(bmp, null, drawRect, silverCutPaint)
        canvas.restore()
        val mask = silverMaskShader ?: return canvas.restoreToCount(saved)
        silverMaskMatrix.setTranslate(moonX, moonY)
        mask.setLocalMatrix(silverMaskMatrix)
        silverMaskPaint.shader = mask
        canvas.drawRect(moonX - radius, moonY - radius, moonX + radius, moonY + radius, silverMaskPaint)
        silverMaskPaint.shader = null
        canvas.restoreToCount(saved)
    }

    /**
     * Snow piled at the bottom of the glass: a soft drift with a lumpy top edge, higher in the
     * corners, bright at its crest and a little shadowed below. Thicker in heavier snowfall.
     */
    private fun drawSnowPile(canvas: Canvas, width: Int, height: Int, isDaylight: Boolean) {
        val level = frameSnowPile.coerceIn(0, SNOW_PILE_REACH.size - 1)
        if (level == 0) return
        val alpha = (if (isDaylight) 255f else SNOW_PILE_NIGHT_ALPHA) * frameOverlayStrength
        if (alpha < 1f) return
        var bmp = snowPileBitmap
        if (bmp == null || bmp.isRecycled || snowPileLevel != level) {
            bmp = bakeSnowPileBitmap(level)
            snowPileBitmap = bmp
            snowPileLevel = level
        }
        // The texture covers a strip at the bottom, as tall as the highest drift can get
        val stripPx = (width * SNOW_PILE_REACH[level] * SNOW_PILE_STRIP).roundToInt().coerceAtLeast(1)
        frostRect.set(0, height - stripPx, width, height)
        snowPilePaint.alpha = alpha.roundToInt().coerceIn(0, 255)
        canvas.drawBitmap(bmp, null, frostRect, snowPilePaint)
    }

    private fun bakeSnowPileBitmap(level: Int): Bitmap {
        val w = SNOW_PILE_TEXTURE_WIDTH
        val reach = SNOW_PILE_REACH[level]
        val stripUnits = reach * SNOW_PILE_STRIP
        val h = (w * stripUnits).roundToInt().coerceAtLeast(2)
        val pixels = IntArray(w * h)
        for (x in 0 until w) {
            val nx = x / w.toFloat()
            val corner = max(CloudBitmapBaker.smoothstep(0.22f, 0f, nx), CloudBitmapBaker.smoothstep(0.78f, 1f, nx))
            val drift = reach * (0.55f + 0.7f * CloudBitmapBaker.fbm2d(nx * 3.2f, 0.37f, seed = 503, octaves = 4)) +
                reach * 0.9f * corner * corner
            for (y in 0 until h) {
                // Height above the bottom of the screen, in screen-width units
                val up = (h - 1 - y) / h.toFloat() * stripUnits
                val soft = drift * 0.12f + 0.004f
                val cover = 1f - CloudBitmapBaker.smoothstep(drift - soft, drift + soft, up)
                if (cover <= 0.01f) continue
                // Bright crest, a slightly shadowed, cooler body below it
                val depth = ((drift - up) / drift.coerceAtLeast(0.001f)).coerceIn(0f, 1f)
                val grain = 0.94f + 0.06f * CloudBitmapBaker.fbm2d(nx * 26f, up * 26f, seed = 521, octaves = 3)
                val lum = (1f - 0.12f * CloudBitmapBaker.smoothstep(0.08f, 0.9f, depth)) * grain
                val r = (246f * lum).roundToInt().coerceIn(0, 255)
                val g = (249f * lum).roundToInt().coerceIn(0, 255)
                val b = (255f * (lum * 0.96f + 0.04f)).roundToInt().coerceIn(0, 255)
                pixels[y * w + x] = Color.argb((cover * SNOW_PILE_MAX_ALPHA * 255f).roundToInt(), r, g, b)
            }
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    /** Frost creeping in from the edges and corners of the glass when it freezes. */
    private fun drawFrost(canvas: Canvas, width: Int, height: Int, isDaylight: Boolean) {
        val level = frameFrostLevel.coerceIn(0, FROST_REACH.size - 1)
        if (level == 0) return
        val frostAlpha = (if (isDaylight) 255 else FROST_NIGHT_ALPHA) * frameOverlayStrength
        if (frostAlpha < 1f) return
        val aspect = height / width.coerceAtLeast(1).toFloat()
        var bmp = frostBitmap
        if (bmp == null || bmp.isRecycled || frostBitmapLevel != level || abs(frostBitmapAspect - aspect) > 0.01f) {
            // The old bitmap is only dropped, never recycled: the RenderThread may still draw it
            bmp = bakeFrostBitmap(level, aspect)
            frostBitmap = bmp
            frostBitmapLevel = level
            frostBitmapAspect = aspect
        }
        frostRect.set(0, 0, width, height)
        frostPaint.alpha = frostAlpha.roundToInt().coerceIn(0, 255)
        canvas.drawBitmap(bmp, null, frostRect, frostPaint)
    }

    /**
     * Frost texture at a fraction of the screen size (it is soft anyway): a milky, icy veil that
     * fades gently in from the edges and further into the corners. The edge distance is warped
     * by a low-frequency noise, so the inner border flows organically instead of following the
     * screen as a band, and a low-contrast fine grain gives the ice some texture.
     */
    private fun bakeFrostBitmap(level: Int, aspect: Float): Bitmap {
        val w = FROST_TEXTURE_WIDTH
        val h = (w * aspect).roundToInt().coerceAtLeast(1)
        val reach = FROST_REACH[level]
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            val ny = y / h.toFloat()
            for (x in 0 until w) {
                val nx = x / w.toFloat()
                // Domain warp: shifts the point by up to FROST_WARP of the width
                val warp = CloudBitmapBaker.fbm2d(nx * 2.6f, ny * 2.6f * aspect, seed = 307, octaves = 3) - 0.5f
                val wx = nx + warp * FROST_WARP
                val wy = ny + warp * FROST_WARP / aspect
                // Distances in screen-width units, so the frost is equally deep on all sides
                val dxEdge = min(wx, 1f - wx).coerceAtLeast(0f)
                val dyEdge = (min(wy, 1f - wy) * aspect).coerceAtLeast(0f)
                val edge = min(dxEdge, dyEdge)
                val corner = hypot(dxEdge, dyEdge)
                val fromEdges = 1f - CloudBitmapBaker.smoothstep(0f, reach * 1.6f, edge)
                val fromCorners = 1f - CloudBitmapBaker.smoothstep(0f, reach * 2.8f, corner)
                // Screen-combined, so the corners blend in without a seam
                val cover = 1f - (1f - fromEdges * fromEdges) * (1f - 0.75f * fromCorners * fromCorners)
                if (cover <= 0.01f) continue
                val grain = 0.80f + 0.20f * CloudBitmapBaker.fbm2d(wx * 24f, wy * 24f * aspect, seed = 331, octaves = 4)
                val a = (cover * grain * FROST_MAX_ALPHA * 255f).roundToInt().coerceIn(0, 255)
                pixels[y * w + x] = Color.argb(a, 228, 238, 250)
            }
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    /**
     * Hail: small, bright ice pellets falling fast along the rain's slant; each one bounces once
     * off the ground near the bottom of the screen and fades.
     */
    private fun drawHailStones(
        canvas: Canvas,
        width: Int,
        height: Int,
        t: Float,
        count: Int,
        slantDeg: Float,
        alphaScale: Float,
        isDaylight: Boolean
    ) {
        val pellet = (if (isDaylight) snowFlakeDayBitmap else snowFlakeNightBitmap) ?: return
        if (pellet.isRecycled || count <= 0 || alphaScale <= 0.01f) return
        val drift = -sin(Math.toRadians(slantDeg.toDouble())).toFloat()
        val endIndex = count.coerceAtMost(HAIL_STONES.size)
        for (i in 0 until endIndex) {
            val stone = HAIL_STONES[i]
            val cycles = t / stone.durationSec + stone.phase
            val fall = floor(cycles)
            val p = cycles - fall
            val seed = i * 977 + fall.toInt() * 6007
            val landY = height * (HAIL_LAND_TOP + (1f - HAIL_LAND_TOP) * pseudoRand(seed, 701))
            val startX = width * (-0.05f + 1.10f * pseudoRand(seed, 709))
            val startY = -height * 0.05f
            val fallTravel = landY - startY
            val size = stone.sizeDp * density
            var x: Float
            var y: Float
            var env = 1f
            if (p < HAIL_FALL_SHARE) {
                val k = p / HAIL_FALL_SHARE
                y = startY + fallTravel * k
                x = startX + drift * fallTravel * k
            } else {
                // The bounce: a short hop up and sideways, fading out
                val k = (p - HAIL_FALL_SHARE) / (1f - HAIL_FALL_SHARE)
                val hop = height * stone.bounceFrac
                y = landY - hop * 4f * k * (1f - k)
                x = startX + drift * fallTravel + stone.bounceSide * size * 3f * k
                env = 1f - k * k
            }
            val alpha = (stone.opacity * env * alphaScale * 255f).roundToInt().coerceIn(0, 255)
            if (alpha <= 3) continue
            val half = size * 0.5f
            drawRect.set(x - half, y - half, x + half, y + half)
            particlePaint.alpha = alpha
            canvas.drawBitmap(pellet, null, drawRect, particlePaint)
        }
        particlePaint.alpha = 255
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

    private fun drawBaseWallpaper(
        canvas: Canvas,
        width: Int,
        height: Int,
        isDaylight: Boolean,
        lightPhase: DaylightPhase
    ) {
        val veil = lightVeilPaint.apply { color = scaledTint(lightPhase) }
        val tinted = lightPhase != DaylightPhase.DAY && frameOverlayStrength > 0f
        val vpWp = if (!overrideTransformActive) viewportWallpaperBitmap else null
        if (vpWp != null && !vpWp.isRecycled) {
            canvas.drawBitmap(vpWp, 0f, 0f, wallpaperBlitPaint())
            drawHeatShimmer(canvas, vpWp)
            drawDustHaze(canvas, width, height, isDaylight)
            if (tinted) canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), veil)
            return
        }
        val wp = rawWallpaperBitmap
        if (wp != null && !wp.isRecycled) {
            canvas.drawBitmap(wp, wallpaperMatrix, wallpaperBitmapPaint())
            drawDustHaze(canvas, width, height, isDaylight)
            if (tinted) canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), veil)
            return
        }
        ensureBackdropShaders(width, height)
        shapePaint.shader = if (isDaylight) dayBackdropShader else nightBackdropShader
        shapePaint.alpha = 255
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), shapePaint)
        shapePaint.shader = null
        drawDustHaze(canvas, width, height, isDaylight)
        // The built-in night backdrop gradient is already dark; only golden and twilight tint it
        if (tinted && lightPhase != DaylightPhase.NIGHT) {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), veil)
        }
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
        // The glow and flare shaders are made for the classic corner; shift them to the sun
        val baseX = width * SUN_BASE_X
        val baseY = height * SUN_BASE_Y
        val (sunXFrac, sunYFrac) = sunPlaceFor(frameSunPosition)
        val sunX = width * sunXFrac
        val sunY = height * sunYFrac

        // Slowly rotating sun-rays fanning out across the full screen. A single layer: the former
        // counter-rotating second layer cost one more full-screen blend per frame.
        val rayRadius = hypot(width.toFloat(), height.toFloat()) * 0.90f
        val rot = (t * 0.64f) % 360f

        sunRayBitmap?.let { bmp ->
            if (!bmp.isRecycled) {
                canvas.save()
                canvas.rotate(rot, sunX, sunY)
                drawRect.set(sunX - rayRadius, sunY - rayRadius, sunX + rayRadius, sunY + rayRadius)
                screenPaint.alpha = (250f * strength).roundToInt().coerceIn(0, 255)
                canvas.drawBitmap(bmp, null, drawRect, screenPaint)
                canvas.restore()
            }
        }
        screenPaint.alpha = 255

        // Pulsing warm radial sun glow
        val pulse = 1f + 0.06f * (sin(2.0 * PI * (t / 6.0)).toFloat() * 0.5f + 0.5f)
        val glowRadius = minDim * 0.62f * pulse
        canvas.save()
        canvas.translate(sunX, sunY)
        canvas.scale(pulse, pulse)
        canvas.translate(-baseX, -baseY)
        // Screened, the glow brightens the sky like real light instead of fogging it white
        screenPaint.shader = sunGlowShader
        screenPaint.alpha = ((0.92f + 0.08f * (pulse - 1f) / 0.06f) * 255f * strength).roundToInt().coerceIn(0, 255)
        canvas.drawCircle(baseX, baseY, glowRadius / pulse, screenPaint)
        canvas.restore()
        screenPaint.shader = null
        screenPaint.alpha = 255

        // Soft CSS-style subtle optical lens flare near upper-left sun glow (feathered to 0, no hard rings)
        if (includeHalos) {
            // The flare sits a little off the sun towards the middle of the screen
            val towardsMiddle = ((width * 0.5f - sunX) / (width * 0.5f)).coerceIn(-1f, 1f)
            val flareX = sunX + width * 0.14f * towardsMiddle
            val flareY = sunY + height * 0.085f
            val baseFlareX = baseX + width * 0.14f
            val baseFlareY = baseY + height * 0.085f
            canvas.save()
            canvas.translate(flareX - baseFlareX, flareY - baseFlareY)
            shapePaint.shader = lensFlareShader
            shapePaint.alpha = (255f * strength).roundToInt().coerceIn(0, 255)
            canvas.drawCircle(baseFlareX, baseFlareY, 22f * density, shapePaint)
            canvas.restore()
            shapePaint.shader = null
            drawLensFlareGhosts(canvas, width, height, sunX, sunY, strength, pulse)
        }
    }

    /** Screen place (fractions of width and height) of the sun for [position]. */
    private fun sunPlaceFor(position: SunPosition?): Pair<Float, Float> = when {
        position == null -> SUN_BASE_X to SUN_BASE_Y
        position.slot == SunPosition.MIDDAY -> 0.5f to SUN_HIGH_Y
        position.onLeft -> SUN_LOW_SIDE_X to SUN_LOW_Y
        else -> 1f - SUN_LOW_SIDE_X to SUN_LOW_Y
    }

    /**
     * Faint lens reflections strung along the line from the sun through the screen centre, as a
     * camera lens produces them. A handful of small screened discs; they breathe with the glow.
     */
    private fun drawLensFlareGhosts(
        canvas: Canvas,
        width: Int,
        height: Int,
        sunX: Float,
        sunY: Float,
        strength: Float,
        pulse: Float
    ) {
        val axisX = width * 0.5f - sunX
        val axisY = height * 0.5f - sunY
        val breathe = 0.85f + 0.15f * ((pulse - 1f) / 0.06f)
        for (ghost in FLARE_GHOSTS) {
            val bmp = flareGhostBitmaps[ghost.style] ?: continue
            if (bmp.isRecycled) continue
            val alpha = (255f * ghost.alpha * strength * breathe).roundToInt().coerceIn(0, 255)
            if (alpha <= 2) continue
            val cx = sunX + axisX * ghost.axisPos
            val cy = sunY + axisY * ghost.axisPos
            val half = ghost.radiusDp * density
            drawRect.set(cx - half, cy - half, cx + half, cy + half)
            screenPaint.alpha = alpha
            canvas.drawBitmap(bmp, null, drawRect, screenPaint)
        }
        screenPaint.alpha = 255
    }

    private fun drawMoonAndStarsLayer(
        canvas: Canvas,
        width: Int,
        height: Int,
        t: Float,
        strength: Float,
        moonDiscAlphaScale: Float,
        showShootingStars: Boolean
    ) {
        if (strength <= 0.005f) return
        val moonX = MOON_X_DP * density
        val moonY = MOON_Y_DP * density
        ensureMoonDisc()
        // A thin moon barely lights the sky: less glow, and the stars around it stay visible
        // In the earth's shadow the moon only glows a dim red: hardly any glare
        val moonLight = if (wantedMoonPhase.eclipsed) ECLIPSE_MOON_LIGHT else wantedMoonPhase.illumination
        val glowScale = 0.22f + 0.78f * moonLight

        // Stationary pinpoint stars with gentle breathing opacity
        if (starBitmaps.all { it != null && !it.isRecycled }) {
            for (star in STARS) {
                val starBmp = starBitmaps[star.tint] ?: continue
                val sx = star.xFrac * width
                val sy = star.yFrac * height
                val twinkleWave = sin(2.0 * PI * (t / star.periodSec) + star.phase).toFloat() * 0.5f + 0.5f
                val twinkle = 0.56f + 0.44f * twinkleWave
                val verticalFade = 1f - CloudBitmapBaker.smoothstep(0.34f, 0.60f, star.yFrac)
                // The moon's glare drowns out the stars around it
                val moonDistDp = hypot(sx - moonX, sy - moonY) / density
                val moonGlare = 1f - (1f - CloudBitmapBaker.smoothstep(55f, 150f, moonDistDp)) * moonLight
                val alpha = (twinkle * star.magnitude * verticalFade * moonGlare * strength * 225f)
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
        if (showShootingStars) {
            drawShootingStar(canvas, width, height, t, strength)
            if (frameMeteorShower) {
                // Shower night: more lanes, all streaming away from one radiant above the screen
                for (lane in 1..METEOR_SHOWER_LANES) {
                    drawShootingStar(
                        canvas, width, height, t + lane * 1.37f, strength,
                        slotSeconds = METEOR_SHOWER_SLOT_SECONDS,
                        chance = METEOR_SHOWER_CHANCE,
                        salt = lane,
                        fromRadiant = true
                    )
                }
            }
        }

        // Top-left moon: screened glow (light, not haze), then the opaque lunar disc. The moon
        // does not pulse; only the stars twinkle.
        screenPaint.alpha = (255f * strength * glowScale).roundToInt().coerceIn(0, 255)
        screenPaint.shader = moonGlowOuterShader
        canvas.drawCircle(moonX, moonY, MOON_GLOW_RADIUS_DP * density, screenPaint)
        screenPaint.shader = moonCoronaShader
        canvas.drawCircle(moonX, moonY, MOON_CORONA_RADIUS_DP * density, screenPaint)
        screenPaint.shader = null
        screenPaint.alpha = 255

        val moonBmp = moonDiscBitmap
        if (moonBmp != null && !moonBmp.isRecycled) {
            val halfMoon = 20f * density
            drawRect.set(moonX - halfMoon, moonY - halfMoon, moonX + halfMoon, moonY + halfMoon)
            bitmapPaint.alpha = (255f * moonDiscAlphaScale * strength).roundToInt().coerceIn(0, 255)
            canvas.drawBitmap(moonBmp, null, drawRect, bitmapPaint)
            bitmapPaint.alpha = 255
        }
    }

    /**
     * Now and then a meteor: in each [METEOR_SLOT_SECONDS] slot there is a chance of one short
     * streak that crosses part of the upper sky, brightening and fading as it burns up.
     */
    private fun drawShootingStar(
        canvas: Canvas,
        width: Int,
        height: Int,
        t: Float,
        strength: Float,
        slotSeconds: Float = METEOR_SLOT_SECONDS,
        chance: Float = METEOR_CHANCE,
        /** Separates the random draws of several lanes. */
        salt: Int = 0,
        /** Shower meteors all point away from one radiant, as their trails do in the real sky. */
        fromRadiant: Boolean = false
    ) {
        val needle = rainNeedleDayBitmap ?: return
        if (needle.isRecycled) return
        val slot = floor(t / slotSeconds).toInt()
        val seed = slot + salt * 100_003
        if (pseudoRand(seed, 811) > chance) return
        val start = 0.8f + pseudoRand(seed, 823) * (slotSeconds - 0.8f - METEOR_SECONDS).coerceAtLeast(0f)
        val age = t - slot * slotSeconds - start
        if (age < 0f || age > METEOR_SECONDS) return

        val k = age / METEOR_SECONDS
        val startX = width * (0.18f + 0.64f * pseudoRand(seed, 881))
        val startY = height * (0.05f + 0.20f * pseudoRand(seed, 887))
        val thetaDeg = if (fromRadiant) {
            Math.toDegrees(
                kotlin.math.atan2((startY - height * METEOR_RADIANT_Y).toDouble(), (startX - width * METEOR_RADIANT_X).toDouble())
            ).toFloat()
        } else {
            val descentDeg = 22f + pseudoRand(seed, 877) * 18f
            if (pseudoRand(seed, 857) < 0.5f) descentDeg else 180f - descentDeg
        }
        val theta = Math.toRadians(thetaDeg.toDouble())
        val travel = width * 0.45f
        val headX = startX + cos(theta).toFloat() * travel * k
        val headY = startY + sin(theta).toFloat() * travel * k
        val fade = sin(PI * k).toFloat()
        val alpha = (255f * fade * strength).roundToInt().coerceIn(0, 255)
        if (alpha <= 2) return

        // The trail grows quickly, then stays: the head leads, the tail fades into the sky
        val trail = density * 90f * (k * 4f).coerceAtMost(1f)
        val streakW = density * 1.6f
        drawMatrix.reset()
        drawMatrix.setScale(streakW / needle.width, trail / needle.height)
        drawMatrix.postTranslate(-streakW * 0.5f, -trail)
        drawMatrix.postRotate(thetaDeg - 90f)
        drawMatrix.postTranslate(headX, headY)
        screenPaint.alpha = alpha
        canvas.drawBitmap(needle, drawMatrix, screenPaint)
        screenPaint.alpha = 255
    }

    private fun drawCloudLayers(
        canvas: Canvas,
        width: Int,
        height: Int,
        t: Float,
        layers: List<CloudLayerSpec>,
        alphaScale: Float,
        isDaylight: Boolean,
        driftScale: Float,
        /** Current lightning brightness (0..1); lights each cloud layer from inside. */
        flash: Float = 0f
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
            val flashAlpha = (255f * layer.opacity * alphaScale * flash * 0.9f).roundToInt().coerceIn(0, 255)
            if (layer.flipHorizontal) {
                canvas.save()
                canvas.scale(-1f, 1f, drawRect.centerX(), drawRect.centerY())
            }
            canvas.drawBitmap(bmp, null, drawRect, bitmapPaint)
            if (frameSilverLining > 0.02f) drawSilverLining(canvas, bmp, layer, alphaScale)
            if (flashAlpha > 4) {
                // The cloud's own shape in flash white, screened on top: it glows where it is
                // dense while its edges stay soft
                cloudFlashPaint.alpha = flashAlpha
                canvas.drawBitmap(bmp, null, drawRect, cloudFlashPaint)
            }
            if (layer.flipHorizontal) canvas.restore()
        }
        bitmapPaint.alpha = 255
        cloudFlashPaint.alpha = 255
    }

    /**
     * Draws the first [count] drops of [RAIN_DROPS] whose tier is in [tierMask]. Each fall of a
     * drop picks a fresh lane, so the loop never visibly repeats. A near or mid drop whose head
     * reaches [groundY], the bottom edge of the screen, throws up a small splash there while the
     * rest of its streak runs out of the screen.
     */
    private fun drawRainParticles(
        canvas: Canvas,
        width: Int,
        height: Int,
        t: Float,
        count: Int,
        tierMask: Int,
        speedScale: Float,
        slantDeg: Float,
        alphaScale: Float,
        isDaylight: Boolean,
        groundY: Float
    ) {
        val needle = if (isDaylight) rainNeedleDayBitmap else rainNeedleNightBitmap
        if (needle == null || needle.isRecycled || count <= 0) return
        val splash = (if (isDaylight) rainSplashDayBitmap else rainSplashNightBitmap)
            ?.takeUnless { it.isRecycled }

        val slantRad = Math.toRadians(slantDeg.toDouble()).toFloat()
        val sinSlant = sin(slantRad)
        val cosSlant = cos(slantRad)
        val travelY = height * 1.24f
        val travelX = -travelY * sinSlant
        val spawnSpanX = width * 1.16f + abs(travelX)
        val startBaseX = -width * 0.04f + if (travelX > 0f) -travelX else 0f
        val startY = -height * 0.12f
        val speed = speedScale.coerceAtLeast(0.4f)
        // Faster rain leaves longer motion streaks, drizzle shorter ones
        val lengthScale = speed.coerceIn(0.75f, 1.25f)

        val endIndex = count.coerceAtMost(RAIN_DROPS.size)
        for (i in 0 until endIndex) {
            val drop = RAIN_DROPS[i]
            if (((1 shl drop.tier) and tierMask) == 0) continue

            val dur = drop.durationSec / speed
            val cycles = t / dur + drop.phase
            val fall = floor(cycles)
            val progress = cycles - fall
            val fallSeed = i + fall.toInt() * 7919

            val startX = startBaseX + pseudoRand(fallSeed, 101) * spawnSpanX
            val targetW = drop.widthDp * density
            val targetH = drop.lengthDp * density * lengthScale
            val dropAlpha = drop.baseAlpha * alphaScale

            if (splash != null && drop.splashChance > 0f) {
                // Counted from the landing, not from the fall: a splash outlives its streak and is
                // still fading when the same drop has already started its next fall
                val landProgress = (groundY - targetH * cosSlant - startY) / travelY
                val landings = cycles - landProgress
                val landedFall = floor(landings)
                val age = (landings - landedFall) * dur
                val landedSeed = i + landedFall.toInt() * 7919
                if (age < RAIN_SPLASH_SECONDS && pseudoRand(landedSeed, 409) < drop.splashChance) {
                    val landX = startBaseX + pseudoRand(landedSeed, 101) * spawnSpanX +
                        travelX * landProgress - targetH * sinSlant
                    drawRainSplash(
                        canvas = canvas,
                        glow = splash,
                        x = landX,
                        groundY = groundY,
                        k = age / RAIN_SPLASH_SECONDS,
                        near = drop.tier == RAIN_TIER_NEAR,
                        lean = -sinSlant,
                        seed = landedSeed,
                        alphaScale = dropAlpha,
                        isDaylight = isDaylight
                    )
                }
            }

            // Quick fade-in at the top; streaks fade out once their head is below the screen
            val env = when {
                progress < 0.08f -> progress / 0.08f
                progress > 0.88f -> ((1f - progress) / 0.12f).coerceAtLeast(0f)
                else -> 1f
            }
            val alpha = (dropAlpha * env * 255f).roundToInt().coerceIn(0, 255)
            if (alpha <= 2) continue

            val x = startX + travelX * progress
            val y = startY + travelY * progress
            if (y + targetH < -16f || y - targetH > height + 16f || x + targetH < -16f || x - targetH > width + 16f) {
                continue
            }

            drawMatrix.reset()
            drawMatrix.setScale(targetW / needle.width.toFloat(), targetH / needle.height.toFloat())
            drawMatrix.postRotate(slantDeg)
            drawMatrix.postTranslate(x, y)

            rainPaint.alpha = alpha
            canvas.drawBitmap(needle, drawMatrix, rainPaint)
        }
        rainPaint.alpha = 255
    }

    /**
     * One splash at [k] (0..1) of its life, seen exactly from the side as if the screen edge were a
     * ledge: a brief glow where the drop hits and a few droplets on their own arcs. Nothing lies
     * flat on a ground plane, so it fits a wallpaper of any perspective. [lean] (-1..1) carries the
     * droplets along with the wind.
     */
    private fun drawRainSplash(
        canvas: Canvas,
        glow: Bitmap,
        x: Float,
        groundY: Float,
        k: Float,
        near: Boolean,
        lean: Float,
        seed: Int,
        alphaScale: Float,
        isDaylight: Boolean
    ) {
        val strength = alphaScale * RAIN_SPLASH_ALPHA
        val size = density * (if (near) 11f else 7.5f) * (0.75f + 0.5f * pseudoRand(seed, 433))

        if (k < RAIN_SPLASH_GLOW_END) {
            val glowAlpha = (strength * 0.7f * (1f - k / RAIN_SPLASH_GLOW_END) * 255f).roundToInt().coerceIn(0, 255)
            if (glowAlpha > 2) {
                drawRect.set(x - size * 0.4f, groundY - size * 0.3f, x + size * 0.4f, groundY)
                rainPaint.alpha = glowAlpha
                canvas.drawBitmap(glow, null, drawRect, rainPaint)
            }
        }

        val droplets = (if (near) 3 else 2) + (if (pseudoRand(seed, 457) < 0.5f) 1 else 0)
        for (j in 0 until droplets) {
            // All droplets share one gravity: a shorter flight is also a lower one
            val flight = 0.55f + 0.45f * pseudoRand(seed, 461 + j * 31)
            val f = k / flight
            if (f >= 1f) continue
            val alpha = (strength * (1f - f * f) * 255f).roundToInt().coerceIn(0, 255)
            if (alpha <= 2) continue
            // Fanned out over both sides, each a little off its even spacing
            val fan = ((j + pseudoRand(seed, 467 + j * 31)) / droplets) * 2f - 1f
            val dropletX = x + size * (0.7f * fan + 1.2f * lean) * k
            val dropletY = groundY - size * flight * flight * 4f * f * (1f - f)
            val radius = density * (if (near) 0.75f else 0.5f) * (0.7f + 0.6f * pseudoRand(seed, 479 + j * 31))
            rainPaint.color = if (isDaylight) RAIN_SPLASH_DAY_COLOR else RAIN_SPLASH_NIGHT_COLOR
            rainPaint.alpha = alpha
            canvas.drawCircle(dropletX, dropletY, radius, rainPaint)
        }
    }

    /**
     * Draws the first [count] drops of [GLASS_DROPS]: beads of water on the screen glass. Each
     * life of a drop picks a fresh spot, beads up quickly, sits for a while and then either
     * evaporates or grows heavy and runs down the glass, stretching as it speeds up.
     */
    private fun drawGlassDrops(
        canvas: Canvas,
        width: Int,
        height: Int,
        t: Float,
        count: Int,
        alphaScale: Float,
        isDaylight: Boolean,
        drying: Boolean = false
    ) {
        if (count <= 0) return
        val nightScale = (if (isDaylight) 1f else 0.78f) * (if (drying) DRYING_DROP_OPACITY else 1f)
        val endIndex = count.coerceAtMost(GLASS_DROPS.size)
        for (i in 0 until endIndex) {
            val drop = GLASS_DROPS[i]
            val cycles = t / drop.lifeSec + drop.phase
            val life = floor(cycles)
            val p = cycles - life
            val seed = i * 131 + life.toInt() * 104729

            val baseX = width * (0.02f + 0.96f * pseudoRand(seed, 503))
            val baseY = height * (0.02f + 0.94f * pseudoRand(seed, 521))
            val sizePx = drop.sizeDp * density * (0.8f + 0.4f * pseudoRand(seed, 547)) *
                (if (drying) DRYING_DROP_SIZE else 1f)
            val runs = !drying && pseudoRand(seed, 563) < drop.runChance
            val shape = (pseudoRand(seed, 577) * GLASS_DROP_SHAPES).toInt().coerceIn(0, GLASS_DROP_SHAPES - 1)
            val bmp = glassDropBitmaps[shape]
            if (bmp == null || bmp.isRecycled) continue
            // Every life gets its own proportions and may be mirrored (the light stays below)
            val aspectX = drop.aspectX * (0.85f + 0.30f * pseudoRand(seed, 587))
            val aspectY = drop.aspectY * (0.85f + 0.30f * pseudoRand(seed, 593))
            val mirror = pseudoRand(seed, 599) < 0.5f

            // Beads up with a small overshoot, then holds its shape
            val grow = (p / 0.05f).coerceIn(0f, 1f)
            var scale = if (grow < 1f) 0.55f + 0.55f * grow - 0.10f * grow * grow else 1f
            var stretchY = 1f
            var x = baseX
            var y = baseY
            var env = grow
            if (runs && p > drop.runStart) {
                // Gravity wins: the drop accelerates down, narrows and leaves the screen or thins out
                val s = (p - drop.runStart) / (1f - drop.runStart)
                val travel = height * drop.runDistFrac * s * s
                y += travel
                x += sin(s * 9f + drop.phase * 6.283f) * density * 1.6f * s
                stretchY = 1f + 0.55f * s.coerceAtMost(1f)
                scale *= 1f - 0.25f * s
                env *= (1f - s * s).coerceAtLeast(0f)
            } else if (!runs && p > 0.80f) {
                // Evaporates: shrinks a little while it fades
                val s = (p - 0.80f) / 0.20f
                env *= 1f - s
                scale *= 1f - 0.2f * s
            }
            val alpha = (drop.opacity * env * alphaScale * nightScale * 255f).roundToInt().coerceIn(0, 255)
            if (alpha <= 2) continue

            val halfW = sizePx * 0.5f * scale * aspectX
            val halfH = sizePx * 0.5f * scale * aspectY * stretchY
            if (y - halfH > height || x + halfW < 0f || x - halfW > width) continue
            drawGlassBead(canvas, shape, x, y, halfW, halfH, mirror, alpha)
        }
        particlePaint.alpha = 255
    }

    /**
     * One bead of water on the glass at ([x], [y]): first the lens (the scene behind it, shrunk
     * and upside down), then the bead texture (body, darker upper edge, glint) over it.
     */
    private fun drawGlassBead(
        canvas: Canvas,
        shape: Int,
        x: Float,
        y: Float,
        halfW: Float,
        halfH: Float,
        mirror: Boolean,
        alpha: Int
    ) {
        val bmp = glassDropBitmaps[shape] ?: return
        if (bmp.isRecycled) return
        drawMatrix.setScale(
            (if (mirror) -2f else 2f) * halfW / bmp.width,
            2f * halfH / bmp.height,
            bmp.width * 0.5f,
            bmp.height * 0.5f
        )
        drawMatrix.postTranslate(x - bmp.width * 0.5f, y - bmp.height * 0.5f)
        drawLens(canvas, shape, x, y, halfH, alpha)
        particlePaint.alpha = alpha
        canvas.drawBitmap(bmp, drawMatrix, particlePaint)
    }

    /**
     * The image inside a bead, drawn through its outline with [drawMatrix] (set for the bead).
     * A drop is a tiny lens: it shows a wide patch of the scene a little above it, shrunk by
     * [LENS_FIELD] and turned upside down. Read from the viewport wallpaper, with the light the
     * subject gets (weather light and light-phase veil), so it matches the scene around it.
     * Skipped without a settled viewport bitmap (during a pinch, or without a wallpaper).
     */
    private fun drawLens(canvas: Canvas, shape: Int, x: Float, y: Float, halfH: Float, alpha: Int) {
        val outline = glassDropOutlines[shape] ?: return
        if (overrideTransformActive) return
        val viewport = viewportWallpaperBitmap?.takeUnless { it.isRecycled } ?: return
        val scene = lensScene?.takeUnless { it.isRecycled }
        val shader = if (scene != null) {
            lensSceneShaders[lensSceneIndex] ?: return
        } else {
            if (lensSource !== viewport) {
                lensShader = BitmapShader(viewport, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                lensSource = viewport
            }
            lensShader ?: return
        }
        if (!drawMatrix.invert(drawMatrixInverse)) return
        // Scene bitmap -> screen size, then around the looked-at spot, shrunk and inverted onto
        // the bead
        if (scene != null) {
            lensLocalMatrix.setScale(1f / LENS_SCENE_SCALE, 1f / LENS_SCENE_SCALE)
        } else {
            lensLocalMatrix.reset()
        }
        lensCanvasMatrix.setTranslate(-x, -(y - halfH * LENS_LOOK_UP))
        lensCanvasMatrix.postScale(-1f / LENS_FIELD, -1f / LENS_FIELD)
        lensCanvasMatrix.postTranslate(x, y)
        lensLocalMatrix.postConcat(lensCanvasMatrix)
        // The outline is drawn in the bead texture's coordinates, so is the shader
        lensLocalMatrix.postConcat(drawMatrixInverse)
        shader.setLocalMatrix(lensLocalMatrix)
        lensPaint.shader = shader
        // The scene already has the light the wallpaper got; the plain wallpaper gets it here
        lensPaint.colorFilter = if (scene != null) null else cutoutPaint(frameLightPhase, filtered = true).colorFilter
        lensPaint.alpha = (alpha * LENS_OPACITY).roundToInt().coerceIn(0, 255)
        canvas.save()
        canvas.concat(drawMatrix)
        canvas.drawPath(outline, lensPaint)
        canvas.restore()
    }

    /**
     * Redraws the scene the beads show ([lensSceneBitmaps]) when it is older than
     * [LENS_SCENE_INTERVAL_SEC], every frame while lightning lights the clouds, and when the
     * viewport wallpaper changes: the lit wallpaper, the night tint and the clouds with the
     * frame's parallax sway, as the frame draws them behind the subject. Returns null (the lens
     * then reads the plain wallpaper) during a pinch or without a viewport wallpaper.
     */
    private fun refreshLensScene(
        width: Int,
        height: Int,
        t: Float,
        effectType: WeatherEffectType,
        profile: EffectRenderProfile,
        cloudAlpha: Float,
        isDaylight: Boolean,
        flash: Float,
        nightAmbienceAlpha: Int,
        pxScale: Float,
        pxTx: Float,
        pxTy: Float
    ): Bitmap? {
        if (overrideTransformActive) return null
        val viewport = viewportWallpaperBitmap?.takeUnless { it.isRecycled } ?: return null
        val current = lensScene?.takeUnless { it.isRecycled }
        val age = t - lensSceneTime
        if (current != null &&
            lensSceneViewport === viewport &&
            age >= 0f &&
            age < LENS_SCENE_INTERVAL_SEC &&
            flash < 0.02f &&
            lensSceneFlash < 0.02f &&
            lensSceneWeatherLightStep == frameWeatherLightStep &&
            lensSceneLightPhase == frameLightPhase &&
            lensSceneIsDaylight == isDaylight &&
            lensSceneCloudAlpha == cloudAlpha &&
            lensSceneEffectType == effectType
        ) {
            return current
        }

        val w = ceil(width * LENS_SCENE_SCALE).toInt().coerceAtLeast(1)
        val h = ceil(height * LENS_SCENE_SCALE).toInt().coerceAtLeast(1)
        val index = (lensSceneIndex + 1) % lensSceneBitmaps.size
        var bmp = lensSceneBitmaps[index]
        if (bmp == null || bmp.isRecycled || bmp.width != w || bmp.height != h) {
            // A replaced buffer is only dropped: an earlier frame may still read it
            bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            lensSceneBitmaps[index] = bmp
            lensSceneShaders[index] = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        // Also marks the pixels as changed, so the hardware canvas uploads them again
        bmp.eraseColor(Color.BLACK)
        val c = lensSceneCanvas
        c.setBitmap(bmp)
        c.save()
        c.scale(w / width.toFloat(), h / height.toFloat())
        c.drawBitmap(viewport, 0f, 0f, cutoutPaint(frameLightPhase, filtered = true))
        if (nightAmbienceAlpha > 0) {
            shapePaint.shader = nightSkyAmbienceShader
            shapePaint.alpha = nightAmbienceAlpha
            c.drawRect(0f, 0f, width.toFloat(), height * NIGHT_AMBIENCE_END, shapePaint)
            shapePaint.shader = null
            shapePaint.alpha = 255
        }
        c.translate(width * 0.5f + pxTx, height * 0.5f + pxTy)
        c.scale(pxScale, pxScale)
        c.translate(-width * 0.5f, -height * 0.5f)
        drawCloudLayers(
            canvas = c,
            width = width,
            height = height,
            t = t,
            layers = profile.cloudLayers,
            alphaScale = cloudAlpha,
            isDaylight = isDaylight,
            driftScale = profile.cloudDriftScale,
            flash = flash
        )
        c.restore()
        c.setBitmap(null)

        lensSceneIndex = index
        lensSceneViewport = viewport
        lensSceneTime = t
        lensSceneFlash = flash
        lensSceneWeatherLightStep = frameWeatherLightStep
        lensSceneLightPhase = frameLightPhase
        lensSceneIsDaylight = isDaylight
        lensSceneCloudAlpha = cloudAlpha
        lensSceneEffectType = effectType
        return bmp
    }

    /**
     * Snowflakes landing on the glass: each one sticks as a soft, fluffy clump of snow, sits for
     * a while, then melts from its thin edges inwards into a little bead that dries up. Uses the bead timings of
     * [GLASS_DROPS] with their own lanes.
     */
    private fun drawGlassFlakes(
        canvas: Canvas,
        width: Int,
        height: Int,
        t: Float,
        count: Int,
        alphaScale: Float,
        isDaylight: Boolean
    ) {
        if (count <= 0) return
        val nightScale = if (isDaylight) 1f else 0.78f
        val endIndex = count.coerceAtMost(GLASS_DROPS.size)
        for (i in 0 until endIndex) {
            val spec = GLASS_DROPS[i]
            val cycles = t / (spec.lifeSec * 1.15f) + spec.phase * 0.73f
            val life = floor(cycles)
            val p = cycles - life
            val seed = i * 389 + life.toInt() * 7333
            val x = width * (0.03f + 0.94f * pseudoRand(seed, 811))
            val y = height * (0.03f + 0.92f * pseudoRand(seed, 823))
            val sizePx = (GLASS_FLAKE_MIN_DP + GLASS_FLAKE_RANGE_DP * pseudoRand(seed, 829)) * density
            val clump = glassFlakeBitmaps[(pseudoRand(seed, 859) * GLASS_FLAKE_SHAPES).toInt().coerceIn(0, GLASS_FLAKE_SHAPES - 1)]
            if (clump == null || clump.isRecycled) continue

            val appear = (p / 0.05f).coerceIn(0f, 1f)
            val melt = CloudBitmapBaker.smoothstep(0.50f, 0.75f, p)
            val clumpAlpha = (appear * (1f - melt) * alphaScale * nightScale * 255f).roundToInt().coerceIn(0, 255)
            if (clumpAlpha > 2) {
                // Lands with a little squash, shrinks as it melts; any rotation, slightly uneven
                val scale = (0.85f + 0.15f * appear) * (1f - 0.4f * melt) * sizePx / clump.width
                val stretch = 0.85f + 0.3f * pseudoRand(seed, 863)
                drawMatrix.setScale(scale * stretch, scale / stretch, clump.width * 0.5f, clump.height * 0.5f)
                drawMatrix.postRotate(pseudoRand(seed, 839) * 360f, clump.width * 0.5f, clump.height * 0.5f)
                drawMatrix.postTranslate(x - clump.width * 0.5f, y - clump.height * 0.5f)
                particlePaint.alpha = clumpAlpha
                canvas.drawBitmap(clump, drawMatrix, particlePaint)
            }
            // The melt water: a small bead growing as the clump goes, drying up at the end
            val dry = 1f - CloudBitmapBaker.smoothstep(0.86f, 1f, p)
            val beadAlpha = (melt * dry * 0.85f * alphaScale * nightScale * 255f).roundToInt().coerceIn(0, 255)
            if (beadAlpha > 2) {
                val shape = (pseudoRand(seed, 853) * GLASS_DROP_SHAPES).toInt().coerceIn(0, GLASS_DROP_SHAPES - 1)
                val r = sizePx * 0.18f * (0.6f + 0.4f * melt)
                drawGlassBead(canvas, shape, x, y, r, r * 1.05f, mirror = false, alpha = beadAlpha)
            }
        }
        particlePaint.alpha = 255
    }

    /**
     * A wet snow clump stuck to the glass, as real flakes look up close: several soft lobes
     * clumped together, a dense white middle and thin, fibrous, see-through edges, a little
     * shadowed on its lower side. [shape] seeds the lobes.
     */
    private fun bakeGlassFlakeBitmap(shape: Int): Bitmap {
        val size = 64
        val lobes = 5 + (pseudoRand(shape, 901) * 4f).toInt()
        val lx = FloatArray(lobes)
        val ly = FloatArray(lobes)
        val lr = FloatArray(lobes)
        for (k in 0 until lobes) {
            val ang = pseudoRand(shape * 17 + k, 907) * 6.2831855f
            // Kept within the middle of the texture, so the soft edges fade out before its border
            val dist = if (k == 0) 0f else 0.06f + 0.10f * pseudoRand(shape * 17 + k, 911)
            lx[k] = 0.5f + cos(ang) * dist
            ly[k] = 0.5f + sin(ang) * dist
            lr[k] = if (k == 0) 0.15f else 0.07f + 0.06f * pseudoRand(shape * 17 + k, 919)
        }
        val pixels = IntArray(size * size)
        for (y in 0 until size) {
            val ny = (y + 0.5f) / size
            for (x in 0 until size) {
                val nx = (x + 0.5f) / size
                var dens = 0f
                for (k in 0 until lobes) {
                    val dx = (nx - lx[k]) / lr[k]
                    val dy = (ny - ly[k]) / lr[k]
                    dens += exp(-(dx * dx + dy * dy))
                }
                // Fibrous edges: fine noise frays the outline and thins it out
                val fibres = CloudBitmapBaker.fbm2d(nx * 18f + shape * 3.1f, ny * 18f, seed = 929, octaves = 4)
                val body = dens * (0.75f + 0.5f * fibres)
                val a = CloudBitmapBaker.smoothstep(0.30f, 0.95f, body)
                if (a <= 0.01f) continue
                // Dense middle nearly opaque and white, thin parts see-through and cooler
                val core = CloudBitmapBaker.smoothstep(0.8f, 1.6f, body)
                val shadow = CloudBitmapBaker.smoothstep(0.45f, 0.85f, ny) * 0.10f
                val lum = (0.90f + 0.10f * core - shadow).coerceIn(0f, 1f)
                val r = (244f * lum).roundToInt().coerceIn(0, 255)
                val g = (248f * lum).roundToInt().coerceIn(0, 255)
                val b = (255f * (lum * 0.97f + 0.03f)).roundToInt().coerceIn(0, 255)
                val alpha = a * (0.55f + 0.40f * core)
                pixels[y * size + x] = Color.argb((alpha * 255f).roundToInt().coerceIn(0, 255), r, g, b)
            }
        }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
    }

    /**
     * Draws the first [count] flakes of [SNOW_FLAKES] whose tier is in [tierMask]. Near flakes
     * are large and very soft (out of focus), mid and far flakes smaller, softly round and
     * brighter in the middle. Every fall picks a fresh lane, and wind carries all of them
     * sideways by [windFrac] of the width.
     */
    private fun drawSnowParticles(
        canvas: Canvas,
        width: Int,
        height: Int,
        t: Float,
        count: Int,
        tierMask: Int,
        windFrac: Float,
        alphaScale: Float,
        isDaylight: Boolean
    ) {
        val flakeBmp = (if (isDaylight) snowFlakeDayBitmap else snowFlakeNightBitmap)
            ?.takeUnless { it.isRecycled } ?: return
        val bokehBmp = (if (isDaylight) snowBokehDayBitmap else snowBokehNightBitmap)
            ?.takeUnless { it.isRecycled } ?: flakeBmp
        if (count <= 0) return

        val windPx = windFrac * width
        // Wider spawn span on the upwind side, so drifting flakes still cover the whole screen
        val spawnLeft = -width * 0.06f - windPx.coerceAtLeast(0f)
        val spawnSpan = width * 1.12f + abs(windPx)
        val endIndex = count.coerceAtMost(SNOW_FLAKES.size)

        for (i in 0 until endIndex) {
            val flake = SNOW_FLAKES[i]
            if (((1 shl flake.tier) and tierMask) == 0) continue

            val cycles = t / flake.durationSec + flake.phase
            val fall = floor(cycles)
            val progress = cycles - fall
            val env = when {
                progress < 0.10f -> progress / 0.10f
                progress > 0.88f -> ((1f - progress) / 0.12f).coerceAtLeast(0f)
                else -> 1f
            }
            val alpha = (flake.opacity * env * alphaScale * 255f).roundToInt().coerceIn(0, 255)
            if (alpha <= 2) continue

            val fallSeed = i + fall.toInt() * 7919
            val swayPhase = progress * flake.swayCycles * 2.0 * PI + flake.phase * 6.28
            val sway = sin(swayPhase).toFloat() * flake.swayDp * density
            val x = spawnLeft + pseudoRand(fallSeed, 223) * spawnSpan + windPx * progress + sway
            val y = -height * 0.08f + height * 1.18f * progress
            val half = flake.sizeDp * density * 0.5f
            if (y + half < 0f || y - half > height || x + half < 0f || x - half > width) {
                continue
            }

            drawRect.set(x - half, y - half, x + half, y + half)
            particlePaint.alpha = alpha
            canvas.drawBitmap(if (flake.tier == SNOW_TIER_NEAR) bokehBmp else flakeBmp, null, drawRect, particlePaint)
        }
        particlePaint.alpha = 255
    }

    /** Sheet-lightning brightness (0..1) at [t]: a double pulse at a random point of each cycle. */
    private fun lightningFlicker(t: Float): Float {
        val cycleLen = LIGHTNING_CYCLE_SECONDS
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
        return if (flicker <= 0.01f) 0f else flicker
    }

    /** Subtle, natural sheet-lightning flash across the screen (stronger contrast at night). */
    private fun drawLightningFlash(
        canvas: Canvas,
        width: Int,
        height: Int,
        t: Float,
        flicker: Float,
        alphaScale: Float,
        isDaylight: Boolean
    ) {
        val cycleIdx = (t / LIGHTNING_CYCLE_SECONDS).toInt()
        val shiftX = (pseudoRand(cycleIdx, 733) - 0.5f) * width * 0.45f
        val flashGain = if (isDaylight) 0.66f else 0.88f
        canvas.save()
        canvas.translate(shiftX, 0f)
        shapePaint.shader = lightningFlashShader
        shapePaint.alpha = (flicker * flashGain * alphaScale * 255f).roundToInt().coerceIn(0, 255)
        canvas.drawRect(-shiftX, 0f, width.toFloat() - shiftX, height.toFloat(), shapePaint)
        canvas.restore()
        shapePaint.shader = null
    }

    private fun drawFogLayers(
        canvas: Canvas,
        width: Int,
        height: Int,
        t: Float,
        /** Which of the (at most four, top to bottom) fog banks to draw. */
        bands: IntRange,
        /** Share of the full-screen haze veil drawn with these banks. */
        hazeScale: Float,
        alphaScale: Float,
        isDaylight: Boolean
    ) {
        if (alphaScale <= 0.005f) return

        // Soft full-screen atmospheric mist veil (clean & ethereal, no blotchy clouds)
        if (hazeScale > 0f) {
            shapePaint.shader = if (isDaylight) fogHazeDayShader else fogHazeNightShader
            shapePaint.alpha = (255f * alphaScale * hazeScale).roundToInt().coerceIn(0, 255)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), shapePaint)
            shapePaint.shader = null
        }

        val fogW = width * 1.75f
        val fogH = height * 0.38f

        for (i in bands) {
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
        loadMask: Boolean,
        version: Long
    ) {
        if (version != cachedWallpaperVersion) {
            val nowNs = clockNs()
            if (version == failedWallpaperVersion &&
                (failedWallpaperRetries >= MAX_WALLPAPER_LOAD_RETRIES || nowNs < failedWallpaperRetryAtNs)
            ) {
                return
            }
            if (version != failedWallpaperVersion) {
                failedWallpaperVersion = Long.MIN_VALUE
                failedWallpaperRetries = 0
                failedWallpaperRetryAtNs = 0L
            }
            cachedWallpaperVersion = if (version == -1L) -2L else -1L
            cutoutEvaluatedForCurrentWallpaper = false
            invalidateViewportCache()

            // Previous frames may still be rendering on a hardware canvas: drop, never recycle
            rawWallpaperBitmap = null
            rawSubjectCutoutBitmap = null
            rawCutoutOffsetX = 0
            rawCutoutOffsetY = 0
            hasSubjectCutout = false

            if (wallpaperPath.isNullOrBlank()) {
                cachedWallpaperVersion = version
                return
            }
            val rawWallpaper = storage.loadBitmap(wallpaperPath)
            if (rawWallpaper == null) {
                failedWallpaperVersion = version
                failedWallpaperRetries++
                failedWallpaperRetryAtNs = nowNs + WALLPAPER_LOAD_RETRY_DELAY_NS
                return
            }
            failedWallpaperVersion = Long.MIN_VALUE
            failedWallpaperRetries = 0
            failedWallpaperRetryAtNs = 0L
            rawWallpaperBitmap = rawWallpaper
            cachedWallpaperVersion = version
        }

        val rawWallpaper = rawWallpaperBitmap ?: return
        if (rawWallpaper.isRecycled) return
        if (loadMask && hasSubjectMask && !cutoutEvaluatedForCurrentWallpaper) {
            cutoutEvaluatedForCurrentWallpaper = true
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

    /**
     * Puts the sky where the settled photo would be, so everything that reads the viewport
     * wallpaper (weather light, the lens in the drops) works on it unchanged.
     */
    private fun ensureSkyViewport(width: Int, height: Int, palette: SkyPalette) {
        val current = viewportWallpaperBitmap
        if (current != null && !current.isRecycled && vpSkyPalette == palette &&
            vpCacheW == width && vpCacheH == height
        ) {
            return
        }
        // The old bitmap is only dropped: earlier hardware-canvas frames may still read it
        invalidateViewportCache()
        viewportWallpaperBitmap = bakeSkyBitmap(width, height, palette)
        vpSkyPalette = palette
        vpCacheW = width
        vpCacheH = height
    }

    /** The sky's gradient with a faint grain, which breaks up the bands of long, dark gradients. */
    private fun bakeSkyBitmap(width: Int, height: Int, palette: SkyPalette): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bitmap)
        val paint = Paint(Paint.DITHER_FLAG)
        paint.shader = LinearGradient(
            0f, 0f, 0f, height.toFloat(), palette.colors(), null, Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)

        // Fixed seed: the still frame and the clip must show the same grain
        val random = java.util.Random(SKY_GRAIN_SEED)
        val grain = IntArray(SKY_GRAIN_TILE_PX * SKY_GRAIN_TILE_PX) {
            val tone = if (random.nextBoolean()) Color.WHITE else Color.BLACK
            (random.nextInt(SKY_GRAIN_MAX_ALPHA + 1) shl 24) or (tone and 0x00FFFFFF)
        }
        val tile = Bitmap.createBitmap(grain, SKY_GRAIN_TILE_PX, SKY_GRAIN_TILE_PX, Bitmap.Config.ARGB_8888)
        paint.shader = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        bitmap.setHasAlpha(false)
        return bitmap
    }

    /** [recycle] only when every frame was drawn on a software canvas (see [release]). */
    private fun invalidateViewportCache(recycle: Boolean = false) {
        if (recycle) {
            viewportWallpaperBitmap?.recycle()
            viewportCutoutBitmap?.recycle()
        }
        viewportWallpaperBitmap = null
        vpSkyPalette = null
        viewportCutoutBitmap = null
        vpCutoutOffscreen = false
        vpCacheW = 0
        vpCacheH = 0
        vpCacheVersion = -1L
        vpCacheScale = Float.NaN
        vpCacheOffX = Float.NaN
        vpCacheOffY = Float.NaN
    }

    private fun prepareEffectTextures(profile: EffectRenderProfile, isDaylight: Boolean) {
        if (profile.showSun) {
            prepareTexture(sunRayBitmap)
            if (profile.includeLensHalos) flareGhostBitmaps.forEach(::prepareTexture)
        }
        if (profile.showMoonAndStars) {
            ensureMoonDisc()
            prepareTexture(moonDiscBitmap)
            starBitmaps.forEach(::prepareTexture)
        }
        for (layer in profile.cloudLayers) {
            prepareTexture(getOrRequestCloudBitmap(layer.tone, isDaylight))
        }
        for (i in 0 until profile.fogBandCount.coerceAtMost(4)) {
            prepareTexture(getOrRequestFogBitmap(i % 2, isDaylight))
        }
        if (profile.rainCount > 0) {
            prepareTexture(if (isDaylight) rainNeedleDayBitmap else rainNeedleNightBitmap)
            prepareTexture(if (isDaylight) rainSplashDayBitmap else rainSplashNightBitmap)
        }
        if (profile.glassDropCount > 0 || profile.glassFlakeCount > 0) {
            glassDropBitmaps.forEach(::prepareTexture)
        }
        if (profile.glassFlakeCount > 0) glassFlakeBitmaps.forEach(::prepareTexture)
        if (profile.snowCount > 0 || profile.hailCount > 0) {
            prepareTexture(if (isDaylight) snowFlakeDayBitmap else snowFlakeNightBitmap)
            prepareTexture(if (isDaylight) snowBokehDayBitmap else snowBokehNightBitmap)
        }
    }

    /** Starts the asynchronous GPU upload of [bmp] once; a no-op for software canvases. */
    private fun prepareTexture(bmp: Bitmap?) {
        if (bmp == null || bmp.isRecycled) return
        if (preparedBitmaps.size > MAX_PREPARED_TEXTURES) preparedBitmaps.clear()
        if (preparedBitmaps.add(bmp)) bmp.prepareToDraw()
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
        levels: EffectLevels
    ): EffectRenderProfile {
        val cached = cachedProfile
        if (cached != null &&
            cachedProfileEffect == effectType &&
            cachedProfileDaylight == isDaylight &&
            cachedProfileIntensity == intensity &&
            cachedProfileLevels == levels
        ) {
            return cached
        }
        val fresh = profileFor(effectType, isDaylight, intensity, levels)
        cachedProfile = fresh
        cachedProfileEffect = effectType
        cachedProfileDaylight = isDaylight
        cachedProfileIntensity = intensity
        cachedProfileLevels = levels
        return fresh
    }

    private fun ensureParticleBitmaps() {
        if (rainNeedleDayBitmap == null || rainNeedleDayBitmap?.isRecycled == true) {
            rainNeedleDayBitmap = bakeRainNeedleBitmap(isDaylight = true)
        }
        if (rainNeedleNightBitmap == null || rainNeedleNightBitmap?.isRecycled == true) {
            rainNeedleNightBitmap = bakeRainNeedleBitmap(isDaylight = false)
        }
        if (rainSplashDayBitmap == null || rainSplashDayBitmap?.isRecycled == true) {
            rainSplashDayBitmap = bakeRainSplashBitmap(isDaylight = true)
        }
        if (rainSplashNightBitmap == null || rainSplashNightBitmap?.isRecycled == true) {
            rainSplashNightBitmap = bakeRainSplashBitmap(isDaylight = false)
        }
        for (shape in 0 until GLASS_DROP_SHAPES) {
            if (glassDropBitmaps[shape]?.isRecycled != false) {
                glassDropBitmaps[shape] = bakeGlassDropBitmap(shape)
            }
            if (glassDropOutlines[shape] == null) {
                glassDropOutlines[shape] = dropOutline(shape, GLASS_DROP_TEXTURE_PX)
            }
        }
        for (shape in 0 until GLASS_FLAKE_SHAPES) {
            if (glassFlakeBitmaps[shape]?.isRecycled != false) {
                glassFlakeBitmaps[shape] = bakeGlassFlakeBitmap(shape)
            }
        }

        if (snowFlakeDayBitmap == null || snowFlakeDayBitmap?.isRecycled == true) {
            snowFlakeDayBitmap = bakeSnowFlakeBitmap(isDaylight = true)
        }
        if (snowFlakeNightBitmap == null || snowFlakeNightBitmap?.isRecycled == true) {
            snowFlakeNightBitmap = bakeSnowFlakeBitmap(isDaylight = false)
        }
        if (snowBokehDayBitmap == null || snowBokehDayBitmap?.isRecycled == true) {
            snowBokehDayBitmap = bakeSnowBokehBitmap(isDaylight = true)
        }
        if (snowBokehNightBitmap == null || snowBokehNightBitmap?.isRecycled == true) {
            snowBokehNightBitmap = bakeSnowBokehBitmap(isDaylight = false)
        }

        for (tint in 0 until STAR_TINTS) {
            if (starBitmaps[tint]?.isRecycled != false) {
                starBitmaps[tint] = bakeStarBitmap(tint)
            }
        }

        if (sunRayBitmap == null || sunRayBitmap?.isRecycled == true) {
            sunRayBitmap = bakeSunRayBitmap(warmAlpha = 52)
        }
        for (style in 0 until FLARE_GHOST_STYLES) {
            if (flareGhostBitmaps[style]?.isRecycled != false) {
                flareGhostBitmaps[style] = bakeFlareGhostBitmap(style)
            }
        }
    }

    private fun ensureBackdropShaders(width: Int, height: Int) {
        if (backdropShaderW == width && backdropShaderH == height &&
            dayBackdropShader != null && nightBackdropShader != null
        ) {
            return
        }
        backdropShaderW = width
        backdropShaderH = height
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
    }

    private fun ensureCachedShaders(width: Int, height: Int) {
        if (shaderCacheW == width && shaderCacheH == height) return
        shaderCacheW = width
        shaderCacheH = height

        val minDim = minOf(width, height).toFloat()
        val maxDim = hypot(width.toFloat(), height.toFloat())

        ensureBackdropShaders(width, height)

        val sunX = width * SUN_BASE_X
        val sunY = height * SUN_BASE_Y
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

        val moonX = MOON_X_DP * density
        val moonY = MOON_Y_DP * density
        // Moonlight scattered by the air: a wide, faint, cool glow...
        moonGlowOuterShader = RadialGradient(
            moonX, moonY, MOON_GLOW_RADIUS_DP * density,
            intArrayOf(
                Color.argb(56, 200, 214, 240),
                Color.argb(20, 200, 214, 240),
                Color.argb(6, 200, 214, 240),
                Color.argb(0, 200, 214, 240)
            ),
            floatArrayOf(0f, 0.31f, 0.69f, 1f),
            Shader.TileMode.CLAMP
        )
        // ...and a tight corona that falls off fast, so it never reads as a flat disc
        moonCoronaShader = RadialGradient(
            moonX, moonY, MOON_CORONA_RADIUS_DP * density,
            intArrayOf(
                Color.argb(178, 236, 240, 250),
                Color.argb(92, 236, 240, 250),
                Color.argb(36, 236, 240, 250),
                Color.argb(10, 236, 240, 250),
                Color.argb(0, 236, 240, 250)
            ),
            floatArrayOf(0f, 0.30f, 0.46f, 0.71f, 1f),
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

    /**
     * A long, thin streak of motion blur: an even hairline that fades in from the top and out at
     * the bottom, with only a slightly brighter lower third, plus a barely visible 1 px fringe so
     * it stays smooth when scaled down. It is drawn with [rainPaint] (screen blending), so the
     * colour brightens the scene instead of veiling it; night streaks are simply darker.
     */
    private fun bakeRainNeedleBitmap(isDaylight: Boolean): Bitmap {
        val w = 8
        val h = 160
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = w * 0.5f

        val r = if (isDaylight) 214 else 150
        val g = if (isDaylight) 226 else 166
        val b = if (isDaylight) 244 else 200

        val fringePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                intArrayOf(
                    Color.argb(0, r, g, b),
                    Color.argb(16, r, g, b),
                    Color.argb(30, r, g, b),
                    Color.argb(0, r, g, b)
                ),
                floatArrayOf(0f, 0.35f, 0.80f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        c.drawRect(cx - 1.6f, 0f, cx + 1.6f, h.toFloat(), fringePaint)

        val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                intArrayOf(
                    Color.argb(0, r, g, b),
                    Color.argb(120, r, g, b),
                    Color.argb(170, r, g, b),
                    Color.argb(210, r, g, b),
                    Color.argb(0, r, g, b)
                ),
                floatArrayOf(0f, 0.22f, 0.60f, 0.86f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        c.drawRect(cx - 0.6f, 0f, cx + 0.6f, h.toFloat(), corePaint)
        return bmp
    }

    /**
     * Outline of bead [shape] in the coordinates of its [size]-px texture: a circle bent by a
     * few low-frequency waves, heavier towards the bottom. Shared by the texture and the lens.
     */
    private fun dropOutline(shape: Int, size: Int): Path {
        val cx = size * 0.5f
        val cy = size * 0.5f
        val rad = size * 0.5f - 4f
        // Outline: a circle bent by a few low-frequency waves, heavier towards the bottom
        val a2 = 0.05f + 0.07f * pseudoRand(shape, 701)
        val a3 = 0.03f + 0.06f * pseudoRand(shape, 709)
        val a4 = 0.02f * pseudoRand(shape, 719)
        val p2 = pseudoRand(shape, 727) * 6.283f
        val p3 = pseudoRand(shape, 733) * 6.283f
        val p4 = pseudoRand(shape, 739) * 6.283f
        val sag = 0.04f + 0.12f * pseudoRand(shape, 743)
        val outline = Path()
        val steps = 48
        for (k in 0..steps) {
            val ang = k * 6.2831855f / steps
            // sin(ang) > 0 is the lower half on a canvas
            val down = sin(ang).coerceAtLeast(0f)
            var r = 1f + a2 * sin(2f * ang + p2) + a3 * sin(3f * ang + p3) + a4 * sin(4f * ang + p4)
            r *= 1f + sag * down * down - sag * 0.35f
            val px = cx + cos(ang) * rad * r
            val py = cy + sin(ang) * rad * r * (1f + sag * 0.5f * down)
            if (k == 0) outline.moveTo(px, py) else outline.lineTo(px, py)
        }
        outline.close()
        // Fit the bent outline back into the texture, leaving room for the shadow
        val bounds = RectF()
        outline.computeBounds(bounds, true)
        val fit = (rad / max(
            max(cx - bounds.left, bounds.right - cx),
            max(cy - bounds.top, bounds.bottom - cy)
        )).coerceAtMost(1f)
        outline.transform(Matrix().apply { setScale(fit, fit, cx, cy) })
        return outline
    }

    /**
     * A bead of water on the screen glass, drawn with ordinary blending. [shape] seeds an
     * irregular outline (real beads are never round: some lean, some sag into a teardrop, some
     * have merged from two). Inside: a faint cool body that is denser towards its rim, a darker
     * upper edge, a soft glow low inside the bead where it focuses the sky (a drop works as a
     * lens and flips the light behind it) and a small specular glint.
     */
    private fun bakeGlassDropBitmap(shape: Int): Bitmap {
        val size = GLASS_DROP_TEXTURE_PX
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = size * 0.5f
        val cy = size * 0.5f
        val rad = size * 0.5f - 4f

        val outline = dropOutline(shape, size)

        // Soft contact shadow just below the bead
        c.save()
        c.translate(0f, 2.2f)
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(34, 4, 8, 18)
            maskFilter = android.graphics.BlurMaskFilter(2.5f, android.graphics.BlurMaskFilter.Blur.NORMAL)
        }
        c.drawPath(outline, shadowPaint)
        c.restore()

        c.save()
        c.clipPath(outline)
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx, cy + rad * 0.1f, rad * 1.15f,
                intArrayOf(
                    Color.argb(30, 196, 210, 232),
                    Color.argb(48, 168, 184, 210),
                    Color.argb(88, 112, 128, 156)
                ),
                floatArrayOf(0f, 0.62f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        c.drawRect(0f, 0f, size.toFloat(), size.toFloat(), bodyPaint)

        // Darker upper edge fading out towards the middle
        val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4f
            shader = LinearGradient(
                0f, cy - rad, 0f, cy + rad * 0.2f,
                Color.argb(64, 10, 16, 30),
                Color.argb(0, 10, 16, 30),
                Shader.TileMode.CLAMP
            )
        }
        c.drawPath(outline, edgePaint)

        // Focused sky: a soft, diffuse glow low inside the bead, no hard rim
        val glowCx = cx + (pseudoRand(shape, 751) - 0.5f) * rad * 0.3f
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                glowCx, cy + rad * 0.78f, rad * 0.62f,
                intArrayOf(Color.argb(70, 226, 236, 255), Color.argb(26, 226, 236, 255), Color.argb(0, 226, 236, 255)),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        c.drawRect(0f, 0f, size.toFloat(), size.toFloat(), glowPaint)
        c.restore()

        // Specular glint, upper left
        val gx = cx - rad * (0.28f + 0.16f * pseudoRand(shape, 757))
        val gy = cy - rad * (0.32f + 0.16f * pseudoRand(shape, 761))
        val gr = rad * (0.16f + 0.10f * pseudoRand(shape, 769))
        val glintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                gx, gy, gr,
                intArrayOf(Color.argb(190, 255, 255, 255), Color.argb(0, 255, 255, 255)),
                null,
                Shader.TileMode.CLAMP
            )
        }
        c.drawCircle(gx, gy, gr, glintPaint)
        return bmp
    }

    /** Soft glow where a drop hits the bottom edge: the upper half of a round, edgeless spot. */
    private fun bakeRainSplashBitmap(isDaylight: Boolean): Bitmap {
        val w = 48
        val h = 24
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val color = if (isDaylight) RAIN_SPLASH_DAY_COLOR else RAIN_SPLASH_NIGHT_COLOR
        val rgb = color and 0x00FFFFFF
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.5f, h.toFloat(), h.toFloat(),
                intArrayOf(rgb or (200 shl 24), rgb or (70 shl 24), rgb),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        Canvas(bmp).drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        return bmp
    }

    /** Pinpoint star with a tight glow; [tint] 0 = cool blue-white, 1 = white, 2 = warm. */
    private fun bakeStarBitmap(tint: Int): Bitmap {
        val size = 24
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val r = size * 0.5f
        val (hr, hg, hb) = when (tint) {
            0 -> Triple(180, 208, 255)
            1 -> Triple(226, 236, 255)
            else -> Triple(255, 222, 176)
        }
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                r, r, r,
                intArrayOf(
                    Color.argb(255, 255, 255, 255),
                    Color.argb(185, hr, hg, hb),
                    Color.argb(34, hr, hg, hb),
                    Color.argb(0, hr, hg, hb)
                ),
                floatArrayOf(0f, 0.20f, 0.50f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        c.drawCircle(r, r, r, p)
        return bmp
    }

    /**
     * Mid/far flake: a softly round puff, brightest in the middle and fading smoothly to the edge
     * (no hard dot, no ring), so a small flake reads as snow rather than as a pixel.
     */
    private fun bakeSnowFlakeBitmap(isDaylight: Boolean): Bitmap {
        val size = 32
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val r = size * 0.5f
        val cr = if (isDaylight) 255 else 220
        val cg = if (isDaylight) 255 else 230
        val cb = if (isDaylight) 255 else 246
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                r, r, r,
                intArrayOf(
                    Color.argb(255, cr, cg, cb),
                    Color.argb(240, cr, cg, cb),
                    Color.argb(170, cr, cg, cb),
                    Color.argb(60, cr, cg, cb),
                    Color.argb(0, cr, cg, cb)
                ),
                floatArrayOf(0f, 0.35f, 0.6f, 0.82f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        c.drawCircle(r, r, r, p)
        return bmp
    }

    /**
     * Near flake, out of focus: a large, very soft blob with a gentle plateau in the middle and a
     * long feathered falloff. Deliberately no bright rim, which made flakes look like bubbles.
     */
    private fun bakeSnowBokehBitmap(isDaylight: Boolean): Bitmap {
        val size = 64
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val r = size * 0.5f
        val cr = if (isDaylight) 250 else 204
        val cg = if (isDaylight) 252 else 218
        val cb = if (isDaylight) 255 else 242
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                r, r, r,
                intArrayOf(
                    Color.argb(230, cr, cg, cb),
                    Color.argb(215, cr, cg, cb),
                    Color.argb(140, cr, cg, cb),
                    Color.argb(50, cr, cg, cb),
                    Color.argb(0, cr, cg, cb)
                ),
                floatArrayOf(0f, 0.3f, 0.55f, 0.8f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        c.drawCircle(r, r, r, p)
        return bmp
    }

    private fun ensureMoonDisc() {
        val phase = wantedMoonPhase
        val current = moonDiscBitmap
        if (current != null && !current.isRecycled && moonDiscPhase == phase) return
        val albedo = moonAlbedoPixels ?: bakeMoonAlbedo().also { moonAlbedoPixels = it }
        // The old bitmap is only dropped, never recycled: the RenderThread may still draw it
        moonDiscBitmap = applyMoonPhase(albedo, phase)
        moonDiscPhase = phase
    }

    /**
     * Cuts [phase] from the full-moon [albedo]: the lit side keeps its pixels, past a soft
     * terminator the disc fades to a faint, earthshine-lit grey instead of vanishing.
     */
    private fun applyMoonPhase(albedo: IntArray, phase: MoonPhase): Bitmap {
        val size = MOON_TEXTURE_SIZE
        val half = size * 0.5f
        val discRadius = size * MOON_DISC_FRACTION
        val terminatorCos = cos(phase.angleRadians).toFloat()
        val waxingSide = phase.index <= MoonPhase.PHASE_COUNT / 2
        // The terminator formula leaves a half-lit rim at the limb; a full moon has no terminator
        val fullMoon = phase.index == MoonPhase.PHASE_COUNT / 2
        val pixels = IntArray(size * size)
        for (y in 0 until size) {
            val dy = (y - half) / discRadius
            val chord = sqrt((1f - dy * dy).coerceAtLeast(0f))
            for (x in 0 until size) {
                val src = albedo[y * size + x]
                val a = Color.alpha(src)
                if (a == 0) continue
                val dxRaw = (x - half) / discRadius
                // Seen from the south the moon is upside down, so its lit side swaps
                val dx = if (phase.southern) -dxRaw else dxRaw
                val edge = if (waxingSide) dx - terminatorCos * chord else -terminatorCos * chord - dx
                val lit = if (fullMoon) 1f else {
                    CloudBitmapBaker.smoothstep(-MOON_TERMINATOR_SOFTNESS, MOON_TERMINATOR_SOFTNESS, edge)
                }
                val shade = MOON_EARTHSHINE + (1f - MOON_EARTHSHINE) * lit
                val alpha = a * (MOON_DARK_ALPHA + (1f - MOON_DARK_ALPHA) * lit)
                // Eclipsed: lit only by sunlight bent through the earth's air, a dim copper red
                val (kr, kg, kb) = if (phase.eclipsed) ECLIPSE_TINT else NO_TINT
                pixels[y * size + x] = Color.argb(
                    alpha.roundToInt().coerceIn(0, 255),
                    (Color.red(src) * shade * kr).roundToInt().coerceIn(0, 255),
                    (Color.green(src) * shade * kg).roundToInt().coerceIn(0, 255),
                    (Color.blue(src) * shade * kb).roundToInt().coerceIn(0, 255)
                )
            }
        }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
    }

    /**
     * Full moon disc: opaque, with a crisp limb, dark maria, brighter highlands and fine crater
     * grain, and only slight limb darkening (a full moon is lit almost evenly). The glow around
     * it is drawn separately with screened shaders.
     */
    private fun bakeMoonAlbedo(): IntArray {
        val size = MOON_TEXTURE_SIZE
        val pixels = IntArray(size * size)
        val half = size * 0.5f
        val discRadius = size * MOON_DISC_FRACTION

        for (y in 0 until size) {
            val dy = (y - half) / discRadius
            for (x in 0 until size) {
                val dx = (x - half) / discRadius
                val r = sqrt(dx * dx + dy * dy)
                if (r > 1.0f) continue
                val alpha = 1f - CloudBitmapBaker.smoothstep(0.975f, 1.0f, r)
                if (alpha <= 0.002f) continue

                val nx = x / size.toFloat()
                val ny = y / size.toFloat()
                val maria = CloudBitmapBaker.smoothstep(
                    0.50f, 0.64f,
                    CloudBitmapBaker.fbm2d(nx * 3f + 1.1f, ny * 3f + 2.7f, seed = 89, octaves = 4)
                )
                val highlands = CloudBitmapBaker.fbm2d(nx * 12f, ny * 12f, seed = 137, octaves = 3)
                val craters = CloudBitmapBaker.fbm2d(nx * 28f + 5f, ny * 28f + 3f, seed = 173, octaves = 2)
                val albedo = 0.94f - 0.30f * maria + (highlands - 0.5f) * 0.14f + (craters - 0.5f) * 0.08f
                val limb = 1f - 0.20f * r * r
                val lum = (albedo * limb).coerceIn(0f, 1f)

                val red = (128 + (246 - 128) * lum).roundToInt().coerceIn(0, 255)
                val green = (132 + (243 - 132) * lum).roundToInt().coerceIn(0, 255)
                val blue = (142 + (234 - 142) * lum).roundToInt().coerceIn(0, 255)
                pixels[y * size + x] = Color.argb((alpha * 255f).roundToInt(), red, green, blue)
            }
        }
        return pixels
    }

    /**
     * One lens-ghost texture: 0 = warm soft disc, 1 = cyan disc, 2 = violet ring, 3 = green-gold
     * disc. Ghost discs are nearly flat with a slightly brighter edge, like real aperture ghosts.
     */
    private fun bakeFlareGhostBitmap(style: Int): Bitmap {
        val size = 64
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val r = size * 0.5f
        val (cr, cg, cb) = when (style) {
            0 -> Triple(255, 214, 150)
            1 -> Triple(150, 222, 255)
            2 -> Triple(200, 160, 255)
            else -> Triple(196, 255, 170)
        }
        val stops = if (style == 2) {
            // Thin ring with an empty centre
            intArrayOf(
                Color.argb(0, cr, cg, cb),
                Color.argb(0, cr, cg, cb),
                Color.argb(230, cr, cg, cb),
                Color.argb(0, cr, cg, cb)
            ) to floatArrayOf(0f, 0.70f, 0.86f, 1f)
        } else {
            intArrayOf(
                Color.argb(150, cr, cg, cb),
                Color.argb(170, cr, cg, cb),
                Color.argb(215, cr, cg, cb),
                Color.argb(0, cr, cg, cb)
            ) to floatArrayOf(0f, 0.62f, 0.84f, 1f)
        }
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(r, r, r, stops.first, stops.second, Shader.TileMode.CLAMP)
        }
        c.drawCircle(r, r, r, p)
        return bmp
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
        preparedBitmaps.clear()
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
        failedWallpaperVersion = Long.MIN_VALUE
        failedWallpaperRetries = 0
        failedWallpaperRetryAtNs = 0L
        cutoutEvaluatedForCurrentWallpaper = false
        cutoutBlitPaints.clear()
        cutoutBitmapPaints.clear()

        rainNeedleDayBitmap.drop()
        rainNeedleDayBitmap = null
        rainNeedleNightBitmap.drop()
        rainNeedleNightBitmap = null
        rainSplashDayBitmap.drop()
        rainSplashDayBitmap = null
        rainSplashNightBitmap.drop()
        rainSplashNightBitmap = null
        for (shape in 0 until GLASS_DROP_SHAPES) {
            glassDropBitmaps[shape].drop()
            glassDropBitmaps[shape] = null
        }
        snowFlakeDayBitmap.drop()
        snowFlakeDayBitmap = null
        snowFlakeNightBitmap.drop()
        snowFlakeNightBitmap = null
        snowBokehDayBitmap.drop()
        snowBokehDayBitmap = null
        snowBokehNightBitmap.drop()
        snowBokehNightBitmap = null
        for (tint in 0 until STAR_TINTS) {
            starBitmaps[tint].drop()
            starBitmaps[tint] = null
        }
        moonDiscBitmap.drop()
        moonDiscBitmap = null
        frostBitmap.drop()
        frostBitmap = null
        glassFlakeBitmaps.forEachIndexed { i, bmp ->
            bmp.drop()
            glassFlakeBitmaps[i] = null
        }
        lensShader = null
        lensSource = null
        lensSceneBitmaps.forEachIndexed { i, bmp ->
            bmp.drop()
            lensSceneBitmaps[i] = null
            lensSceneShaders[i] = null
        }
        lensScene = null
        lensSceneViewport = null
        lensSceneTime = Float.NaN
        lensSceneWeatherLightStep = -1
        lensSceneLightPhase = null
        lensSceneCloudAlpha = Float.NaN
        lensSceneEffectType = null
        snowPileBitmap.drop()
        snowPileBitmap = null
        heatStripBitmap.drop()
        heatStripBitmap = null
        heatStripSource = null
        dustedCutoutBitmap.drop()
        dustedCutoutBitmap = null
        dustedCutoutSource = null
        moonDiscPhase = null
        sunRayBitmap.drop()
        sunRayBitmap = null
        for (style in 0 until FLARE_GHOST_STYLES) {
            flareGhostBitmaps[style].drop()
            flareGhostBitmaps[style] = null
        }
        backdropShaderW = 0
        backdropShaderH = 0
        dayBackdropShader = null
        nightBackdropShader = null
        shaderCacheW = 0
        shaderCacheH = 0
    }

    internal companion object {
        const val FADE_START_DELAY_SECONDS = 0.50f
        const val FADE_IN_SECONDS = 0.35f
        const val FADE_OUT_SECONDS = 0.80f
        private const val NIGHT_AMBIENCE_END = 0.85f
        private const val MAX_PREPARED_TEXTURES = 48
        private const val LIGHTNING_CYCLE_SECONDS = 5.4f
        private const val MAX_WALLPAPER_LOAD_RETRIES = 3
        private const val WALLPAPER_LOAD_RETRY_DELAY_NS = 2_000_000_000L

        internal const val MAX_SNOW_FLAKES = 150
        private const val FLARE_GHOST_STYLES = 4
        private const val STAR_TINTS = 3
        private const val MOON_GLOW_RADIUS_DP = 160f
        private const val MOON_CORONA_RADIUS_DP = 70f
        private const val METEOR_SLOT_SECONDS = 11f
        private const val METEOR_SECONDS = 0.75f
        private const val METEOR_CHANCE = 0.7f
        private const val SNOW_TIER_FAR = 0
        private const val SNOW_TIER_MID = 1
        private const val SNOW_TIER_NEAR = 2
        private const val SNOW_MASK_FAR = 1 shl SNOW_TIER_FAR
        private const val SNOW_MASK_FRONT = (1 shl SNOW_TIER_MID) or (1 shl SNOW_TIER_NEAR)
        private const val SNOW_MASK_ALL = SNOW_MASK_FAR or SNOW_MASK_FRONT

        internal const val MAX_RAIN_DROPS = 420
        private const val RAIN_TIER_FAR = 0
        private const val RAIN_TIER_MID = 1
        private const val RAIN_TIER_NEAR = 2
        private const val RAIN_MASK_FAR = 1 shl RAIN_TIER_FAR
        private const val RAIN_MASK_FRONT = (1 shl RAIN_TIER_MID) or (1 shl RAIN_TIER_NEAR)
        private const val RAIN_MASK_ALL = RAIN_MASK_FAR or RAIN_MASK_FRONT
        /** Lifetime of a splash at the bottom edge; shorter than any fall. */
        private const val RAIN_SPLASH_SECONDS = 0.32f
        /** Fraction of that life in which the glow of the impact fades. */
        private const val RAIN_SPLASH_GLOW_END = 0.35f
        /** Splash brightness relative to the streak that caused it. */
        private const val RAIN_SPLASH_ALPHA = 1.25f
        private const val RAIN_SPLASH_DAY_COLOR = 0xFFECF4FF.toInt()
        private const val RAIN_SPLASH_NIGHT_COLOR = 0xFFB0C0E0.toInt()
        internal const val MAX_GLASS_DROPS = 48
        private const val GLASS_DROP_SHAPES = 6

        /**
         * Snow clumps on the glass: shapes and texture size range. The clump fills about the
         * middle 60% of its texture, so these draw clumps of roughly 10-20 dp.
         */
        private const val GLASS_FLAKE_SHAPES = 5
        private const val GLASS_FLAKE_MIN_DP = 16f
        private const val GLASS_FLAKE_RANGE_DP = 17f

        /** Size of the bead textures (and of their outlines' coordinates). */
        private const val GLASS_DROP_TEXTURE_PX = 64
        /** A bead shows a patch of the scene this many times its own size, upside down. */
        private const val LENS_FIELD = 3.2f
        /** The patch is centred this many bead half-heights above the bead. */
        private const val LENS_LOOK_UP = 1.2f
        private const val LENS_OPACITY = 0.92f
        /** Resolution of the scene the beads show when there are clouds (a drop shrinks it). */
        private const val LENS_SCENE_SCALE = 0.25f
        /** Clouds drift slowly: the beads' scene is redrawn this often (seconds). */
        private const val LENS_SCENE_INTERVAL_SEC = 0.25f

        /** The classic sun corner (glow shaders are made there) and the three slots' places. */
        private const val SUN_BASE_X = 0.08f
        private const val SUN_BASE_Y = 0.03f
        private const val SUN_LOW_SIDE_X = 0.12f
        private const val SUN_LOW_Y = 0.11f
        private const val SUN_HIGH_Y = 0.015f

        /** Meteor shower nights: extra lanes, how often each fires, where the radiant is. */
        private const val METEOR_SHOWER_LANES = 3
        private const val METEOR_SHOWER_SLOT_SECONDS = 3.4f
        private const val METEOR_SHOWER_CHANCE = 0.75f
        private const val METEOR_RADIANT_X = 0.72f
        private const val METEOR_RADIANT_Y = -0.18f

        /** Total lunar eclipse: the moon's color multipliers and how little light it gives. */
        private val ECLIPSE_TINT = Triple(0.95f, 0.42f, 0.28f)
        private val NO_TINT = Triple(1f, 1f, 1f)
        private const val ECLIPSE_MOON_LIGHT = 0.15f

        /** Where the moon is drawn (see drawMoonAndStarsLayer). */
        private const val MOON_X_DP = 46f
        private const val MOON_Y_DP = 54f
        /** Silver lining: how far from the moon it reaches, how wide the rim is, how bright. */
        private const val SILVER_REACH_DP = 240f
        private const val SILVER_RIM_DP = 6f
        private const val SILVER_STRENGTH = 0.9f
        /** Snow on the glass: drift height per level (screen-width units), strip, look. */
        private val SNOW_PILE_REACH = floatArrayOf(0f, 0.035f, 0.055f, 0.085f)
        /** The strip is this many times the drift height, room for the corners and the lumps. */
        private const val SNOW_PILE_STRIP = 2.2f
        private const val SNOW_PILE_TEXTURE_WIDTH = 360
        private const val SNOW_PILE_MAX_ALPHA = 0.93f
        private const val SNOW_PILE_NIGHT_ALPHA = 190f

        /** Steps of the weather light's fade (see frameWeatherLightStep). */
        private const val WEATHER_LIGHT_STEPS = 24

        /** Heat shimmer: the strip it bends (from this share of the height down) and its waves. */
        private const val HEAT_STRIP_TOP = 0.62f
        private const val HEAT_MESH_COLS = 12
        private const val HEAT_MESH_ROWS = 30
        private const val HEAT_AMPLITUDE_DP = 2.2f
        private const val HEAT_WAVELENGTH_DP = 34f
        /** Wave cycles per second. */
        private const val HEAT_SPEED = 0.9f

        /** Frost band width per frost level, as a share of the screen width (0 = none). */
        private val FROST_REACH = floatArrayOf(0f, 0.08f, 0.15f)
        private const val FROST_MAX_ALPHA = 0.62f
        private const val FROST_NIGHT_ALPHA = 170
        private const val FROST_TEXTURE_WIDTH = 400
        /** How far the noise moves the frost's inner border, as a share of the width. */
        private const val FROST_WARP = 0.12f
        /** Dust haze opacity at the ground per dust level (0 = none); weaker at night. */
        private val DUST_HAZE_ALPHA = floatArrayOf(0f, 0.25f, 0.38f)
        private const val DUST_NIGHT_SCALE = 0.6f

        internal const val MAX_HAIL_STONES = 120
        /** Hail lands somewhere below this share of the height. */
        private const val HAIL_LAND_TOP = 0.78f
        /** Share of a pellet's cycle spent falling; the rest is the bounce. */
        private const val HAIL_FALL_SHARE = 0.82f

        private data class HailStoneSpec(
            val phase: Float,
            val durationSec: Float,
            val sizeDp: Float,
            val opacity: Float,
            val bounceFrac: Float,
            val bounceSide: Float
        )

        private val HAIL_STONES: List<HailStoneSpec> = List(MAX_HAIL_STONES) { idx ->
            val r1 = pseudoRand(idx, 811)
            val r2 = pseudoRand(idx, 823)
            val r3 = pseudoRand(idx, 829)
            HailStoneSpec(
                phase = r1,
                durationSec = 0.85f + r2 * 0.45f,
                sizeDp = 3.2f + r3 * 2.8f,
                opacity = 0.75f + r2 * 0.25f,
                bounceFrac = 0.015f + r3 * 0.03f,
                bounceSide = if (r1 < 0.5f) -1f else 1f
            )
        }

        /** Drops drying after rain are smaller and fainter than drops during rain. */
        private const val DRYING_DROP_SIZE = 0.8f
        private const val DRYING_DROP_OPACITY = 0.8f

        /** Fog banks (from the top) that lie behind the subject; the ground banks pass in front. */
        private const val FOG_FAR_BANDS = 2
        /** Haze split around the subject: together about the haze of the undivided fog. */
        private const val FOG_FAR_HAZE = 0.8f
        private const val FOG_NEAR_HAZE = 0.35f
        /** The ground banks in front are a little thinner, so the subject still reads through. */
        private const val FOG_NEAR_ALPHA = 0.85f

        private val FULL_MOON = MoonPhase(index = MoonPhase.PHASE_COUNT / 2, southern = false)
        private const val MOON_TEXTURE_SIZE = 192
        private const val MOON_DISC_FRACTION = 0.42f
        /** Half-width of the terminator's soft edge, in disc radii. */
        private const val MOON_TERMINATOR_SOFTNESS = 0.06f
        /** Brightness and opacity left on the moon's dark side (earthshine). */
        private const val MOON_EARTHSHINE = 0.16f
        private const val MOON_DARK_ALPHA = 0.42f

        /** Light navy-black veil over the user's wallpaper at night (alpha 41/255 ≈ 16%). */
        const val NIGHT_DIM_COLOR: Int = 0x29060A18
        /** Warm amber veil of the golden hour (≈ 11%): warms and slightly lifts the image. */
        const val GOLDEN_TINT_COLOR: Int = 0x1CFF9C48
        /** Cool blue veil of the blue hour (≈ 14%): between day and the night dim. */
        const val TWILIGHT_TINT_COLOR: Int = 0x2428326E

        /** Veil over the wallpaper for [phase]; part of the clip and still-frame keys. */
        fun lightTintColor(phase: DaylightPhase): Int = when (phase) {
            DaylightPhase.DAY -> Color.TRANSPARENT
            DaylightPhase.GOLDEN -> GOLDEN_TINT_COLOR
            DaylightPhase.TWILIGHT -> TWILIGHT_TINT_COLOR
            DaylightPhase.NIGHT -> NIGHT_DIM_COLOR
        }
        /** Stands in for the photo's version while the sky is drawn, so no photo stays loaded. */
        private const val SKY_ASSETS_VERSION = Long.MIN_VALUE
        private const val SKY_GRAIN_TILE_PX = 128
        private const val SKY_GRAIN_SEED = 7L
        /** Out of 255: two or three levels at most, invisible as texture. */
        private const val SKY_GRAIN_MAX_ALPHA = 3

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
            val magnitude: Float,
            /** Colour temperature, see [bakeStarBitmap]. */
            val tint: Int
        )

        private data class RainDropSpec(
            /** [RAIN_TIER_FAR], [RAIN_TIER_MID] or [RAIN_TIER_NEAR]. */
            val tier: Int,
            val phase: Float,
            val durationSec: Float,
            val widthDp: Float,
            val lengthDp: Float,
            val baseAlpha: Float,
            /** Chance per fall to throw up a splash at the bottom edge of the screen. */
            val splashChance: Float
        )

        private data class GlassDropSpec(
            val phase: Float,
            /** Seconds from beading up to evaporating or running off. */
            val lifeSec: Float,
            val sizeDp: Float,
            val aspectX: Float,
            val aspectY: Float,
            val opacity: Float,
            /** Chance per life to run down the glass instead of evaporating. */
            val runChance: Float,
            /** Fraction of the life after which a running drop starts to move. */
            val runStart: Float,
            /** How far a running drop travels, as a fraction of the screen height. */
            val runDistFrac: Float
        )

        /** Mostly small beads, a few large ones; the large ones are the ones that run. */
        private val GLASS_DROPS: List<GlassDropSpec> = List(MAX_GLASS_DROPS) { idx ->
            val r1 = pseudoRand(idx, 601)
            val r2 = pseudoRand(idx, 613)
            val r3 = pseudoRand(idx, 631)
            val r4 = pseudoRand(idx, 643)
            val large = idx % 5 == 0
            GlassDropSpec(
                phase = r1,
                lifeSec = 7f + r2 * 9f,
                sizeDp = if (large) 15f + r3 * 9f else 6f + r3 * 7f,
                aspectX = 0.88f + r4 * 0.18f,
                aspectY = 0.92f + r2 * 0.24f,
                opacity = if (large) 0.85f + r4 * 0.15f else 0.60f + r4 * 0.30f,
                runChance = if (large) 0.65f else 0.12f,
                runStart = 0.45f + r3 * 0.25f,
                runDistFrac = 0.35f + r4 * 0.45f
            )
        }

        private data class FlareGhostSpec(
            /** Position along the sun-to-centre axis: 0 = sun, 1 = screen centre. */
            val axisPos: Float,
            val radiusDp: Float,
            val alpha: Float,
            /** Texture, see [bakeFlareGhostBitmap]. */
            val style: Int
        )

        private val FLARE_GHOSTS = listOf(
            FlareGhostSpec(axisPos = 0.46f, radiusDp = 6f, alpha = 0.30f, style = 0),
            FlareGhostSpec(axisPos = 0.66f, radiusDp = 15f, alpha = 0.14f, style = 1),
            FlareGhostSpec(axisPos = 0.92f, radiusDp = 4f, alpha = 0.32f, style = 0),
            FlareGhostSpec(axisPos = 1.22f, radiusDp = 30f, alpha = 0.10f, style = 2),
            FlareGhostSpec(axisPos = 1.48f, radiusDp = 11f, alpha = 0.16f, style = 3),
            FlareGhostSpec(axisPos = 1.78f, radiusDp = 20f, alpha = 0.09f, style = 1)
        )

        private data class SnowFlakeSpec(
            /** [SNOW_TIER_FAR], [SNOW_TIER_MID] or [SNOW_TIER_NEAR]. */
            val tier: Int,
            val phase: Float,
            val durationSec: Float,
            val sizeDp: Float,
            val swayDp: Float,
            /** Side-to-side sways per fall. */
            val swayCycles: Float,
            val opacity: Float
        )

        /**
         * A real night sky: a few bright stars, many faint ones, and a mix of colour temperatures
         * (most white, some blue-white, a few warm).
         */
        private val STARS: List<StarSpec> = List(110) { idx ->
            val r1 = pseudoRand(idx, 11)
            val r2 = pseudoRand(idx, 23)
            val r3 = pseudoRand(idx, 37)
            val r4 = pseudoRand(idx, 53)
            val r5 = pseudoRand(idx, 67)
            val bright = idx < 8
            StarSpec(
                xFrac = 0.04f + r1 * 0.92f,
                yFrac = 0.03f + r2 * 0.52f,
                sizeDp = if (bright) 1.25f + r3 * 0.45f else 0.55f + r3 * 0.55f,
                periodSec = 3.0f + r4 * 3.2f,
                phase = r1 * 6.283f,
                magnitude = if (bright) 0.90f + r3 * 0.10f else 0.22f + r4 * 0.48f,
                tint = when {
                    r5 < 0.22f -> 0
                    r5 > 0.86f -> 2
                    else -> 1
                }
            )
        }

        /**
         * Thin, sharp streaks in three depth tiers. Tiers are interleaved by index (1 near, 3 mid,
         * 4 far in every 8) so any prefix the particle budget keeps has the same depth mix. Streaks
         * are at least as long as the distance a drop covers in one 30 fps frame, so live rendering
         * shows continuous motion instead of drops that jump from place to place.
         */
        private val RAIN_DROPS: List<RainDropSpec> = List(MAX_RAIN_DROPS) { idx ->
            val tier = when (idx % 8) {
                0 -> RAIN_TIER_NEAR
                2, 5, 7 -> RAIN_TIER_MID
                else -> RAIN_TIER_FAR
            }
            val r2 = pseudoRand(idx, 131)
            val r3 = pseudoRand(idx, 157)
            val r4 = pseudoRand(idx, 181)
            val r5 = pseudoRand(idx, 199)
            when (tier) {
                // Long, faint motion-blur streaks
                RAIN_TIER_NEAR -> RainDropSpec(
                    tier = tier,
                    phase = r2,
                    durationSec = 0.82f + r3 * 0.16f,
                    widthDp = 1.2f + r4 * 0.4f,
                    lengthDp = 90f + r3 * 70f,
                    baseAlpha = 0.42f + r5 * 0.28f,
                    splashChance = 1f
                )
                RAIN_TIER_MID -> RainDropSpec(
                    tier = tier,
                    phase = r2,
                    durationSec = 1.05f + r3 * 0.22f,
                    widthDp = 0.9f + r4 * 0.3f,
                    lengthDp = 55f + r3 * 45f,
                    baseAlpha = 0.28f + r5 * 0.22f,
                    splashChance = 0.7f
                )
                else -> RainDropSpec(
                    tier = tier,
                    phase = r2,
                    durationSec = 1.40f + r3 * 0.28f,
                    widthDp = 0.6f + r4 * 0.2f,
                    lengthDp = 30f + r3 * 25f,
                    // A few far drops catch the light much more than the rest
                    baseAlpha = if (r5 > 0.9f) 0.40f else 0.14f + r5 * 0.16f,
                    // Too far away to hit the edge of the screen
                    splashChance = 0f
                )
            }
        }

        /**
         * Three depth tiers interleaved by index (1 near, 4 mid, 3 far in every 8). Mid flakes
         * carry the look; too many tiny far flakes read as dust rather than snow.
         */
        private val SNOW_FLAKES: List<SnowFlakeSpec> = List(MAX_SNOW_FLAKES) { idx ->
            val tier = when (idx % 8) {
                0 -> SNOW_TIER_NEAR
                2, 3, 5, 7 -> SNOW_TIER_MID
                else -> SNOW_TIER_FAR
            }
            val r2 = pseudoRand(idx, 241)
            val r3 = pseudoRand(idx, 271)
            val r4 = pseudoRand(idx, 307)
            val r5 = pseudoRand(idx, 331)
            when (tier) {
                SNOW_TIER_NEAR -> SnowFlakeSpec(
                    tier = tier,
                    phase = r2,
                    durationSec = 5.6f + r3 * 1.6f,
                    sizeDp = 13f + r4 * 5f,
                    swayDp = 16f + r5 * 10f,
                    swayCycles = 0.8f,
                    opacity = 0.55f + r5 * 0.15f
                )
                SNOW_TIER_MID -> SnowFlakeSpec(
                    tier = tier,
                    phase = r2,
                    durationSec = 8.5f + r3 * 2.5f,
                    sizeDp = 7.0f + r4 * 3.0f,
                    swayDp = 10f + r5 * 10f,
                    swayCycles = 1.0f,
                    opacity = 0.85f + r5 * 0.15f
                )
                else -> SnowFlakeSpec(
                    tier = tier,
                    phase = r2,
                    durationSec = 12f + r3 * 4f,
                    sizeDp = 4.0f + r4 * 2.0f,
                    swayDp = 6f + r5 * 6f,
                    swayCycles = 1.0f,
                    opacity = 0.60f + r5 * 0.20f
                )
            }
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

        /** Rain tilt in degrees per wind level, calm (straight down) to gale. */
        private val RAIN_TILT_DEG = floatArrayOf(0.5f, 2.5f, 4.0f, 5.5f, 7.5f)
        /** How far snow drifts sideways over one fall per wind level, as a fraction of the width. */
        private val SNOW_DRIFT_FRAC = floatArrayOf(0f, 0.05f, 0.09f, 0.13f, 0.18f)
        /** Particle (and glass drop) count factors for light, moderate and heavy precipitation. */
        private val PRECIP_COUNT_SCALE = floatArrayOf(0.62f, 1f, 1.28f)
        private val PRECIP_SPEED_SCALE = floatArrayOf(0.92f, 1f, 1.07f)

        private fun scaledCount(base: Float, factor: Float, max: Int): Int =
            (base * factor).roundToInt().coerceIn(1, max)

        internal fun profileFor(
            effectType: WeatherEffectType,
            isDaylight: Boolean,
            intensity: Float,
            levels: EffectLevels = EffectLevels.NEUTRAL
        ): EffectRenderProfile {
            val safeIntensity = intensity.coerceIn(0f, 1f)
            val windLevel = levels.wind.coerceIn(WeatherLevels.WIND_CALM, WeatherLevels.WIND_LEVEL_MAX)
            // Positive slant carries rain to the left, positive snow drift to the right
            val windSign = if (levels.windBlowsRight) 1f else -1f
            val tilt = RAIN_TILT_DEG[windLevel]
            fun rainSlant(extraDeg: Float) = -windSign * (tilt + extraDeg)
            val precip = levels.precipitation.coerceIn(WeatherLevels.PRECIP_LIGHT, WeatherLevels.PRECIP_HEAVY)
            val countScale = PRECIP_COUNT_SCALE[precip]
            val speedScale = PRECIP_SPEED_SCALE[precip]

            val profile = when (effectType) {
                WeatherEffectType.CLEAR_DAY -> EffectRenderProfile(
                    showSun = true,
                    sunStrength = 0.65f + 0.35f * safeIntensity,
                    includeLensHalos = true
                )
                WeatherEffectType.CLEAR_NIGHT -> EffectRenderProfile(
                    showMoonAndStars = true,
                    showShootingStars = true,
                    moonStarsStrength = 0.65f + 0.35f * safeIntensity,
                    moonDiscAlphaScale = 1.0f
                )
                WeatherEffectType.PARTLY_CLOUDY -> {
                    // Few clouds: one thin layer and a brighter sky; broken: denser, dimmer
                    val cloud = levels.cloud ?: 1
                    val skyScale = when {
                        cloud <= 0 -> 1.08f
                        cloud == 1 -> 1f
                        else -> 0.86f
                    }
                    EffectRenderProfile(
                        showSun = isDaylight,
                        sunStrength = if (isDaylight) (0.56f + 0.28f * safeIntensity) * skyScale else 0f,
                        includeLensHalos = false,
                        showMoonAndStars = !isDaylight,
                        moonStarsStrength = if (!isDaylight) (0.42f + 0.22f * safeIntensity) * skyScale else 0f,
                        moonDiscAlphaScale = 0.90f,
                        cloudLayers = when {
                            cloud <= 0 -> listOf(
                                CloudLayerSpec(CloudTone.LIGHT, driftIndex = 1, topFraction = -0.01f, opacity = 0.60f, flipHorizontal = false, heightFraction = 0.21f)
                            )
                            cloud == 1 -> listOf(
                                CloudLayerSpec(CloudTone.LIGHT, driftIndex = 2, topFraction = -0.02f, opacity = 0.42f, flipHorizontal = true, heightFraction = 0.21f),
                                CloudLayerSpec(CloudTone.LIGHT, driftIndex = 1, topFraction = 0.00f, opacity = 0.78f, flipHorizontal = false, heightFraction = 0.24f)
                            )
                            else -> listOf(
                                CloudLayerSpec(CloudTone.LIGHT, driftIndex = 2, topFraction = -0.02f, opacity = 0.58f, flipHorizontal = true, heightFraction = 0.24f),
                                CloudLayerSpec(CloudTone.LIGHT, driftIndex = 1, topFraction = 0.00f, opacity = 0.88f, flipHorizontal = false, heightFraction = 0.27f)
                            )
                        },
                        cloudDriftScale = 0.25f,
                        parallaxScale = 0.28f
                    )
                }
                WeatherEffectType.CLOUDY -> {
                    // Overcast is the full three-layer sky; broken cover thins it out
                    val cloud = levels.cloud ?: WeatherLevels.CLOUD_LEVEL_MAX
                    EffectRenderProfile(
                        cloudLayers = when {
                            cloud >= WeatherLevels.CLOUD_LEVEL_MAX -> listOf(
                                CloudLayerSpec(CloudTone.HEAVY, driftIndex = 1, topFraction = -0.03f, opacity = 0.90f, flipHorizontal = false, heightFraction = 0.38f),
                                CloudLayerSpec(CloudTone.MEDIUM, driftIndex = 2, topFraction = 0.00f, opacity = 0.80f, flipHorizontal = true, heightFraction = 0.36f),
                                CloudLayerSpec(CloudTone.LIGHT, driftIndex = 3, topFraction = -0.05f, opacity = 0.68f, flipHorizontal = false, heightFraction = 0.30f)
                            )
                            cloud == WeatherLevels.CLOUD_LEVEL_MAX - 1 -> listOf(
                                CloudLayerSpec(CloudTone.HEAVY, driftIndex = 1, topFraction = -0.03f, opacity = 0.76f, flipHorizontal = false, heightFraction = 0.36f),
                                CloudLayerSpec(CloudTone.MEDIUM, driftIndex = 2, topFraction = 0.00f, opacity = 0.70f, flipHorizontal = true, heightFraction = 0.34f),
                                CloudLayerSpec(CloudTone.LIGHT, driftIndex = 3, topFraction = -0.05f, opacity = 0.58f, flipHorizontal = false, heightFraction = 0.28f)
                            )
                            else -> listOf(
                                CloudLayerSpec(CloudTone.MEDIUM, driftIndex = 2, topFraction = -0.02f, opacity = 0.76f, flipHorizontal = true, heightFraction = 0.34f),
                                CloudLayerSpec(CloudTone.LIGHT, driftIndex = 3, topFraction = -0.05f, opacity = 0.66f, flipHorizontal = false, heightFraction = 0.28f)
                            )
                        }
                    )
                }
                WeatherEffectType.FOG -> EffectRenderProfile(
                    cloudLayers = emptyList(),
                    fogBandCount = (3 + safeIntensity.roundToInt()).coerceIn(3, 4)
                )
                WeatherEffectType.DRIZZLE -> EffectRenderProfile(
                    cloudLayers = listOf(
                        CloudLayerSpec(CloudTone.MEDIUM, driftIndex = 1, topFraction = -0.03f, opacity = 0.84f, flipHorizontal = false, heightFraction = 0.34f),
                        CloudLayerSpec(CloudTone.LIGHT, driftIndex = 2, topFraction = -0.04f, opacity = 0.62f, flipHorizontal = true, heightFraction = 0.30f)
                    ),
                    rainCount = scaledCount((60 + 50 * safeIntensity).coerceIn(60f, 110f), countScale, MAX_RAIN_DROPS),
                    rainSpeedScale = 0.78f * speedScale,
                    rainAlphaScale = 0.80f,
                    rainSlantDeg = rainSlant(0f) * 0.85f,
                    glassDropCount = scaledCount(10 + 8 * safeIntensity, countScale, MAX_GLASS_DROPS)
                )
                WeatherEffectType.RAIN -> EffectRenderProfile(
                    cloudLayers = listOf(
                        CloudLayerSpec(CloudTone.HEAVY, driftIndex = 1, topFraction = -0.03f, opacity = 0.88f, flipHorizontal = false, heightFraction = 0.36f),
                        CloudLayerSpec(CloudTone.MEDIUM, driftIndex = 2, topFraction = -0.02f, opacity = 0.74f, flipHorizontal = true, heightFraction = 0.34f)
                    ),
                    rainCount = scaledCount((180 + 100 * safeIntensity).coerceIn(180f, 280f), countScale, MAX_RAIN_DROPS),
                    rainSpeedScale = 1.0f * speedScale,
                    rainAlphaScale = 1.0f,
                    rainSlantDeg = rainSlant(0f),
                    glassDropCount = scaledCount(20 + 14 * safeIntensity, countScale, MAX_GLASS_DROPS)
                )
                WeatherEffectType.HEAVY_RAIN -> EffectRenderProfile(
                    cloudLayers = listOf(
                        CloudLayerSpec(CloudTone.STORM, driftIndex = 1, topFraction = -0.03f, opacity = 0.82f, flipHorizontal = false, heightFraction = 0.38f),
                        CloudLayerSpec(CloudTone.HEAVY, driftIndex = 2, topFraction = -0.04f, opacity = 0.86f, flipHorizontal = true, heightFraction = 0.35f)
                    ),
                    rainCount = scaledCount((300 + 120 * safeIntensity).coerceIn(300f, MAX_RAIN_DROPS.toFloat()), countScale, MAX_RAIN_DROPS),
                    rainSpeedScale = 1.24f * speedScale,
                    rainAlphaScale = 1.0f,
                    rainSlantDeg = rainSlant(1.0f),
                    glassDropCount = scaledCount(32 + 16 * safeIntensity, countScale, MAX_GLASS_DROPS)
                )
                WeatherEffectType.THUNDERSTORM -> EffectRenderProfile(
                    cloudLayers = listOf(
                        CloudLayerSpec(CloudTone.STORM, driftIndex = 1, topFraction = -0.02f, opacity = 0.94f, flipHorizontal = false, heightFraction = 0.40f),
                        CloudLayerSpec(CloudTone.HEAVY, driftIndex = 2, topFraction = -0.04f, opacity = 0.76f, flipHorizontal = true, heightFraction = 0.36f)
                    ),
                    rainCount = scaledCount((280 + 120 * safeIntensity).coerceIn(280f, 400f), countScale, MAX_RAIN_DROPS),
                    rainSpeedScale = 1.22f * speedScale,
                    rainAlphaScale = 1.0f,
                    rainSlantDeg = rainSlant(1.5f),
                    glassDropCount = scaledCount(28 + 14 * safeIntensity, countScale, MAX_GLASS_DROPS),
                    showLightning = true
                )
                WeatherEffectType.HAIL -> EffectRenderProfile(
                    cloudLayers = listOf(
                        CloudLayerSpec(CloudTone.STORM, driftIndex = 1, topFraction = -0.02f, opacity = 0.94f, flipHorizontal = false, heightFraction = 0.40f),
                        CloudLayerSpec(CloudTone.HEAVY, driftIndex = 2, topFraction = -0.04f, opacity = 0.76f, flipHorizontal = true, heightFraction = 0.36f)
                    ),
                    // Less rain than a plain storm, so the pellets stand out between the streaks
                    rainCount = scaledCount(170 + 80 * safeIntensity, countScale, MAX_RAIN_DROPS),
                    rainSpeedScale = 1.2f * speedScale,
                    rainAlphaScale = 0.9f,
                    rainSlantDeg = rainSlant(1.5f),
                    glassDropCount = scaledCount(22 + 12 * safeIntensity, countScale, MAX_GLASS_DROPS),
                    hailCount = scaledCount(60 + 40 * safeIntensity, countScale, MAX_HAIL_STONES),
                    showLightning = true
                )
                WeatherEffectType.SNOW -> EffectRenderProfile(
                    cloudLayers = listOf(
                        CloudLayerSpec(CloudTone.MEDIUM, driftIndex = 1, topFraction = -0.03f, opacity = 0.80f, flipHorizontal = false, heightFraction = 0.34f),
                        CloudLayerSpec(CloudTone.LIGHT, driftIndex = 2, topFraction = -0.04f, opacity = 0.68f, flipHorizontal = true, heightFraction = 0.30f)
                    ),
                    snowCount = scaledCount((90 + 60 * safeIntensity).coerceIn(90f, MAX_SNOW_FLAKES.toFloat()), countScale, MAX_SNOW_FLAKES),
                    snowWindFrac = windSign * SNOW_DRIFT_FRAC[windLevel],
                    glassFlakeCount = scaledCount(10 + 8 * safeIntensity, countScale, MAX_GLASS_DROPS)
                )
                WeatherEffectType.SLEET -> EffectRenderProfile(
                    // Wet, grey sky between rain and snow
                    cloudLayers = listOf(
                        CloudLayerSpec(CloudTone.HEAVY, driftIndex = 1, topFraction = -0.03f, opacity = 0.84f, flipHorizontal = false, heightFraction = 0.36f),
                        CloudLayerSpec(CloudTone.MEDIUM, driftIndex = 2, topFraction = -0.03f, opacity = 0.70f, flipHorizontal = true, heightFraction = 0.32f)
                    ),
                    // Thinner, slower rain than RAIN, so the flakes between the streaks stay visible
                    rainCount = scaledCount(110 + 60 * safeIntensity, countScale, MAX_RAIN_DROPS),
                    rainSpeedScale = 0.9f * speedScale,
                    rainAlphaScale = 0.85f,
                    rainSlantDeg = rainSlant(0f),
                    glassDropCount = scaledCount(14 + 10 * safeIntensity, countScale, MAX_GLASS_DROPS),
                    snowCount = scaledCount(50 + 35 * safeIntensity, countScale, MAX_SNOW_FLAKES),
                    snowWindFrac = windSign * SNOW_DRIFT_FRAC[windLevel]
                )
            }
            // In the hour after rain, a dry sky still has a few drops drying on the glass
            return if (levels.afterRain && profile.rainCount == 0 && profile.snowCount == 0) {
                profile.copy(
                    glassDropCount = scaledCount(8 + 6 * safeIntensity, 1f, MAX_GLASS_DROPS),
                    glassDropsDrying = true
                )
            } else {
                profile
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
