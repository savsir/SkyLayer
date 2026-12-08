package com.savsir.skylayer.ui.settings

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.savsir.skylayer.R
import com.savsir.skylayer.domain.model.ForecastModel
import com.savsir.skylayer.domain.model.ModelComparison
import com.savsir.skylayer.domain.model.ModelReading
import com.savsir.skylayer.domain.model.PrecipitationUnit
import com.savsir.skylayer.domain.model.UserSettings
import com.savsir.skylayer.domain.model.isPrecipitation
import com.savsir.skylayer.ui.components.iconVector
import com.savsir.skylayer.ui.format.UnitFormat
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private sealed interface ComparisonState {
    data object Loading : ComparisonState
    data class Loaded(val comparison: ModelComparison) : ComparisonState
    data object Failed : ComparisonState
}

/** The model's name as shown in the app; best match has a localized one. */
@Composable
internal fun ForecastModel.title(): String =
    if (this == ForecastModel.BEST_MATCH) stringResource(R.string.forecast_model_best_match) else displayName

/**
 * Every Open-Meteo model side by side for the current spot: now, and the next hours. Tapping a
 * model makes the app use it; the list stays open so the choice can be compared again.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ForecastModelSheet(
    settings: UserSettings,
    onLoad: suspend () -> Result<ModelComparison>,
    onSelect: (ForecastModel) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var loadKey by remember { mutableIntStateOf(0) }
    var state by remember { mutableStateOf<ComparisonState>(ComparisonState.Loading) }
    val currentOnLoad by rememberUpdatedState(onLoad)

    LaunchedEffect(loadKey) {
        state = ComparisonState.Loading
        state = currentOnLoad().fold(
            onSuccess = { ComparisonState.Loaded(it) },
            onFailure = { ComparisonState.Failed }
        )
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                bottom = 24.dp
            )
        ) {
            item {
                Header(
                    locationName = (state as? ComparisonState.Loaded)?.comparison?.locationName,
                    refreshing = state is ComparisonState.Loading,
                    onRefresh = { loadKey++ }
                )
            }
            when (val current = state) {
                ComparisonState.Loading -> item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 160.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }

                ComparisonState.Failed -> item {
                    Text(
                        text = stringResource(R.string.forecast_model_load_failed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp)
                    )
                }

                is ComparisonState.Loaded -> items(
                    items = current.comparison.readings,
                    key = { it.first.name }
                ) { (model, reading) ->
                    ModelCard(
                        model = model,
                        reading = reading.getOrNull(),
                        selected = model == settings.forecastModel,
                        settings = settings,
                        onClick = { onSelect(model) }
                    )
                }
            }
        }
    }
}

@Composable
private fun Header(locationName: String?, refreshing: Boolean, onRefresh: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.forecast_model_title),
                    style = MaterialTheme.typography.headlineSmall
                )
                if (!locationName.isNullOrBlank()) {
                    Text(
                        text = locationName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            IconButton(onClick = onRefresh, enabled = !refreshing) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = stringResource(R.string.forecast_model_refresh)
                )
            }
        }
        Text(
            text = stringResource(R.string.forecast_model_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ModelCard(
    model: ForecastModel,
    reading: ModelReading?,
    selected: Boolean,
    settings: UserSettings,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(20.dp)
    Surface(
        shape = shape,
        color = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick
            )
    ) {
        Column(
            modifier = Modifier.padding(start = 4.dp, end = 16.dp, top = 8.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = model.title(), style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = model.agency,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (reading != null) {
                    Icon(
                        imageVector = reading.effectType.iconVector(),
                        contentDescription = null,
                        modifier = Modifier.size(28.dp)
                    )
                    Text(
                        text = UnitFormat.temperature(reading.temperatureCelsius, settings.temperatureUnit),
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
            }

            val inset = Modifier.padding(start = 12.dp)
            if (reading == null) {
                Text(
                    text = stringResource(R.string.forecast_model_unavailable),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = inset
                )
                return@Column
            }

            val wet = reading.effectType.isPrecipitation()
            Text(
                text = stringResource(
                    R.string.forecast_model_now,
                    stringResource(reading.effectType.labelRes),
                    nowAmount(context, reading, settings.precipitationUnit)
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = if (wet) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                modifier = inset
            )
            Text(
                text = nextHoursSummary(context, reading, settings.precipitationUnit),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = inset
            )
            HourStrip(reading = reading, modifier = inset.padding(top = 4.dp))
        }
    }
}

@Composable
private fun HourStrip(reading: ModelReading, modifier: Modifier) {
    val context = LocalContext.current
    val locales = LocalConfiguration.current.locales
    val fallbackLocale = LocalLocale.current.platformLocale
    val locale = if (!locales.isEmpty) locales[0] else fallbackLocale
    val is24h = DateFormat.is24HourFormat(context)
    val formatter = remember(reading.utcOffsetSeconds, locale, is24h) {
        DateTimeFormatter.ofPattern(if (is24h) "HH:mm" else "h a", locale)
            .withZone(ZoneOffset.ofTotalSeconds(reading.utcOffsetSeconds))
    }
    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        reading.hours.forEach { hour ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = formatter.format(Instant.ofEpochMilli(hour.timeMillis)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Icon(
                    imageVector = hour.effectType.iconVector(),
                    contentDescription = stringResource(hour.effectType.labelRes),
                    modifier = Modifier
                        .padding(vertical = 2.dp)
                        .size(20.dp)
                )
                Text(
                    text = hour.precipitationProbability
                        ?.let { stringResource(R.string.forecast_model_percent, it) } ?: "–",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** Snow when the model has fresh snow, otherwise the precipitation amount; "trace" for next to nothing. */
