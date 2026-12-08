package com.savsir.skylayer.engine

import android.app.KeyguardManager
import android.app.WallpaperColors
import android.app.WallpaperInfo
import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.os.PowerManager
import android.service.wallpaper.WallpaperService
import android.util.Log
import android.view.SurfaceHolder
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import com.savsir.skylayer.SkyLayerApp
import com.savsir.skylayer.data.local.WallpaperStorage
import com.savsir.skylayer.domain.model.EffectDuration
import com.savsir.skylayer.domain.model.MoonPhase
import com.savsir.skylayer.domain.model.SkyCalendar
import com.savsir.skylayer.domain.model.SkyLayerSnapshot
import com.savsir.skylayer.domain.model.UserSettings
import com.savsir.skylayer.domain.model.WeatherEffectType
import com.savsir.skylayer.domain.model.WeatherState
import com.savsir.skylayer.engine.canvas.CanvasWallpaperEngine
import com.savsir.skylayer.engine.canvas.CssWeatherOverlayRenderer
import com.savsir.skylayer.engine.canvas.RenderPolicy
import com.savsir.skylayer.engine.video.VideoWallpaperPresenter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

class SkyLayerWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = SkyLayerEngine()

    private inner class SkyLayerEngine : Engine() {

        private val appContainer
            get() = (applicationContext as SkyLayerApp).container

        private val rendererDelegate = lazy {
            CssWeatherOverlayRenderer(
                context = applicationContext,
                storage = appContainer.wallpaperStorage,
                autoFadeEnabled = true,
                usePreviewOverride = false,
                smoothPrecipitation = true
            )
        }
        private val renderer: CssWeatherOverlayRenderer by rendererDelegate
        private val canvasEngineDelegate = lazy { CanvasWallpaperEngine(renderer) }
        private val canvasEngine: CanvasWallpaperEngine by canvasEngineDelegate
        private fun canvasEngineInitialized(): Boolean = canvasEngineDelegate.isInitialized()
        private val coordinator = WallpaperEffectCoordinator()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

        /**
         * Non-null while effect cycles are played back as pre-rendered video (API 29+). Null means
         * the canvas engine draws them live: in the picker preview, on older devices, or after the
         * video path failed on this device.
         */
        private var videoPresenter: VideoWallpaperPresenter? = null

        private var currentHolder: SurfaceHolder? = null
        private var surfaceWidth: Int = 0
        private var surfaceHeight: Int = 0
        private var snapshotJob: Job? = null
        private var thermalJob: Job? = null
        private var latestSnapshot: SkyLayerSnapshot? = null
        private var latestThermalLevel: Int = RenderPolicy.THERMAL_NORMAL
        private var lastEffectDuration: EffectDuration? = null
        private var batteryAdaptiveEnabled: Boolean = true
        private var replayOnHomeReturn: Boolean = false
        private var engineVisible: Boolean = false
        private var cachedWallpaperFlags: Int = 0

        /** [WallpaperColors] once computed (typed Any: the class only exists from API 27). */
        @Volatile
        private var computedColors: Any? = null
        private var colorsKey: String? = null
        private var colorsJob: Job? = null

        private val serviceComponent: ComponentName by lazy {
            ComponentName(this@SkyLayerWallpaperService, SkyLayerWallpaperService::class.java)
        }

        private val powerManager: PowerManager? by lazy {
            getSystemService(Context.POWER_SERVICE) as? PowerManager
        }

        private val keyguardManager: KeyguardManager? by lazy {
            getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        }

        private val wallpaperManager: WallpaperManager? by lazy {
            WallpaperManager.getInstance(applicationContext)
        }

        private val powerSaveReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                refreshPowerSaveState()
            }
        }

        private val screenStateReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_TIME_CHANGED,
                    Intent.ACTION_TIMEZONE_CHANGED -> {
                        refreshClock()
                        return
                    }
                }
                val placement = resolvePlacement()
                val action = when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> coordinator.onScreenOff(placement)
                    Intent.ACTION_SCREEN_ON -> coordinator.onScreenOn(
                        placement = placement,
                        isKeyguardLocked = isDeviceLocked()
                    )
                    Intent.ACTION_USER_PRESENT -> coordinator.onUserPresent(placement)
                    else -> EffectAction.NONE
                }
                applyEffectAction(action)
                if (intent?.action == Intent.ACTION_SCREEN_ON) {
                    refreshClock()
                }
            }
        }

        override fun onCreate(surfaceHolder: SurfaceHolder?) {
            super.onCreate(surfaceHolder)
            // Settings arrive through snapshotJob below instead of a blocking read on the main
            // thread; until then the canvas engine waits (renderer.hasSnapshot) and the video
            // presenter shows nothing.
            val clipStore = appContainer.effectClipStore
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !isPreview && !clipStore.videoUnsupported) {
                videoPresenter = VideoWallpaperPresenter(
                    context = applicationContext,
                    storage = appContainer.wallpaperStorage,
                    clipStore = clipStore,
                    onVideoUnavailable = { scope.launch { fallBackToLiveRendering() } }
                )
            } else {
                canvasEngine.start()
            }
            appContainer.thermalMonitor.acquire()
            thermalJob = scope.launch {
                appContainer.thermalMonitor.level.collect { level ->
                    latestThermalLevel = level
                    if (canvasEngineInitialized()) canvasEngine.setThermalLevel(level)
                    withVideoPresenter { setThermalLevel(level) }
                }
            }
            if (!isPreview) {
                scope.launch(Dispatchers.IO) {
                    runCatching { appContainer.preferences.markLiveWallpaperActive() }
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                cachedWallpaperFlags = wallpaperFlags
            }

            ContextCompat.registerReceiver(
                this@SkyLayerWallpaperService,
                powerSaveReceiver,
                IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            val screenFilter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
            }
            ContextCompat.registerReceiver(
                this@SkyLayerWallpaperService,
                screenStateReceiver,
                screenFilter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )

            applyEffectAction(
                coordinator.onEngineCreated(
                    placement = resolvePlacement(),
                    isInteractive = isScreenInteractive(),
                    isKeyguardLocked = isDeviceLocked()
                )
            )

            snapshotJob = scope.launch {
                appContainer.preferences.snapshotFlow
                    .map { snap ->
                        snap.copy(
                            settings = UserSettings(
                                effectDuration = snap.settings.effectDuration,
                                replayOnHomeReturn = snap.settings.replayOnHomeReturn
                            )
                        )
                    }
                    .distinctUntilChanged()
                    .collectLatest { snapshot ->
                    latestSnapshot = snapshot
                    batteryAdaptiveEnabled = snapshot.config.batterySaverAdaptive
                    replayOnHomeReturn = snapshot.settings.replayOnHomeReturn
                    val durationChanged = lastEffectDuration != null &&
                        lastEffectDuration != snapshot.settings.effectDuration
                    lastEffectDuration = snapshot.settings.effectDuration
                    if (videoPresenter == null || rendererDelegate.isInitialized()) {
                        renderer.updateSnapshot(snapshot)
                    }
                    withVideoPresenter { updateSnapshot(snapshot) }
                    refreshWallpaperColors(snapshot)
                    if (durationChanged && engineVisible) {
                        val action = coordinator.onDurationSettingChanged(
                            placement = resolvePlacement(),
                            isInteractive = isScreenInteractive(),
                            isKeyguardLocked = isDeviceLocked()
                        )
                        applyEffectAction(action)
                    }
                    if (canvasEngineInitialized()) canvasEngine.requestRender()
                    refreshPowerSaveState()

                    // The light phase (golden, twilight, day/night), the moon and the drops left
                    // after rain follow the clock, not
                    // a new snapshot: an idle canvas engine or a still video frame would otherwise
                    // keep the old look until some other event. collectLatest cancels this wait
                    // as soon as a newer snapshot arrives.
                    while (true) {
                        val now = System.currentTimeMillis()
                        val nextLight = snapshot.weather.nextLightChangeAt(now)
                        val nextMoon = MoonPhase.nextChangeAt(now)
                        val nextChange = listOfNotNull(
                            nextLight,
                            nextMoon,
                            snapshot.weather.afterRainEndsAt(now),
                            snapshot.weather.nextSunSlotChangeAt(now),
                            if (snapshot.config.skyBackground) snapshot.weather.nextSkyMomentChangeAt(now) else null,
                            SkyCalendar.nextNightChangeAt(now),
                            SkyCalendar.nextEclipseChangeAt(now)
                        ).min()
                        delay((nextChange - System.currentTimeMillis()).coerceAtLeast(0L) + DAYLIGHT_FLIP_MARGIN_MS)
                        refreshClock()
                    }
                }
            }
        }

        /**
         * Colors for Material You and the launcher. Taken from the wallpaper as it looks by day,
         * whatever the time: the system re-themes on every color change, and golden hour,
         * twilight and night would otherwise recolor the whole device several times a day.
         */
        @RequiresApi(Build.VERSION_CODES.O_MR1)
        override fun onComputeColors(): WallpaperColors? = computedColors as? WallpaperColors

        private fun refreshWallpaperColors(snapshot: SkyLayerSnapshot) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) return
            val cfg = snapshot.config
            val key = "${cfg.wallpaperPath}|${cfg.wallpaperVersion}|${cfg.wallpaperScale}|" +
                "${cfg.wallpaperOffsetX}|${cfg.wallpaperOffsetY}|${cfg.skyBackground}"
            if (key == colorsKey) return
            colorsKey = key
            colorsJob?.cancel()
            val storage = appContainer.wallpaperStorage
            val metrics = resources.displayMetrics
            colorsJob = scope.launch {
                val colors = withContext(Dispatchers.IO) {
                    runCatching { computeDayColors(snapshot, storage, metrics.widthPixels, metrics.heightPixels) }
                        .onFailure { Log.w(TAG, "wallpaper colors could not be computed", it) }
                        .getOrNull()
                } ?: return@launch
                computedColors = colors
                notifyColorsChanged()
            }
        }

        /** Draws the plain wallpaper by day (no effects, no light tint) small and reads its colors. */
        @RequiresApi(Build.VERSION_CODES.O_MR1)
        private fun computeDayColors(
            snapshot: SkyLayerSnapshot,
            storage: WallpaperStorage,
            screenWidth: Int,
            screenHeight: Int
        ): WallpaperColors {
            val scale = COLOR_SAMPLE_MAX_PX / maxOf(screenWidth, screenHeight, 1).toFloat()
            val width = (screenWidth * scale).roundToInt().coerceAtLeast(16)
            val height = (screenHeight * scale).roundToInt().coerceAtLeast(16)
            val daySnapshot = snapshot.copy(
                weather = WeatherState(effectType = WeatherEffectType.CLEAR_DAY, isDaylight = true)
            )
            val sampler = CssWeatherOverlayRenderer(
                context = applicationContext,
                storage = storage,
                autoFadeEnabled = true
            )
            try {
                sampler.updateSnapshot(daySnapshot)
                sampler.stopEffects()
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                try {
                    sampler.drawFrame(Canvas(bitmap), width, height)
                    return WallpaperColors.fromBitmap(bitmap)
                } finally {
                    bitmap.recycle()
                }
            } finally {
                // Drew only on a software canvas, so its bitmaps can be freed right away
                sampler.release(recycleBitmaps = true)
            }
        }

        override fun onWallpaperFlagsChanged(which: Int) {
            super.onWallpaperFlagsChanged(which)
            cachedWallpaperFlags = which
            applyEffectAction(
                coordinator.onPlacementChanged(
                    placement = resolvePlacement(),
                    isInteractive = isScreenInteractive(),
                    isKeyguardLocked = isDeviceLocked()
                )
            )
        }

        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            currentHolder = holder
            val frame = holder.surfaceFrame
            surfaceWidth = frame.width()
            surfaceHeight = frame.height()
            if (videoPresenter == null) {
                canvasEngine.onSurfaceAvailable(holder, surfaceWidth, surfaceHeight)
            }
            // The video presenter waits for onSurfaceChanged, which always follows with the real size
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            val sameHolder = holder === currentHolder
            currentHolder = holder
            surfaceWidth = width
            surfaceHeight = height
            val presenter = videoPresenter
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && presenter != null) {
                presenter.onSurfaceChanged(holder, width, height)
            } else if (sameHolder) {
                canvasEngine.onSurfaceSizeChanged(width, height)
            } else {
                canvasEngine.onSurfaceAvailable(holder, width, height)
            }
        }

        override fun onSurfaceRedrawNeeded(holder: SurfaceHolder) {
            super.onSurfaceRedrawNeeded(holder)
            val presenter = videoPresenter
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && presenter != null) {
                presenter.onSurfaceRedrawNeeded()
            } else if (holder !== currentHolder) {
                currentHolder = holder
                val frame = holder.surfaceFrame
                canvasEngine.onSurfaceAvailable(holder, frame.width(), frame.height())
            } else {
                canvasEngine.onSurfaceRedrawNeeded()
            }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            super.onSurfaceDestroyed(holder)
            currentHolder = null
            withVideoPresenter { onSurfaceDestroyed() }
            if (canvasEngineInitialized()) canvasEngine.onSurfaceDestroyed()
        }

        override fun onVisibilityChanged(visible: Boolean) {
            super.onVisibilityChanged(visible)
            val becameVisible = visible && !engineVisible
            engineVisible = visible
            val action = coordinator.onVisibilityChanged(
                placement = resolvePlacement(),
                becameVisible = becameVisible,
                visible = visible,
                isInteractive = isScreenInteractive(),
                isKeyguardLocked = isDeviceLocked(),
                replayOnHomeReturn = replayOnHomeReturn
            )
            applyEffectAction(action)
            if (visible) {
                refreshPowerSaveState()
                refreshClock()
            }
            withVideoPresenter { setVisible(visible) }
            if (canvasEngineInitialized()) canvasEngine.setVisible(visible)
        }

        override fun onDestroy() {
            runCatching { unregisterReceiver(powerSaveReceiver) }
            runCatching { unregisterReceiver(screenStateReceiver) }
            snapshotJob?.cancel()
            thermalJob?.cancel()
            colorsJob?.cancel()
            appContainer.thermalMonitor.release()
            scope.cancel()
            withVideoPresenter { release() }
            videoPresenter = null
            if (canvasEngineInitialized()) {
                canvasEngine.release()
            } else if (rendererDelegate.isInitialized()) {
                renderer.release()
            }
            super.onDestroy()
        }

        /**
         * The video path turned out not to work on this device: hand the surface to the canvas
         * engine for good. One-way, because a canvas producer never releases a surface.
         */
        private fun fallBackToLiveRendering() {
            val presenter = videoPresenter ?: return
            videoPresenter = null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                presenter.release()
            }
            latestSnapshot?.let { renderer.updateSnapshot(it) }
            if (engineVisible && isScreenInteractive()) {
                renderer.restartEffects()
            } else {
                renderer.stopEffects()
            }
            canvasEngine.setThermalLevel(latestThermalLevel)
            canvasEngine.start()
            val holder = currentHolder
            if (holder != null) {
                canvasEngine.onSurfaceAvailable(holder, surfaceWidth, surfaceHeight)
            }
            canvasEngine.setVisible(engineVisible)
            refreshPowerSaveState()
            canvasEngine.requestRender()
        }

        private fun applyEffectAction(action: EffectAction) {
            val presenter = videoPresenter
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && presenter != null) {
                when (action) {
                    EffectAction.START -> presenter.startEffects()
                    EffectAction.STOP -> presenter.stopEffects()
                    EffectAction.NONE -> Unit
                }
                return
            }
            when (action) {
                EffectAction.START -> {
                    renderer.restartEffects()
                    canvasEngine.requestRender()
                }
                EffectAction.STOP -> {
                    renderer.stopEffects()
                    if (engineVisible) {
                        canvasEngine.requestRender()
                    }
                }
                EffectAction.NONE -> Unit
            }
        }

        private fun resolvePlacement(): WallpaperPlacement {
            if (isPreview) return WallpaperPlacement.PREVIEW

            val wm = wallpaperManager ?: return WallpaperPlacement.BOTH

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val flags = if (cachedWallpaperFlags != 0) cachedWallpaperFlags else wallpaperFlags
                val hasSystemFlag = (flags and WallpaperManager.FLAG_SYSTEM) != 0
                val hasLockFlag = (flags and WallpaperManager.FLAG_LOCK) != 0
                when {
                    hasSystemFlag && hasLockFlag -> return WallpaperPlacement.BOTH
                    hasLockFlag -> return WallpaperPlacement.LOCK_ONLY
                    hasSystemFlag -> return WallpaperPlacement.SYSTEM_ONLY
                }

                val sysInfo = runCatching { wm.getWallpaperInfo(WallpaperManager.FLAG_SYSTEM) }.getOrNull()
                val lockInfo = runCatching { wm.getWallpaperInfo(WallpaperManager.FLAG_LOCK) }.getOrNull()
                val sysIsOurs = isOurWallpaper(sysInfo)
                val lockIsOurs = isOurWallpaper(lockInfo)

                return when {
                    sysIsOurs && lockIsOurs -> WallpaperPlacement.BOTH
                    lockIsOurs -> WallpaperPlacement.LOCK_ONLY
                    sysIsOurs -> {
                        val hasSeparateLock = wm.getWallpaperId(WallpaperManager.FLAG_LOCK) > 0 || lockInfo != null
                        if (hasSeparateLock) WallpaperPlacement.SYSTEM_ONLY else WallpaperPlacement.BOTH
                    }
                    else -> WallpaperPlacement.BOTH
                }
            }

            return if (wm.getWallpaperId(WallpaperManager.FLAG_LOCK) > 0) {
                WallpaperPlacement.SYSTEM_ONLY
            } else {
                WallpaperPlacement.BOTH
            }
        }

        private fun isOurWallpaper(info: WallpaperInfo?): Boolean {
            return info != null && info.component == serviceComponent
        }

        private fun isScreenInteractive(): Boolean {
            return powerManager?.isInteractive != false
        }

        private fun isDeviceLocked(): Boolean {
            return keyguardManager?.isKeyguardLocked == true
        }

        private fun refreshClock() {
            if (canvasEngineInitialized()) canvasEngine.requestRender()
            withVideoPresenter { onClockChanged() }
        }

        private fun refreshPowerSaveState() {
            val isPowerSave = powerManager?.isPowerSaveMode == true
            val lowPower = batteryAdaptiveEnabled && isPowerSave
            if (canvasEngineInitialized()) canvasEngine.setLowPowerMode(lowPower)
            withVideoPresenter { setLowPowerMode(lowPower) }
        }

        /** [videoPresenter] is only created when SDK_INT >= Q; guard every call so lint honors the invariant. */
        private fun withVideoPresenter(block: VideoWallpaperPresenter.() -> Unit) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                videoPresenter?.block()
            }
        }
    }

    private companion object {
        const val TAG = "SkyLayerWallpaper"
        /** Longest side of the bitmap the wallpaper colors are read from. */
        const val COLOR_SAMPLE_MAX_PX = 256f

        /** Redraw this long after a computed light or moon change, so it has surely happened. */
        const val DAYLIGHT_FLIP_MARGIN_MS = 1_000L
    }
}
