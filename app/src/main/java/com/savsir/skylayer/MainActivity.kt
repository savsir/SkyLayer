package com.savsir.skylayer

import android.Manifest
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.savsir.skylayer.engine.SkyLayerWallpaperService
import com.savsir.skylayer.ui.studio.StudioScreen
import com.savsir.skylayer.ui.studio.StudioViewModel
import com.savsir.skylayer.ui.theme.SkyLayerTheme
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private val viewModel: StudioViewModel by viewModels()
    private var checkedRestoreAfterUpdate: Boolean = false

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
            openAppSettings()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val wallpaperStorage = (application as SkyLayerApp).container.wallpaperStorage

        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            SkyLayerTheme {
                StudioScreen(
                    uiState = uiState,
                    wallpaperStorage = wallpaperStorage,
                    onPickWallpaper = { launchPhotoPicker() },
                    onApplyWallpaper = { launchLiveWallpaperPicker() },
                    onRequestLocationPermission = {
                        locationPermissionLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                    },
                    onRequestBackgroundLocationPermission = { requestBackgroundLocation() },
                    viewModel = viewModel
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshPermissionState()
        checkAndRestoreWallpaperAfterReinstall()
    }

    /**
     * Must follow the foreground grant. On API 30+ the system shows no dialog for this permission
     * but opens its location settings page, where the user picks "Allow all the time".
     */
    private fun requestBackgroundLocation() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        backgroundLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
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
}
