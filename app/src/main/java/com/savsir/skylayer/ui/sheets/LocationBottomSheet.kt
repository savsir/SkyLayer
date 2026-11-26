package com.savsir.skylayer.ui.sheets

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
    val localeTag = LocalConfiguration.current.locales[0]?.toLanguageTag() ?: "en"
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
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { onQueryChange(it, localeTag) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        placeholder = { Text(text = stringResource(R.string.sheet_location_search_hint)) },
                        leadingIcon = {
                            Icon(imageVector = Icons.Rounded.Search, contentDescription = null)
                        }
                    )

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp)
                    ) {
                        when {
                            isSearching -> {
                                LoadingIndicator(modifier = Modifier.align(Alignment.Center))
                            }
                            searchFailed -> {
                                Text(
                                    text = stringResource(R.string.sheet_location_search_error),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.align(Alignment.Center)
                                )
                            }
                            hasSearched && results.isEmpty() -> {
                                Text(
                                    text = stringResource(R.string.sheet_location_search_no_results),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.align(Alignment.Center)
                                )
                            }
                            results.isEmpty() -> {
                                Text(
                                    text = stringResource(R.string.sheet_location_search_empty),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.align(Alignment.Center)
                                )
                            }
                            else -> {
                                LazyColumn(modifier = Modifier.fillMaxWidth()) {
                                    items(results) { city ->
                                        val subtitle = listOfNotNull(
                                            city.admin1?.takeIf { it.isNotBlank() },
                                            city.country.takeIf { it.isNotBlank() }
                                        ).joinToString(", ")

                                        ListItem(
                                            headlineContent = { Text(text = city.name) },
                                            supportingContent = if (subtitle.isNotBlank()) {
                                                { Text(text = subtitle) }
                                            } else null,
                                            leadingContent = {
                                                Icon(
                                                    imageVector = Icons.Rounded.LocationOn,
                                                    contentDescription = null
                                                )
                                            },
                                            modifier = Modifier.clickable { onSelectCity(city) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
