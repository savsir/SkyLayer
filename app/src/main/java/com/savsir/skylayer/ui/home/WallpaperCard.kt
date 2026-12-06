package com.savsir.skylayer.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.savsir.skylayer.R
import com.savsir.skylayer.data.local.WallpaperStorage
import com.savsir.skylayer.ui.components.WeatherPreviewSurface
import com.savsir.skylayer.ui.studio.StudioUiState

@Composable
internal fun WallpaperCard(
    uiState: StudioUiState,
    wallpaperStorage: WallpaperStorage,
    onOpenStudio: () -> Unit,
    onPickWallpaper: () -> Unit,
    onApplyWallpaper: () -> Unit,
    isPageActive: Boolean = true
) {
    val hasWallpaper = uiState.snapshot.config.hasBackground
    var isOnScreen by remember { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(32.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .padding(8.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .onGloballyPositioned { coords ->
                        val win = coords.boundsInWindow()
                        isOnScreen = coords.isAttached && win.height > 1f && win.width > 1f
                    }
            ) {
                WeatherPreviewSurface(
                    snapshot = uiState.snapshot,
                    wallpaperStorage = wallpaperStorage,
                    modifier = Modifier.fillMaxSize(),
                    isThrottled = uiState.transient.activeSheet != null,
                    isVisible = isOnScreen && isPageActive &&
                        uiState.transient.activeSheet != com.savsir.skylayer.ui.studio.StudioSheet.SETTINGS
                )
                // Covers the preview: a tap opens the Studio and the pinch-zoom stays there
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(onClick = onOpenStudio)
                )
            }
            WallpaperCardText(
                hasWallpaper = hasWallpaper,
                onOpenStudio = onOpenStudio,
                onPickWallpaper = onPickWallpaper,
                onApplyWallpaper = onApplyWallpaper
            )
        }
    }
}

@Composable
internal fun WallpaperCardText(
    hasWallpaper: Boolean,
    onOpenStudio: () -> Unit,
    onPickWallpaper: () -> Unit,
    onApplyWallpaper: () -> Unit
) {
    Column(
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = stringResource(R.string.home_wallpaper_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onOpenStudio, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.home_wallpaper_open), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            }
            FilledTonalButton(
                onClick = if (hasWallpaper) onApplyWallpaper else onPickWallpaper,
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = stringResource(
                        if (hasWallpaper) R.string.studio_apply_wallpaper else R.string.studio_empty_cta
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
