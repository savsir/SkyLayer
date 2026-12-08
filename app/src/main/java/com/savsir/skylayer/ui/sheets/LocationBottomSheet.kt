package com.savsir.skylayer.ui.sheets

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.savsir.skylayer.R
import com.savsir.skylayer.data.location.backgroundLocationOptionLabel
import com.savsir.skylayer.domain.model.CitySearchResult
import com.savsir.skylayer.domain.model.LocationMode
import com.savsir.skylayer.domain.model.UserSettings
import com.savsir.skylayer.domain.model.WeatherState

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LocationBottomSheet(
    settings: UserSettings,
    weather: WeatherState,
    query: String,
    results: List<CitySearchResult>,
    isSearching: Boolean,
    hasSearched: Boolean,
    searchFailed: Boolean,
    hasLocationPermission: Boolean,
    hasBackgroundLocationPermission: Boolean,
    onDismiss: () -> Unit,
    onUseGps: () -> Unit,
    onUseManualCity: () -> Unit,
    onRequestLocationPermission: () -> Unit,
    onRequestBackgroundLocationPermission: () -> Unit,
    onQueryChange: (String, String) -> Unit,
    onSelectCity: (CitySearchResult) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val locales = LocalConfiguration.current.locales
    val localeTag = if (!locales.isEmpty) locales[0].toLanguageTag() else "en"
    var selectedMode by remember(settings.locationMode) { mutableStateOf(settings.locationMode) }
    val context = LocalContext.current
    val backgroundOptionLabel = remember(localeTag) { backgroundLocationOptionLabel(context) }
    // From API 30 the option is not in a dialog: the request opens the permission page instead
    val opensSettingsPage = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = stringResource(R.string.sheet_location_title),
                style = MaterialTheme.typography.headlineSmall
            )

            val gpsLabel = stringResource(R.string.sheet_location_mode_gps)
            val manualLabel = stringResource(R.string.sheet_location_mode_manual)

            ButtonGroup(
                modifier = Modifier.fillMaxWidth(),
                overflowIndicator = { menuState ->
                    ButtonGroupDefaults.OverflowIndicator(menuState = menuState)
                }
            ) {
                toggleableItem(
                    weight = 1f,
                    checked = selectedMode == LocationMode.GPS,
                    label = gpsLabel,
                    onCheckedChange = { checked ->
                        if (checked) {
                            selectedMode = LocationMode.GPS
                            if (hasLocationPermission) onUseGps() else onRequestLocationPermission()
                        }
                    }
                )
                toggleableItem(
                    weight = 1f,
                    checked = selectedMode == LocationMode.MANUAL_CITY,
                    label = manualLabel,
                    onCheckedChange = { checked ->
                        if (checked) {
                            selectedMode = LocationMode.MANUAL_CITY
                            if (settings.manualLatitude != null && settings.manualLongitude != null) {
                                onUseManualCity()
                            }
                        }
                    }
                )
            }

            if (weather.latitude != null && weather.longitude != null) {
                Text(
                    text = stringResource(
                        R.string.sheet_location_current_coords,
                        weather.latitude,
                        weather.longitude
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            AnimatedVisibility(visible = selectedMode == LocationMode.GPS && !hasLocationPermission) {
                FilledTonalButton(
                    onClick = onRequestLocationPermission,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MyLocation,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.size(8.dp))
                    Text(text = stringResource(R.string.sheet_location_use_gps))
                }
            }

            // In-app explanation shown before the system request, as the platform requires
            AnimatedVisibility(
                visible = selectedMode == LocationMode.GPS &&
                    hasLocationPermission &&
                    !hasBackgroundLocationPermission
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.sheet_location_background_title),
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        text = stringResource(R.string.sheet_location_background_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (opensSettingsPage) {
                        Text(
                            text = stringResource(R.string.sheet_location_background_hint, backgroundOptionLabel),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    FilledTonalButton(
                        onClick = onRequestBackgroundLocationPermission,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MyLocation,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.size(8.dp))
                        Text(
                            text = if (opensSettingsPage) {
                                stringResource(R.string.sheet_location_background_open)
                            } else {
                                stringResource(R.string.sheet_location_background_allow)
                            }
                        )
                    }
                }
            }

            AnimatedVisibility(visible = selectedMode == LocationMode.MANUAL_CITY) {
                CitySearch(
                    query = query,
                    results = results,
                    isSearching = isSearching,
                    hasSearched = hasSearched,
                    searchFailed = searchFailed,
                    onQueryChange = onQueryChange,
                    onSelectCity = onSelectCity
                )
            }
        }
    }
}
