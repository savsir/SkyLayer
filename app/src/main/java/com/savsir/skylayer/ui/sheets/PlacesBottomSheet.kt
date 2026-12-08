package com.savsir.skylayer.ui.sheets

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.savsir.skylayer.R
import com.savsir.skylayer.domain.model.CitySearchResult
import com.savsir.skylayer.domain.model.PlaceWeather
import com.savsir.skylayer.domain.model.SavedPlace
import com.savsir.skylayer.domain.model.SavedPlaces
import com.savsir.skylayer.domain.model.TemperatureUnit
import com.savsir.skylayer.domain.model.UserSettings
import com.savsir.skylayer.domain.model.WeatherState
import com.savsir.skylayer.ui.components.iconVector
import com.savsir.skylayer.ui.format.UnitFormat

/**
 * The home pages: the current location first (it opens the location sheet, since it is the one
 * the wallpaper follows), then the saved places, and a city search to add more.
 *
 * [focusSearch] puts the cursor in the city search right away, for the add button.
 * [onSelectPage] gets the home pager page of a saved place (its list index + 1).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlacesBottomSheet(
    currentLocationName: String,
    currentWeather: WeatherState,
    places: List<SavedPlace>,
    placeWeather: Map<String, PlaceWeather>,
    settings: UserSettings,
    query: String,
    results: List<CitySearchResult>,
    isSearching: Boolean,
    hasSearched: Boolean,
    searchFailed: Boolean,
    onDismiss: () -> Unit,
    onOpenCurrentLocation: () -> Unit,
    onSelectPage: (Int) -> Unit,
    onMovePlace: (String, Int) -> Unit,
    onRemovePlace: (String) -> Unit,
    onQueryChange: (String, String) -> Unit,
    onAddPlace: (CitySearchResult) -> Unit,
    focusSearch: Boolean = false
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isFull = places.size >= SavedPlaces.MAX_PLACES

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
                text = stringResource(R.string.sheet_places_title),
                style = MaterialTheme.typography.headlineSmall
            )

            Column {
                ListItem(
                    headlineContent = { Text(text = currentLocationName) },
                    supportingContent = { Text(text = stringResource(R.string.places_current_row)) },
                    leadingContent = {
                        Icon(
                            imageVector = Icons.Rounded.LocationOn,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    },
                    trailingContent = if (currentWeather.updatedAtMillis > 0L) {
                        {
                            PlaceWeatherBadge(
                                weather = currentWeather,
                                unit = settings.temperatureUnit,
                                iconSize = 18.dp,
                                iconTint = MaterialTheme.colorScheme.primary,
                                textStyle = MaterialTheme.typography.titleSmall,
                                textColor = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    } else {
                        null
                    },
                    modifier = Modifier.clickable(onClick = onOpenCurrentLocation)
                )

                places.forEachIndexed { index, place ->
                    val cachedWeather = placeWeather[place.id]?.weather
                    ListItem(
                        headlineContent = { Text(text = place.name) },
                        supportingContent = if (cachedWeather != null && cachedWeather.updatedAtMillis > 0L) {
                            {
                                PlaceWeatherBadge(
                                    weather = cachedWeather,
                                    unit = settings.temperatureUnit,
                                    iconSize = 16.dp,
                                    iconTint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textStyle = MaterialTheme.typography.bodySmall,
                                    textColor = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            null
                        },
                        leadingContent = {
                            Icon(imageVector = Icons.Rounded.Place, contentDescription = null)
                        },
                        trailingContent = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (places.size > 1) {
                                    IconButton(
                                        onClick = { onMovePlace(place.id, -1) },
                                        enabled = index > 0,
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.KeyboardArrowUp,
                                            contentDescription = stringResource(R.string.places_move_up, place.name)
                                        )
                                    }
                                    IconButton(
                                        onClick = { onMovePlace(place.id, 1) },
                                        enabled = index < places.lastIndex,
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.KeyboardArrowDown,
                                            contentDescription = stringResource(R.string.places_move_down, place.name)
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { onRemovePlace(place.id) },
                                    modifier = if (places.size > 1) Modifier.size(36.dp) else Modifier
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Delete,
                                        contentDescription = stringResource(R.string.places_remove, place.name)
                                    )
                                }
                            }
                        },
                        modifier = Modifier.clickable { onSelectPage(index + 1) }
                    )
                }
            }

            Text(
                text = stringResource(R.string.places_add_title),
                style = MaterialTheme.typography.titleSmall
            )
            if (isFull) {
                Text(
                    text = stringResource(R.string.places_full, SavedPlaces.MAX_PLACES),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            CitySearch(
                query = query,
                results = results,
                isSearching = isSearching,
                hasSearched = hasSearched,
                searchFailed = searchFailed,
                onQueryChange = onQueryChange,
                onSelectCity = onAddPlace,
                enabled = !isFull,
                autoFocus = focusSearch && !isFull
            )
        }
    }
}

@Composable
private fun PlaceWeatherBadge(
    weather: WeatherState,
    unit: TemperatureUnit,
    iconSize: Dp,
    iconTint: Color,
    textStyle: TextStyle,
    textColor: Color
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = weather.resolveEffectType().iconVector(),
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(iconSize)
        )
        Text(
            text = UnitFormat.temperature(weather.temperatureCelsius, unit),
            style = textStyle,
            color = textColor
        )
    }
}
