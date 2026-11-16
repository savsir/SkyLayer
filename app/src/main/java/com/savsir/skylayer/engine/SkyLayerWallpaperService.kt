package com.savsir.skylayer.engine

import android.app.KeyguardManager
import android.app.WallpaperInfo
import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import androidx.core.content.ContextCompat
import com.savsir.skylayer.SkyLayerApp
import com.savsir.skylayer.domain.model.EffectDuration
import com.savsir.skylayer.engine.canvas.CanvasWallpaperEngine
import com.savsir.skylayer.engine.canvas.CssWeatherOverlayRenderer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class SkyLayerWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = SkyLayerEngine()

    private inner class SkyLayerEngine : Engine() {

        private val appContainer
            get() = (applicationContext as SkyLayerApp).container

        private val renderer = CssWeatherOverlayRenderer(
            context = applicationContext,
            storage = appContainer.wallpaperStorage,
            autoFadeEnabled = true,
            usePreviewOverride = false,
            smoothPrecipitation = true
        )
        private val canvasEngine = CanvasWallpaperEngine(renderer)
        private val coordinator = WallpaperEffectCoordinator()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

        private var currentHolder: SurfaceHolder? = null
        private var snapshotJob: Job? = null
        private var thermalJob: Job? = null
        private var lastEffectDuration: EffectDuration? = null
        private var batteryAdaptiveEnabled: Boolean = true
        private var replayOnHomeReturn: Boolean = false
        private var engineVisible: Boolean = false
        private var cachedWallpaperFlags: Int = 0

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
            }
        }

        override fun onCreate(surfaceHolder: SurfaceHolder?) {
            super.onCreate(surfaceHolder)
            runCatching {
                val initial = runBlocking(Dispatchers.IO) {
                    appContainer.preferences.snapshotFlow.first()
                }
                batteryAdaptiveEnabled = initial.config.batterySaverAdaptive
                replayOnHomeReturn = initial.settings.replayOnHomeReturn
                lastEffectDuration = initial.settings.effectDuration
                renderer.updateSnapshot(initial)
            }
            canvasEngine.start()
            appContainer.thermalMonitor.acquire()
            thermalJob = scope.launch {
                appContainer.thermalMonitor.level.collect { level ->
                    canvasEngine.setThermalLevel(level)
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
                ContextCompat.RECEIVER_EXPORTED
            )
            val screenFilter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            ContextCompat.registerReceiver(
                this@SkyLayerWallpaperService,
                screenStateReceiver,
                screenFilter,
                ContextCompat.RECEIVER_EXPORTED
            )

            applyEffectAction(
                coordinator.onEngineCreated(
                    placement = resolvePlacement(),
                    isInteractive = isScreenInteractive(),
                    isKeyguardLocked = isDeviceLocked()
                )
            )

            snapshotJob = scope.launch {
                appContainer.preferences.snapshotFlow.collectLatest { snapshot ->
                    batteryAdaptiveEnabled = snapshot.config.batterySaverAdaptive
                    replayOnHomeReturn = snapshot.settings.replayOnHomeReturn
                    val durationChanged = lastEffectDuration != null &&
                        lastEffectDuration != snapshot.settings.effectDuration
                    lastEffectDuration = snapshot.settings.effectDuration
                    renderer.updateSnapshot(snapshot)
                    if (durationChanged) {
                        val action = coordinator.onDurationSettingChanged(
                            placement = resolvePlacement(),
                            isInteractive = isScreenInteractive(),
                            isKeyguardLocked = isDeviceLocked()
                        )
                        applyEffectAction(action)
                    }
                    canvasEngine.requestRender()
                    refreshPowerSaveState()
                }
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
            canvasEngine.onSurfaceAvailable(holder, frame.width(), frame.height())
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            if (holder === currentHolder) {
                canvasEngine.onSurfaceSizeChanged(width, height)
            } else {
                currentHolder = holder
                canvasEngine.onSurfaceAvailable(holder, width, height)
            }
        }

        override fun onSurfaceRedrawNeeded(holder: SurfaceHolder) {
            super.onSurfaceRedrawNeeded(holder)
            if (holder !== currentHolder) {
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
            canvasEngine.onSurfaceDestroyed()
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
            }
            canvasEngine.setVisible(visible)
        }

        override fun onDestroy() {
            runCatching { unregisterReceiver(powerSaveReceiver) }
            runCatching { unregisterReceiver(screenStateReceiver) }
            snapshotJob?.cancel()
            thermalJob?.cancel()
            appContainer.thermalMonitor.release()
            scope.cancel()
            canvasEngine.release()
            super.onDestroy()
        }

        private fun applyEffectAction(action: EffectAction) {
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
                val sysInfo = runCatching { wm.getWallpaperInfo(WallpaperManager.FLAG_SYSTEM) }.getOrNull()
                val lockInfo = runCatching { wm.getWallpaperInfo(WallpaperManager.FLAG_LOCK) }.getOrNull()
                val sysIsOurs = isOurWallpaper(sysInfo)
                val lockIsOurs = isOurWallpaper(lockInfo)

                return when {
                    (hasSystemFlag && hasLockFlag) || (sysIsOurs && lockIsOurs) -> WallpaperPlacement.BOTH
                    hasLockFlag -> WallpaperPlacement.LOCK_ONLY
                    hasSystemFlag -> WallpaperPlacement.SYSTEM_ONLY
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

        private fun refreshPowerSaveState() {
            val isPowerSave = powerManager?.isPowerSaveMode == true
            canvasEngine.setLowPowerMode(batteryAdaptiveEnabled && isPowerSave)
        }
    }
}
