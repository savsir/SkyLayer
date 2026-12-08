package com.savsir.skylayer.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.savsir.skylayer.SkyLayerApp
import com.savsir.skylayer.data.local.WallpaperStorage
import com.savsir.skylayer.domain.model.SkyLayerSnapshot
import com.savsir.skylayer.domain.model.WallpaperConfig
import com.savsir.skylayer.engine.canvas.CssWeatherOverlayRenderer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.roundToInt

/** The looping preview freezes after this long without any interaction, so it cannot heat the device. */
private const val PREVIEW_IDLE_PAUSE_NS = 30_000_000_000L
private const val PREVIEW_WAKE_SLACK_MS = 4L

@Composable
fun WeatherPreviewSurface(
    snapshot: SkyLayerSnapshot,
    wallpaperStorage: WallpaperStorage,
    modifier: Modifier = Modifier,
    isThrottled: Boolean = false,
    isVisible: Boolean = true,
    onTransformCommitted: (scale: Float, offsetX: Float, offsetY: Float) -> Unit = { _, _, _ -> }
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val renderer = remember(context, wallpaperStorage) {
        CssWeatherOverlayRenderer(
            context = context.applicationContext,
            storage = wallpaperStorage,
            autoFadeEnabled = false,
            usePreviewOverride = true
        ).apply {
            updateSnapshot(snapshot)
        }
    }

    var frameTick by remember { mutableLongStateOf(0L) }

    // Any touch or setting change counts as activity and (re)starts the looping animation
    val lastActivityNs = remember { AtomicLong(System.nanoTime()) }
    var activityTick by remember { mutableIntStateOf(0) }
    val markActivity = {
        lastActivityNs.set(System.nanoTime())
        activityTick++
    }
    var viewportWidthPx by remember { mutableIntStateOf(1) }
    var viewportHeightPx by remember { mutableIntStateOf(1) }

    var liveScale by remember(snapshot.config.wallpaperVersion) {
        mutableFloatStateOf(snapshot.config.wallpaperScale)
    }
    var liveOffsetX by remember(snapshot.config.wallpaperVersion) {
        mutableFloatStateOf(snapshot.config.wallpaperOffsetX)
    }
    var liveOffsetY by remember(snapshot.config.wallpaperVersion) {
        mutableFloatStateOf(snapshot.config.wallpaperOffsetY)
    }
    var hasPendingEdit by remember(snapshot.config.wallpaperVersion) {
        mutableStateOf(false)
    }
    var committedTransform by remember(snapshot.config.wallpaperVersion) {
        mutableStateOf<Triple<Float, Float, Float>?>(null)
    }
    val currentIsVisible by rememberUpdatedState(isVisible)
    val currentSnapshot by rememberUpdatedState(snapshot)
    val currentOnTransformCommitted by rememberUpdatedState(onTransformCommitted)

    LaunchedEffect(snapshot) {
        renderer.updateSnapshot(snapshot)
        val committed = committedTransform
        if (committed != null && committed.matchesConfig(snapshot.config)) {
            committedTransform = null
            hasPendingEdit = false
        }
        if (!hasPendingEdit && committedTransform == null) {
            liveScale = snapshot.config.wallpaperScale
            liveOffsetX = snapshot.config.wallpaperOffsetX
            liveOffsetY = snapshot.config.wallpaperOffsetY
            renderer.clearLiveTransformOverride()
        }
        markActivity()
        if (currentIsVisible) frameTick++
    }

    LaunchedEffect(liveScale, liveOffsetX, liveOffsetY, hasPendingEdit) {
        if (!hasPendingEdit) return@LaunchedEffect
        delay(120L)
        val target = Triple(liveScale, liveOffsetX, liveOffsetY)
        committedTransform = target
        currentOnTransformCommitted(target.first, target.second, target.third)
    }

    LaunchedEffect(committedTransform) {
        val target = committedTransform ?: return@LaunchedEffect
        delay(1_000L)
        if (committedTransform == target) {
            committedTransform = null
            hasPendingEdit = false
            val cfg = currentSnapshot.config
            liveScale = cfg.wallpaperScale
            liveOffsetX = cfg.wallpaperOffsetX
            liveOffsetY = cfg.wallpaperOffsetY
            renderer.clearLiveTransformOverride()
            if (currentIsVisible) frameTick++
        }
    }

    val thermalMonitor = remember(context) {
        (context.applicationContext as SkyLayerApp).container.thermalMonitor
    }
    DisposableEffect(thermalMonitor) {
        thermalMonitor.acquire()
        onDispose { thermalMonitor.release() }
    }
    val thermalLevel by thermalMonitor.level.collectAsState()
    LaunchedEffect(renderer, isThrottled, thermalLevel) {
        renderer.setPerformanceHints(isThrottled, thermalLevel)
        markActivity()
        if (currentIsVisible) frameTick++
    }

    val currentIsThrottled by rememberUpdatedState(isThrottled)
    val currentHasPendingEdit by rememberUpdatedState(hasPendingEdit)

    // Frame-paced loop: sleeps until the next frame is due (instead of waking on every VSync),
    // then renders on the next VSync. Runs at full display rate only during pinch-zoom/pan gestures.
    // After PREVIEW_IDLE_PAUSE_NS without interaction it stops rendering until the next activity.
    LaunchedEffect(lifecycleOwner, renderer) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            lastActivityNs.set(System.nanoTime())
            var lastRenderedNanos = 0L
            while (isActive) {
                if (!currentIsVisible) {
                    snapshotFlow { currentIsVisible }.first { it }
                    lastActivityNs.set(System.nanoTime())
                    lastRenderedNanos = 0L
                    continue
                }
                if (!currentHasPendingEdit &&
                    System.nanoTime() - lastActivityNs.get() > PREVIEW_IDLE_PAUSE_NS
                ) {
                    val seenTick = activityTick
                    snapshotFlow { activityTick }.first { it != seenTick }
                    lastRenderedNanos = 0L
                    continue
                }
                if (!currentHasPendingEdit && lastRenderedNanos != 0L) {
                    val intervalNs = renderer.recommendedFrameIntervalMs(currentIsThrottled) * 1_000_000L
                    // Wake a little early so withFrameNanos catches the VSync the frame is due on;
                    // a late wake-up would slip by a whole VSync and make the motion judder.
                    val remainingMs = (intervalNs - (System.nanoTime() - lastRenderedNanos)) / 1_000_000L -
                        PREVIEW_WAKE_SLACK_MS
                    if (remainingMs > 1L) delay(remainingMs)
                }
                withFrameNanos { frameNanos ->
                    lastRenderedNanos = System.nanoTime()
                    frameTick = frameNanos
                }
            }
        }
    }

    DisposableEffect(renderer) {
        onDispose {
            renderer.release()
        }
    }

    val hasWallpaper = snapshot.config.showsPhoto

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { size ->
                viewportWidthPx = size.width.coerceAtLeast(1)
                viewportHeightPx = size.height.coerceAtLeast(1)
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    markActivity()
                }
            }
            .pointerInput(hasWallpaper, snapshot.config.wallpaperVersion) {
                if (!hasWallpaper) return@pointerInput
                detectTapGestures(
                    onDoubleTap = {
                        val resetScale = CssWeatherOverlayRenderer.MIN_WALLPAPER_SCALE
                        liveScale = resetScale
                        liveOffsetX = 0f
                        liveOffsetY = 0f
                        val target = Triple(resetScale, 0f, 0f)
                        val alreadyMatches = target.matchesConfig(currentSnapshot.config)
                        hasPendingEdit = !alreadyMatches
                        committedTransform = if (alreadyMatches) null else target
                        renderer.setLiveTransformOverride(resetScale, 0f, 0f)
                        frameTick++
                        currentOnTransformCommitted(resetScale, 0f, 0f)
                    }
                )
            }
            .pointerInput(hasWallpaper, snapshot.config.wallpaperVersion) {
                if (!hasWallpaper) return@pointerInput
                detectTransformGestures { centroid, pan, zoom, _ ->
                    val srcDims = renderer.currentSourceAspectDimensions() ?: return@detectTransformGestures
                    val dstW = viewportWidthPx.coerceAtLeast(1)
                    val dstH = viewportHeightPx.coerceAtLeast(1)

                    val oldScale = liveScale
                    val newScale = (oldScale * zoom).coerceIn(
                        CssWeatherOverlayRenderer.MIN_WALLPAPER_SCALE,
                        CssWeatherOverlayRenderer.MAX_WALLPAPER_SCALE
                    )
                    val ratio = newScale / oldScale.coerceAtLeast(0.01f)
                    val fx = centroid.x - dstW * 0.5f
                    val fy = centroid.y - dstH * 0.5f

                    val rawOffXNorm = (liveOffsetX * dstW * ratio + fx * (1f - ratio) + pan.x) / dstW.toFloat()
                    val rawOffYNorm = (liveOffsetY * dstH * ratio + fy * (1f - ratio) + pan.y) / dstH.toFloat()

                    val (clampedX, clampedY) = CssWeatherOverlayRenderer.clampNormalizedOffsets(
                        srcW = srcDims.first,
                        srcH = srcDims.second,
                        dstW = dstW,
                        dstH = dstH,
                        userScale = newScale,
                        offsetXNorm = rawOffXNorm,
                        offsetYNorm = rawOffYNorm
                    )

                    liveScale = newScale
                    liveOffsetX = clampedX
                    liveOffsetY = clampedY
                    committedTransform = null
                    hasPendingEdit = true
                    renderer.setLiveTransformOverride(newScale, clampedX, clampedY)
                }
            }
    ) {
        // Read frameTick so Compose invalidates this Canvas on every VSync frame
        @Suppress("UNUSED_VARIABLE")
        val tick = frameTick
        val widthPx = size.width.roundToInt()
        val heightPx = size.height.roundToInt()
        if (widthPx > 0 && heightPx > 0) {
            drawIntoCanvas { canvas ->
                renderer.drawFrame(canvas.nativeCanvas, widthPx, heightPx)
            }
        }
    }
}

private fun Triple<Float, Float, Float>.matchesConfig(config: WallpaperConfig): Boolean =
    abs(first - config.wallpaperScale) < 0.001f &&
        abs(second - config.wallpaperOffsetX) < 0.001f &&
        abs(third - config.wallpaperOffsetY) < 0.001f