private fun nowAmount(context: Context, reading: ModelReading, unit: PrecipitationUnit): String {
    val snow = reading.snowfallCm ?: 0.0
    val precip = reading.precipitationMm ?: 0.0
    return when {
        snow > 0.0 -> context.getString(R.string.forecast_model_snow, snowText(context, snow, unit))
        precip > 0.0 -> precipText(context, precip, unit)
        else -> context.getString(R.string.forecast_model_dry)
    }
}

private fun nextHoursSummary(context: Context, reading: ModelReading, unit: PrecipitationUnit): String {
    val parts = buildList {
        val precip = reading.precipitationNextHoursMm
        add(
            if (precip == null || precip <= 0.0) {
                context.getString(R.string.forecast_model_dry)
            } else {
                precipText(context, precip, unit)
            }
        )
        reading.snowfallNextHoursCm?.takeIf { it > 0.0 }?.let {
            add(context.getString(R.string.forecast_model_snow, snowText(context, it, unit)))
        }
        reading.precipitationProbabilityMax?.let {
            add(context.getString(R.string.forecast_model_probability, it))
        }
    }
    return context.getString(R.string.forecast_model_next_hours, reading.hours.size, parts.joinToString(" · "))
}

private fun precipText(context: Context, mm: Double, unit: PrecipitationUnit): String =
    if (mm < TRACE_MM) {
        context.getString(R.string.forecast_model_trace)
    } else {
        UnitFormat.precipitation(context, mm, unit)
    }

private fun snowText(context: Context, cm: Double, unit: PrecipitationUnit): String {
    if (cm < TRACE_SNOW_CM) return context.getString(R.string.forecast_model_trace)
    val locales = context.resources.configuration.locales
    val locale = if (!locales.isEmpty) locales[0] else Locale.getDefault()
    return when (unit) {
        PrecipitationUnit.MM -> context.getString(R.string.unit_snow_cm, String.format(locale, "%.1f", cm))
        PrecipitationUnit.INCH -> context.getString(R.string.unit_precip_inch, String.format(locale, "%.1f", cm / 2.54))
    }
}

/** Below this the amount rounds to zero in the display, yet is often what makes a model say rain or snow. */
private const val TRACE_MM = 0.05
private const val TRACE_SNOW_CM = 0.05
