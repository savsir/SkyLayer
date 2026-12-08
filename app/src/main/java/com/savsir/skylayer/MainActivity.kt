package com.savsir.skylayer

import android.Manifest
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.savsir.skylayer.data.location.backgroundLocationOptionLabel
import com.savsir.skylayer.engine.SkyLayerWallpaperService
import com.savsir.skylayer.engine.lockscreen.ShizukuLockWallpaper
import com.savsir.skylayer.ui.home.WeatherHomeScreen
import com.savsir.skylayer.ui.studio.SkyLayerSheetHost
import com.savsir.skylayer.ui.studio.StudioScreen
import com.savsir.skylayer.ui.studio.StudioViewModel
import com.savsir.skylayer.ui.theme.SkyLayerTheme
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

class MainActivity : AppCompatActivity() {

    private val viewModel: StudioViewModel by viewModels()
    private var checkedRestoreAfterUpdate: Boolean = false
    private var widgetPlaceRequest by mutableStateOf<WidgetPlaceRequest?>(null)
    private var widgetPlaceSeq = 0

    private data class WidgetPlaceRequest(val seq: Int, val placeId: String?)

    private val photoPickerLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.onWallpaperPicked(uri)
        }
    }

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.onLocationPermissionResult(granted)
    }

    private val backgroundLocationLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.refreshPermissionState()
        // After repeated denials the system stops asking and answers "denied" at once; the
        // permission can then only be changed on the app's settings page.
        if (!granted &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        ) {
            // App info has no direct link to the location page, so say where the option is
            Toast.makeText(
                this,
                getString(R.string.location_background_settings_hint, backgroundLocationOptionLabel(this)),
                Toast.LENGTH_LONG
            ).show()
            openAppSettings()
        }
    }

    /** A denial leaves the alert switches on; the settings sheet then offers the app's settings page. */
    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        viewModel.refreshPermissionState()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val wallpaperStorage = (application as SkyLayerApp).container.wallpaperStorage
        if (savedInstanceState == null) {
            handlePlaceIntent(intent)
        }

        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            SkyLayerTheme {
                val snackbarHostState = remember { SnackbarHostState() }
                // The weather screen is home; the wallpaper studio opens on top of it
                var showStudio by rememberSaveable { mutableStateOf(false) }
                BackHandler(enabled = showStudio) { showStudio = false }

                Box(modifier = Modifier.fillMaxSize()) {
                    AnimatedContent(
                        targetState = showStudio,
                        transitionSpec = {
                            (fadeIn() + scaleIn(initialScale = 0.94f)) togetherWith
                                (fadeOut() + scaleOut(targetScale = 1.04f))
                        },
                        label = "screen"
                    ) { studio ->
                        if (studio) {
                            StudioScreen(
                                uiState = uiState,
                                wallpaperStorage = wallpaperStorage,
                                onBack = { showStudio = false },
                                onPickWallpaper = { launchPhotoPicker() },
                                onApplyWallpaper = { launchLiveWallpaperPicker() },
                                onRequestLocationPermission = { requestLocationPermission() },
                                onApplyLockScreen = { requestLockScreenViaShizuku() },
                                viewModel = viewModel
                            )
                        } else {
                            WeatherHomeScreen(
                                uiState = uiState,
                                wallpaperStorage = wallpaperStorage,
                                viewModel = viewModel,
                                onOpenStudio = { showStudio = true },
                                onPickWallpaper = { launchPhotoPicker() },
                                onApplyWallpaper = { launchLiveWallpaperPicker() },
                                onRequestLocationPermission = { requestLocationPermission() }
                            )
                        }
                    }

                    SkyLayerSheetHost(
                        uiState = uiState,
                        snackbarHostState = snackbarHostState,
                        viewModel = viewModel,
                        onPickWallpaper = { launchPhotoPicker() },
                        onRequestLocationPermission = { requestLocationPermission() },
                        onRequestBackgroundLocationPermission = { requestBackgroundLocation() },
                        onRequestNotificationPermission = { requestNotificationPermission() },
                        onOpenAppSettings = { openAppSettings() }
                    )

                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .imePadding()
                    )
                }

                val placeRequest = widgetPlaceRequest
                LaunchedEffect(placeRequest, showStudio) {
                    if (placeRequest != null) {
                        viewModel.closeSheet()
                        if (showStudio) {
                            showStudio = false
                        } else {
                            viewModel.selectPlaceById(placeRequest.placeId)
                            widgetPlaceRequest = null
                        }
                    }
                }
            }
        }

        Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handlePlaceIntent(intent)
    }

    private fun handlePlaceIntent(intent: Intent?) {
        if (intent?.hasExtra(EXTRA_PLACE_ID) == true) {
            widgetPlaceRequest = WidgetPlaceRequest(++widgetPlaceSeq, intent.getStringExtra(EXTRA_PLACE_ID))
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshPermissionState()
        checkAndRestoreWallpaperAfterReinstall()
        viewModel.reassertLockScreen()
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
        super.onDestroy()
    }

    private val shizukuPermissionListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode != ShizukuLockWallpaper.PERMISSION_REQUEST_CODE) return@OnRequestPermissionResultListener
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                viewModel.applyLockScreenViaShizuku()
            } else {
                Toast.makeText(this, getString(R.string.studio_lock_shizuku_denied), Toast.LENGTH_LONG).show()
            }
        }

    /**
     * Entry point for the "apply to lock screen" action. Guides the user through Shizuku install /
     * start / permission, then binds SkyLayer to the lock screen (see [ShizukuLockWallpaper]).
     */
    private fun requestLockScreenViaShizuku() {
        when {
            !ShizukuLockWallpaper.isShizukuRunning() -> {
                val launch = ShizukuLockWallpaper.shizukuLaunchIntent(this)
                if (ShizukuLockWallpaper.isShizukuInstalled(this) && launch != null) {
                    // Installed but its service is not started: open Shizuku so the user can start it
                    Toast.makeText(this, getString(R.string.studio_lock_shizuku_start), Toast.LENGTH_LONG).show()
                    runCatching { startActivity(launch) }
                } else {
                    Toast.makeText(this, getString(R.string.studio_lock_shizuku_setup), Toast.LENGTH_LONG).show()
                    runCatching {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ShizukuLockWallpaper.SHIZUKU_DOWNLOAD_URL)))
                    }
                }
            }
            ShizukuLockWallpaper.isShizukuOutdated() ->
                Toast.makeText(this, getString(R.string.studio_lock_shizuku_outdated), Toast.LENGTH_LONG).show()
            ShizukuLockWallpaper.isPermissionGranted() ->
                viewModel.applyLockScreenViaShizuku()
            else -> ShizukuLockWallpaper.requestPermission()
        }
    }

    private fun requestLocationPermission() {
        locationPermissionLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
    }

    /**
     * Must follow the foreground grant. On API 30+ the system shows no dialog for this permission
     * but opens its location settings page, where the user picks "Allow all the time".
     */
    private fun requestBackgroundLocation() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        backgroundLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
    }

    /** Needed for alert notifications from API 33; earlier versions allow them without asking. */
    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun openAppSettings() {
        runCatching {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
            )
        }
    }

    private fun checkAndRestoreWallpaperAfterReinstall() {
        val prefs = (application as SkyLayerApp).container.preferences
        val currentUpdateTime = AppEnvironment.packageUpdateTime(this)
        val isActiveNow = AppEnvironment.isSkyLayerWallpaperActive(this)

        lifecycleScope.launch {
            val (wasActive, savedUpdateTime) = prefs.getWallpaperRestoreState()
            val wasReinstalled = savedUpdateTime != 0L && currentUpdateTime > savedUpdateTime
            if (wasReinstalled && wasActive && !isActiveNow && !checkedRestoreAfterUpdate) {
                checkedRestoreAfterUpdate = true
                prefs.saveWallpaperRestoreState(wasActive = true, lastUpdateTime = currentUpdateTime)
                Toast.makeText(
                    this@MainActivity,
                    getString(R.string.studio_wallpaper_restore_hint),
                    Toast.LENGTH_LONG
                ).show()
                launchLiveWallpaperPicker()
            } else {
                checkedRestoreAfterUpdate = true
                prefs.saveWallpaperRestoreState(wasActive = isActiveNow, lastUpdateTime = currentUpdateTime)
            }
        }
    }

    private fun launchPhotoPicker() {
        photoPickerLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
    }

    private fun launchLiveWallpaperPicker() {
        val directIntent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
            putExtra(
                WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                ComponentName(this@MainActivity, SkyLayerWallpaperService::class.java)
            )
        }
        val started = runCatching { startActivity(directIntent) }.isSuccess
        if (!started) {
            runCatching {
                startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER))
            }.onSuccess {
                Toast.makeText(
                    this,
                    getString(R.string.studio_wallpaper_applied_hint),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    companion object {
        const val EXTRA_PLACE_ID = "com.savsir.skylayer.EXTRA_PLACE_ID"
    }
}
