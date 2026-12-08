package com.savsir.skylayer.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.savsir.skylayer.R
import com.savsir.skylayer.SkyLayerApp
import com.savsir.skylayer.domain.model.SkyLayerSnapshot
import com.savsir.skylayer.ui.format.UnitFormat
import com.savsir.skylayer.ui.theme.SkyLayerTheme
import com.savsir.skylayer.worker.WeatherSyncWorker
import kotlinx.coroutines.launch

/**
 * Lets the user choose whether a home screen widget tracks the current location or stays pinned
 * to one of their saved places.
 */
class WeatherWidgetConfigActivity : AppCompatActivity() {

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setResult(Activity.RESULT_CANCELED)

        val appWidgetId = intent?.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        val preferences = (application as SkyLayerApp).container.preferences

        setContent {
            SkyLayerTheme {
                val savedPlacesState by preferences.savedPlacesFlow.collectAsStateWithLifecycle(initialValue = null)
                val placeWeather by preferences.placeWeatherFlow.collectAsStateWithLifecycle(initialValue = emptyMap())
                val snapshot by preferences.snapshotFlow.collectAsStateWithLifecycle(initialValue = SkyLayerSnapshot())
                val widgetPlaces by preferences.widgetPlacesFlow.collectAsStateWithLifecycle(initialValue = null)

                val isLoaded = widgetPlaces != null && savedPlacesState != null
                val savedPlaces = savedPlacesState.orEmpty()

                var selectedPlaceId by rememberSaveable { mutableStateOf<String?>(null) }
                var initialized by rememberSaveable { mutableStateOf(false) }
                var isSaving by remember { mutableStateOf(false) }

                LaunchedEffect(widgetPlaces, savedPlacesState) {
                    val currentBindings = widgetPlaces ?: return@LaunchedEffect
                    val currentPlaces = savedPlacesState ?: return@LaunchedEffect
                    if (!initialized) {
                        val boundId = currentBindings[appWidgetId]
                        selectedPlaceId = boundId?.takeIf { id -> currentPlaces.any { it.id == id } }
                        initialized = true
                    } else if (selectedPlaceId != null && currentPlaces.none { it.id == selectedPlaceId }) {
                        selectedPlaceId = null
                    }
                }

                val temperatureUnit = snapshot.settings.temperatureUnit
                val currentTemp = snapshot.weather
                    .takeIf { it.updatedAtMillis > 0L }
                    ?.let { UnitFormat.temperature(it.temperatureCelsius, temperatureUnit) }

                Scaffold(
                    topBar = {
                        TopAppBar(
                            title = { Text(stringResource(R.string.widget_config_title)) }
                        )
                    },
                    bottomBar = {
                        Button(
                            onClick = {
                                if (!isLoaded || isSaving) return@Button
                                isSaving = true
                                lifecycleScope.launch {
                                    preferences.setWidgetPlace(appWidgetId, selectedPlaceId)
                                    runCatching {
                                        val mgr = GlanceAppWidgetManager(this@WeatherWidgetConfigActivity)
                                        WeatherWidget().update(
                                            this@WeatherWidgetConfigActivity,
                                            mgr.getGlanceIdBy(appWidgetId)
                                        )
                                    }
                                    val pickedId = selectedPlaceId
                                    if (pickedId != null && placeWeather[pickedId] == null) {
                                        WeatherSyncWorker.refreshNow(this@WeatherWidgetConfigActivity)
                                    }
                                    setResult(
                                        Activity.RESULT_OK,
                                        Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                                    )
                                    finish()
                                }
                            },
                            enabled = isLoaded && !isSaving,
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(horizontal = 24.dp, vertical = 16.dp)
                        ) {
                            Text(stringResource(R.string.widget_config_save))
                        }
                    }
                ) { innerPadding ->
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        item(key = "subtitle") {
                            Text(
                                text = stringResource(R.string.widget_config_subtitle),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
                            )
                        }
                        item(key = "current_location") {
                            WidgetPlaceOptionRow(
                                title = stringResource(R.string.widget_config_current_location),
                                subtitle = stringResource(R.string.widget_config_current_desc),
                                temperature = currentTemp,
                                selected = selectedPlaceId == null,
                                enabled = isLoaded,
                                onClick = { selectedPlaceId = null }
                            )
                        }
                        items(savedPlaces, key = { it.id }) { place ->
                            val cachedTemp = placeWeather[place.id]
                                ?.takeIf { it.weather.updatedAtMillis > 0L }
                                ?.let { UnitFormat.temperature(it.weather.temperatureCelsius, temperatureUnit) }
                            WidgetPlaceOptionRow(
                                title = place.name,
                                subtitle = null,
                                temperature = cachedTemp,
                                selected = selectedPlaceId == place.id,
                                enabled = isLoaded,
                                onClick = { selectedPlaceId = place.id }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WidgetPlaceOptionRow(
    title: String,
    subtitle: String?,
    temperature: String?,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onClick
            )
            .padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 16.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (temperature != null) {
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = temperature,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
