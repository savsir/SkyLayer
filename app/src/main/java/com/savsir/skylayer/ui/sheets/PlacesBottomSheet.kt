package com.savsir.skylayer.ui.sheets

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.savsir.skylayer.R
import com.savsir.skylayer.domain.model.CitySearchResult
import com.savsir.skylayer.domain.model.SavedPlace
import com.savsir.skylayer.domain.model.SavedPlaces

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
    places: List<SavedPlace>,
    query: String,
    results: List<CitySearchResult>,
    isSearching: Boolean,
    hasSearched: Boolean,
    searchFailed: Boolean,
    onDismiss: () -> Unit,
    onOpenCurrentLocation: () -> Unit,
    onSelectPage: (Int) -> Unit,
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
                    modifier = Modifier.clickable(onClick = onOpenCurrentLocation)
                )

                places.forEachIndexed { index, place ->
                    ListItem(
                        headlineContent = { Text(text = place.name) },
                        leadingContent = {
                            Icon(imageVector = Icons.Rounded.Place, contentDescription = null)
                        },
                        trailingContent = {
                            IconButton(onClick = { onRemovePlace(place.id) }) {
                                Icon(
                                    imageVector = Icons.Rounded.Delete,
                                    contentDescription = stringResource(R.string.places_remove, place.name)
                                )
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
                    text = stringResource(R.string.places_full),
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
