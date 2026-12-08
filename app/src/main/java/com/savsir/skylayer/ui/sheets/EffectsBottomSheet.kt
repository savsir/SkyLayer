package com.savsir.skylayer.ui.sheets

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.savsir.skylayer.R
import com.savsir.skylayer.domain.model.EffectSourceMode
import com.savsir.skylayer.domain.model.PreviewDaylightMode
import com.savsir.skylayer.domain.model.WallpaperConfig
import com.savsir.skylayer.domain.model.WeatherEffectType
import com.savsir.skylayer.ui.components.iconVector
import com.savsir.skylayer.ui.studio.MINUTES_PER_DAY
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
    ExperimentalLayoutApi::class
)
@Composable
fun EffectsBottomSheet(
    config: WallpaperConfig,
    resolvedPreviewEffect: WeatherEffectType,
    previewTimeOfDayMinutes: Int?,
    onPreviewTimeOfDayChanged: (Int?) -> Unit,
    onDismiss: () -> Unit,
    onSourceModeChanged: (EffectSourceMode) -> Unit,
    onPreviewEffectSelected: (WeatherEffectType) -> Unit,
    onPreviewDaylightModeChanged: (PreviewDaylightMode) -> Unit,
    onIntensityChanged: (Float) -> Unit,
    utcOffsetSeconds: Int? = null
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        scrimColor = Color.Transparent,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.94f),
        // A translucent container matches no scheme color, so contentColorFor() cannot derive the
        // text color and falls back to black, which is unreadable in dark mode
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = stringResource(R.string.sheet_effects_title),
                style = MaterialTheme.typography.headlineSmall
            )

            Text(
                text = stringResource(R.string.sheet_effects_mode_label),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            val liveLabel = stringResource(R.string.sheet_effects_mode_live)
            val previewLabel = stringResource(R.string.sheet_effects_mode_preview)

            ButtonGroup(
                modifier = Modifier.fillMaxWidth(),
                overflowIndicator = { menuState ->
                    ButtonGroupDefaults.OverflowIndicator(menuState = menuState)
                }
            ) {
                toggleableItem(
                    weight = 1f,
                    checked = config.sourceMode == EffectSourceMode.LIVE,
                    label = liveLabel,
                    onCheckedChange = { checked ->
                        if (checked) onSourceModeChanged(EffectSourceMode.LIVE)
                    }
                )
                toggleableItem(
                    weight = 1f,
                    checked = config.sourceMode == EffectSourceMode.PREVIEW,
                    label = previewLabel,
                    onCheckedChange = { checked ->
                        if (checked) onSourceModeChanged(EffectSourceMode.PREVIEW)
                    }
                )
            }

            Text(
                text = stringResource(R.string.sheet_effects_daylight_label),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            val autoTimeLabel = stringResource(R.string.sheet_effects_daylight_auto)
            val dayLabel = stringResource(R.string.sheet_effects_daylight_day)
            val nightLabel = stringResource(R.string.sheet_effects_daylight_night)

            ButtonGroup(
                modifier = Modifier.fillMaxWidth(),
                overflowIndicator = { menuState ->
                    ButtonGroupDefaults.OverflowIndicator(menuState = menuState)
                }
            ) {
                toggleableItem(
                    weight = 1f,
                    checked = config.previewDaylightMode == PreviewDaylightMode.AUTO,
                    label = autoTimeLabel,
                    onCheckedChange = { checked ->
                        if (checked) onPreviewDaylightModeChanged(PreviewDaylightMode.AUTO)
                    }
                )
                toggleableItem(
                    weight = 1f,
                    checked = config.previewDaylightMode == PreviewDaylightMode.DAY,
                    label = dayLabel,
                    onCheckedChange = { checked ->
                        if (checked) onPreviewDaylightModeChanged(PreviewDaylightMode.DAY)
                    }
                )
                toggleableItem(
                    weight = 1f,
                    checked = config.previewDaylightMode == PreviewDaylightMode.NIGHT,
                    label = nightLabel,
                    onCheckedChange = { checked ->
                        if (checked) onPreviewDaylightModeChanged(PreviewDaylightMode.NIGHT)
                    }
                )
            }

            DayFlowSlider(
                minutes = previewTimeOfDayMinutes,
                onMinutesChange = onPreviewTimeOfDayChanged,
                utcOffsetSeconds = utcOffsetSeconds
            )

            Text(
                text = stringResource(R.string.sheet_effects_condition_label),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                WeatherEffectType.entries.forEach { effect ->
                    val isSelected = config.sourceMode == EffectSourceMode.PREVIEW &&
                        resolvedPreviewEffect == effect
                    FilterChip(
                        selected = isSelected,
                        onClick = { onPreviewEffectSelected(effect) },
                        label = { Text(text = stringResource(effect.labelRes)) },
                        leadingIcon = {
                            Icon(
                                imageVector = effect.iconVector(),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    )
                }
            }

            HorizontalDivider()

            var draftIntensity by remember(config.intensity) { mutableFloatStateOf(config.intensity) }
            ExpressiveTuningSlider(
                label = stringResource(R.string.sheet_effects_intensity),
                value = draftIntensity,
                onValueChange = { draftIntensity = it },
                onValueChangeFinished = { onIntensityChanged(draftIntensity) }
            )
        }
    }
}

/**
 * Moves the Studio preview through today: golden hour, twilight, night and the moon follow.
 * Null follows the clock; the label then says "Now".
 */
@Composable
private fun DayFlowSlider(
    minutes: Int?,
    onMinutesChange: (Int?) -> Unit,
    utcOffsetSeconds: Int? = null
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val fallbackLocale = LocalLocale.current.platformLocale
    val locale = if (!configuration.locales.isEmpty) configuration.locales[0] else fallbackLocale
    val is24h = DateFormat.is24HourFormat(context)
    val timeFormatter = remember(locale, is24h) {
        DateTimeFormatter.ofPattern(if (is24h) "HH:mm" else "h:mm a", locale)
    }
    val zone = utcOffsetSeconds?.let { ZoneOffset.ofTotalSeconds(it) } ?: ZoneId.systemDefault()
    val nowMinutes = LocalTime.now(zone).let { it.hour * 60 + it.minute }
    val shown = minutes ?: nowMinutes
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.sheet_effects_day_flow_label),
                style = MaterialTheme.typography.bodyMedium
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (minutes == null) {
                        stringResource(R.string.sheet_effects_day_flow_now)
                    } else {
                        LocalTime.of((shown / 60).coerceIn(0, 23), (shown % 60).coerceIn(0, 59))
                            .format(timeFormatter)
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                if (minutes != null) {
                    TextButton(onClick = { onMinutesChange(null) }) {
                        Text(text = stringResource(R.string.sheet_effects_day_flow_reset))
                    }
                }
            }
        }
        Slider(
            value = shown.toFloat(),
            onValueChange = { onMinutesChange(it.roundToInt()) },
            valueRange = 0f..(MINUTES_PER_DAY - 1).toFloat()
        )
    }
}

@Composable
private fun ExpressiveTuningSlider(
    label: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                text = stringResource(R.string.sheet_effects_percent_value, (value * 100f).roundToInt()),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = 0f..1f
        )
    }
}
