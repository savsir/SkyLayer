package com.savsir.skylayer.ui.sheets

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.savsir.skylayer.R
import com.savsir.skylayer.domain.model.AppLanguage
import com.savsir.skylayer.domain.model.EffectDuration
import com.savsir.skylayer.domain.model.SyncInterval
import com.savsir.skylayer.domain.model.PrecipitationUnit
import com.savsir.skylayer.domain.model.PressureUnit
import com.savsir.skylayer.domain.model.TemperatureUnit
import com.savsir.skylayer.domain.model.WindSpeedUnit
import com.savsir.skylayer.domain.model.UserSettings
import com.savsir.skylayer.domain.model.WallpaperConfig
import com.savsir.skylayer.domain.model.WeatherAlertType
import com.savsir.skylayer.domain.model.WeatherProviderType

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
    ExperimentalLayoutApi::class
)
@Composable
fun SettingsBottomSheet(
    settings: UserSettings,
    config: WallpaperConfig,
    onDismiss: () -> Unit,
    onLanguageChanged: (AppLanguage) -> Unit,
    onProviderChanged: (WeatherProviderType) -> Unit,
    onSaveApiKey: (String) -> Unit,
    onSyncIntervalChanged: (SyncInterval) -> Unit,
    onTemperatureUnitChanged: (TemperatureUnit) -> Unit,
    onWindSpeedUnitChanged: (WindSpeedUnit) -> Unit,
    onPressureUnitChanged: (PressureUnit) -> Unit,
    onPrecipitationUnitChanged: (PrecipitationUnit) -> Unit,
    onEffectDurationChanged: (EffectDuration) -> Unit,
    onReplayOnHomeReturnChanged: (Boolean) -> Unit,
    onBatterySaverChanged: (Boolean) -> Unit,
    canNotify: Boolean,
    onAlertEnabledChanged: (WeatherAlertType, Boolean) -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenPrivacy: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var apiKeyInput by rememberSaveable(settings.openWeatherApiKey) {
        mutableStateOf(settings.openWeatherApiKey)
    }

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
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = stringResource(R.string.sheet_settings_title),
                style = MaterialTheme.typography.headlineSmall
            )

            // Language selection
            Text(
                text = stringResource(R.string.settings_language_title),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            val langSystem = stringResource(R.string.settings_language_system)
            val langEn = stringResource(R.string.settings_language_en)
            val langTr = stringResource(R.string.settings_language_tr)

            ButtonGroup(
                modifier = Modifier.fillMaxWidth(),
                overflowIndicator = { menuState ->
                    ButtonGroupDefaults.OverflowIndicator(menuState = menuState)
                }
            ) {
                toggleableItem(
                    weight = 1f,
                    checked = settings.language == AppLanguage.SYSTEM,
                    label = langSystem,
                    onCheckedChange = { if (it) onLanguageChanged(AppLanguage.SYSTEM) }
                )
                toggleableItem(
                    weight = 1f,
                    checked = settings.language == AppLanguage.ENGLISH,
                    label = langEn,
                    onCheckedChange = { if (it) onLanguageChanged(AppLanguage.ENGLISH) }
                )
                toggleableItem(
                    weight = 1f,
                    checked = settings.language == AppLanguage.TURKISH,
                    label = langTr,
                    onCheckedChange = { if (it) onLanguageChanged(AppLanguage.TURKISH) }
                )
            }

            HorizontalDivider()

            // Weather provider
            Text(
                text = stringResource(R.string.settings_provider_title),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            ProviderOptionRow(
                title = stringResource(R.string.settings_provider_open_meteo),
                subtitle = stringResource(R.string.settings_provider_open_meteo_desc),
                selected = settings.providerType == WeatherProviderType.OPEN_METEO,
                onClick = { onProviderChanged(WeatherProviderType.OPEN_METEO) }
            )

            ProviderOptionRow(
                title = stringResource(R.string.settings_provider_openweathermap),
                subtitle = stringResource(R.string.settings_provider_openweathermap_desc),
                selected = settings.providerType == WeatherProviderType.OPEN_WEATHER_MAP,
                onClick = { onProviderChanged(WeatherProviderType.OPEN_WEATHER_MAP) }
            )

            if (settings.providerType == WeatherProviderType.OPEN_WEATHER_MAP) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = apiKeyInput,
                        onValueChange = { apiKeyInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(text = stringResource(R.string.settings_owm_api_key_label)) },
                        placeholder = { Text(text = stringResource(R.string.settings_owm_api_key_hint)) },
                        visualTransformation = PasswordVisualTransformation()
                    )
                    FilledTonalButton(
                        onClick = { onSaveApiKey(apiKeyInput) },
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text(text = stringResource(R.string.settings_save_api_key))
                    }
                }
            }

            HorizontalDivider()

            // Sync interval
            Text(
                text = stringResource(R.string.settings_sync_interval_title),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            val int30 = stringResource(R.string.settings_interval_30m)
            val int60 = stringResource(R.string.settings_interval_1h)
            val int180 = stringResource(R.string.settings_interval_3h)

            ButtonGroup(
                modifier = Modifier.fillMaxWidth(),
                overflowIndicator = { menuState ->
                    ButtonGroupDefaults.OverflowIndicator(menuState = menuState)
                }
            ) {
                toggleableItem(
                    weight = 1f,
                    checked = settings.syncInterval == SyncInterval.THIRTY_MINUTES,
                    label = int30,
                    onCheckedChange = { if (it) onSyncIntervalChanged(SyncInterval.THIRTY_MINUTES) }
                )
                toggleableItem(
                    weight = 1f,
                    checked = settings.syncInterval == SyncInterval.ONE_HOUR,
                    label = int60,
                    onCheckedChange = { if (it) onSyncIntervalChanged(SyncInterval.ONE_HOUR) }
                )
                toggleableItem(
                    weight = 1f,
                    checked = settings.syncInterval == SyncInterval.THREE_HOURS,
                    label = int180,
                    onCheckedChange = { if (it) onSyncIntervalChanged(SyncInterval.THREE_HOURS) }
                )
            }

            // Temperature unit
            Text(
                text = stringResource(R.string.settings_units_title),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            val unitC = stringResource(R.string.settings_unit_celsius)
            val unitF = stringResource(R.string.settings_unit_fahrenheit)

            ButtonGroup(
                modifier = Modifier.fillMaxWidth(),
                overflowIndicator = { menuState ->
                    ButtonGroupDefaults.OverflowIndicator(menuState = menuState)
                }
            ) {
                toggleableItem(
                    weight = 1f,
                    checked = settings.temperatureUnit == TemperatureUnit.CELSIUS,
                    label = unitC,
                    onCheckedChange = { if (it) onTemperatureUnitChanged(TemperatureUnit.CELSIUS) }
                )
                toggleableItem(
                    weight = 1f,
                    checked = settings.temperatureUnit == TemperatureUnit.FAHRENHEIT,
                    label = unitF,
                    onCheckedChange = { if (it) onTemperatureUnitChanged(TemperatureUnit.FAHRENHEIT) }
                )
            }

            Text(
                text = stringResource(R.string.settings_unit_wind_title),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            ButtonGroup(
                modifier = Modifier.fillMaxWidth(),
                overflowIndicator = { menuState ->
                    ButtonGroupDefaults.OverflowIndicator(menuState = menuState)
                }
            ) {
                toggleableItem(
                    weight = 1f,
                    checked = settings.windSpeedUnit == WindSpeedUnit.KMH,
                    label = "km/h",
                    onCheckedChange = { if (it) onWindSpeedUnitChanged(WindSpeedUnit.KMH) }
                )
                toggleableItem(
                    weight = 1f,
                    checked = settings.windSpeedUnit == WindSpeedUnit.MS,
                    label = "m/s",
                    onCheckedChange = { if (it) onWindSpeedUnitChanged(WindSpeedUnit.MS) }
                )
                toggleableItem(
                    weight = 1f,
                    checked = settings.windSpeedUnit == WindSpeedUnit.MPH,
                    label = "mph",
                    onCheckedChange = { if (it) onWindSpeedUnitChanged(WindSpeedUnit.MPH) }
                )
                toggleableItem(
                    weight = 1f,
                    checked = settings.windSpeedUnit == WindSpeedUnit.KNOTS,
                    label = "kn",
                    onCheckedChange = { if (it) onWindSpeedUnitChanged(WindSpeedUnit.KNOTS) }
                )
            }

            Text(
                text = stringResource(R.string.settings_unit_pressure_title),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            ButtonGroup(
                modifier = Modifier.fillMaxWidth(),
                overflowIndicator = { menuState ->
                    ButtonGroupDefaults.OverflowIndicator(menuState = menuState)
                }
            ) {
                toggleableItem(
                    weight = 1f,
                    checked = settings.pressureUnit == PressureUnit.HPA,
                    label = "hPa",
                    onCheckedChange = { if (it) onPressureUnitChanged(PressureUnit.HPA) }
                )
                toggleableItem(
                    weight = 1f,
                    checked = settings.pressureUnit == PressureUnit.MMHG,
                    label = "mmHg",
                    onCheckedChange = { if (it) onPressureUnitChanged(PressureUnit.MMHG) }
                )
                toggleableItem(
                    weight = 1f,
                    checked = settings.pressureUnit == PressureUnit.INHG,
                    label = "inHg",
                    onCheckedChange = { if (it) onPressureUnitChanged(PressureUnit.INHG) }
                )
            }

            Text(
                text = stringResource(R.string.settings_unit_precip_title),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            ButtonGroup(
                modifier = Modifier.fillMaxWidth(),
                overflowIndicator = { menuState ->
                    ButtonGroupDefaults.OverflowIndicator(menuState = menuState)
                }
            ) {
                toggleableItem(
                    weight = 1f,
                    checked = settings.precipitationUnit == PrecipitationUnit.MM,
                    label = "mm",
                    onCheckedChange = { if (it) onPrecipitationUnitChanged(PrecipitationUnit.MM) }
                )
                toggleableItem(
                    weight = 1f,
                    checked = settings.precipitationUnit == PrecipitationUnit.INCH,
                    label = "in",
                    onCheckedChange = { if (it) onPrecipitationUnitChanged(PrecipitationUnit.INCH) }
                )
            }

            HorizontalDivider()

            // Effect duration
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.settings_effect_duration_title),
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = stringResource(R.string.settings_effect_duration_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    EffectDuration.entries.forEach { duration ->
                        FilterChip(
                            selected = settings.effectDuration == duration,
                            onClick = { onEffectDurationChanged(duration) },
                            label = {
                                Text(
                                    text = stringResource(
                                        R.string.settings_effect_duration_seconds,
                                        duration.seconds
                                    )
                                )
                            }
                        )
                    }
                }
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                    Text(
                        text = stringResource(R.string.settings_replay_home_title),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.settings_replay_home_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = settings.replayOnHomeReturn,
                    onCheckedChange = onReplayOnHomeReturnChanged
                )
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                    Text(
                        text = stringResource(R.string.settings_battery_saver_title),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.settings_battery_saver_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = config.batterySaverAdaptive,
                    onCheckedChange = onBatterySaverChanged
                )
            }

            HorizontalDivider()

            // Weather alerts
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.settings_alerts_title),
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = stringResource(R.string.settings_alerts_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            WeatherAlertType.entries.forEach { type ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(type.titleRes()),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f).padding(end = 16.dp)
                    )
                    Switch(
                        checked = type in settings.enabledAlerts,
                        onCheckedChange = { checked ->
                            onAlertEnabledChanged(type, checked)
                            if (checked && needsNotificationPermission(context)) {
                                onRequestNotificationPermission()
                            }
                        }
                    )
                }
            }

            // Denied or turned off: the switches stay on, and the way to fix it is shown
            if (settings.enabledAlerts.isNotEmpty() && !canNotify) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.settings_alerts_blocked),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    TextButton(onClick = onOpenAppSettings) {
                        Text(text = stringResource(R.string.settings_alerts_open_settings))
                    }
                }
            }

            ListItem(
                headlineContent = { Text(text = stringResource(R.string.sheet_privacy_title)) },
                leadingContent = {
                    Icon(imageVector = Icons.Rounded.Shield, contentDescription = null)
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.clickable(onClick = onOpenPrivacy)
            )

            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(text = stringResource(R.string.settings_close))
            }
        }
    }
}

/** Alert switches use the notification titles. */
@StringRes
private fun WeatherAlertType.titleRes(): Int = when (this) {
    WeatherAlertType.RAIN_SOON -> R.string.alert_rain_soon_title
    WeatherAlertType.FROST -> R.string.alert_frost_title
    WeatherAlertType.HEAT -> R.string.alert_heat_title
    WeatherAlertType.HIGH_UV -> R.string.alert_high_uv_title
    WeatherAlertType.POOR_AIR -> R.string.alert_poor_air_title
}

/** POST_NOTIFICATIONS is a runtime permission only from API 33. */
private fun needsNotificationPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
        PackageManager.PERMISSION_GRANTED

@Composable
private fun ProviderOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Column(modifier = Modifier.padding(start = 8.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
