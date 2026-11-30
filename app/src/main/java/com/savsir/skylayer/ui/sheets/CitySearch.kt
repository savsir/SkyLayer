package com.savsir.skylayer.ui.sheets

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.savsir.skylayer.R
import com.savsir.skylayer.domain.model.CitySearchResult

/**
 * City search field with its results below (searching, failed, no results and empty states),
 * shared by the location sheet and the places sheet. [onQueryChange] gets the query and the
 * device's language tag; [enabled] false locks both the field and the results.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun CitySearch(
    query: String,
    results: List<CitySearchResult>,
    isSearching: Boolean,
    hasSearched: Boolean,
    searchFailed: Boolean,
    onQueryChange: (String, String) -> Unit,
    onSelectCity: (CitySearchResult) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    autoFocus: Boolean = false
) {
    val localeTag = LocalConfiguration.current.locales[0]?.toLanguageTag() ?: "en"
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(autoFocus) {
        if (autoFocus) focusRequester.requestFocus()
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = { onQueryChange(it, localeTag) },
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester),
            enabled = enabled,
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
                                modifier = Modifier.clickable(enabled = enabled) { onSelectCity(city) }
                            )
                        }
                    }
                }
            }
        }
    }
}
