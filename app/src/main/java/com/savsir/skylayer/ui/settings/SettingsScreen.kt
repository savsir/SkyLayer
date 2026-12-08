package com.savsir.skylayer.ui.settings

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.DateFormat
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Masks
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Straighten
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Umbrella
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.WbTwilight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ButtonGroupScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.savsir.skylayer.R
import com.savsir.skylayer.domain.model.AlertThresholds
import com.savsir.skylayer.domain.model.AppLanguage
import com.savsir.skylayer.domain.model.EffectDuration
import com.savsir.skylayer.domain.model.ForecastModel
import com.savsir.skylayer.domain.model.ModelComparison
import com.savsir.skylayer.domain.model.PrecipitationUnit
import com.savsir.skylayer.domain.model.PressureUnit
import com.savsir.skylayer.domain.model.SyncInterval
import com.savsir.skylayer.domain.model.TemperatureUnit
import com.savsir.skylayer.domain.model.UserSettings
import com.savsir.skylayer.domain.model.WallpaperConfig
import com.savsir.skylayer.domain.model.DailySummary
import com.savsir.skylayer.domain.model.WeatherAlertType
import com.savsir.skylayer.domain.model.WeatherProviderType
import com.savsir.skylayer.domain.model.WindSpeedUnit
import com.savsir.skylayer.ui.format.UnitFormat
import com.savsir.skylayer.ui.sheets.PrivacyBottomSheet
import kotlinx.coroutines.launch
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt

/** The sub-pages of the settings page, in list order. */
private enum class SettingsCategory(
    @StringRes val titleRes: Int,
    @StringRes val summaryRes: Int,
    val icon: ImageVector
) {
    GENERAL(R.string.settings_section_general, R.string.settings_section_general_desc, Icons.Rounded.Tune),
    WEATHER(R.string.settings_section_weather, R.string.settings_section_weather_desc, Icons.Rounded.Cloud),
    UNITS(R.string.settings_section_units, R.string.settings_section_units_desc, Icons.Rounded.Straighten),
    WALLPAPER(R.string.settings_section_wallpaper, R.string.settings_section_wallpaper_desc, Icons.Rounded.Wallpaper),
    ALERTS(R.string.settings_alerts_title, R.string.settings_section_alerts_desc, Icons.Rounded.Notifications)
}

private enum class QuietTimeTarget { START, END }

/**
 * Full-screen settings page: a list of categories, each opening its own sub-page. Opens on top of
 * the current screen; the privacy notes open as a sheet over it so closing them returns here.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalAnimationApi::class)
@Composable
fun SettingsScreen(
    settings: UserSettings,
    config: WallpaperConfig,
    onBack: () -> Unit,
    onLanguageChanged: (AppLanguage) -> Unit,
    onProviderChanged: (WeatherProviderType) -> Unit,
    onSaveApiKey: (String) -> Unit,
    onForecastModelChanged: (ForecastModel) -> Unit,
    onCompareForecastModels: suspend () -> Result<ModelComparison>,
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
    canNotifySummary: Boolean,
    onDailySummaryChanged: (Int?) -> Unit,
    onQuietHoursChanged: (Boolean, Int, Int) -> Unit,
    onAlertThresholdsChanged: (AlertThresholds) -> Unit,
    onSendTestAlert: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onOpenAppSettings: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // The open sub-page. Back decisions read this, not the transition: the transition's
    // currentState only changes once its animation has fully settled.
    var category by rememberSaveable { mutableStateOf<SettingsCategory?>(null) }
    var showPrivacy by rememberSaveable { mutableStateOf(false) }
    var showModels by rememberSaveable { mutableStateOf(false) }

    // Seekable so the back gesture can scrub the sub-page → list transition with the finger
    val pageState = remember { SeekableTransitionState(category) }
    val pageTransition = rememberTransition(pageState, label = "settingsPage")
    LaunchedEffect(category) { pageState.animateTo(category) }

    // 0 = at rest, 1 = fully pulled back; shrinks the whole page while leaving the settings
    val exitProgress = remember { Animatable(0f) }
    var exitFromLeftEdge by remember { mutableStateOf(true) }

    fun openCategory(entry: SettingsCategory) {
        category = entry
    }

    fun backToList() {
        category = null
    }

    PredictiveBackHandler { progress ->
        val fromCategory = category
        if (fromCategory != null) {
            // Sub-page: scrub towards the category list
            try {
                progress.collect { event -> pageState.seekTo(event.progress, targetState = null) }
                // The effect above finishes the animation from where the finger let go
                category = null
            } catch (e: CancellationException) {
                scope.launch { pageState.animateTo(fromCategory) }
                throw e
            }
        } else {
            // Category list: shrink the page, then let the settings close
            try {
                progress.collect { event ->
                    exitFromLeftEdge = event.swipeEdge == BackEventCompat.EDGE_LEFT
                    exitProgress.snapTo(event.progress)
                }
                onBack()
            } catch (e: CancellationException) {
                scope.launch { exitProgress.animateTo(0f) }
                throw e
            }
        }
    }

    pageTransition.AnimatedContent(
        // Opaque backdrop: while the pages cross-fade, the screen under the settings must not show
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                val p = exitProgress.value
                val scale = 1f - 0.1f * p
                scaleX = scale
                scaleY = scale
                // Drift away from the edge the gesture started at, as the system animation does
                translationX = (if (exitFromLeftEdge) 1f else -1f) * 8.dp.toPx() * p
                shape = RoundedCornerShape(28.dp * p)
                clip = p > 0f
            }
            .background(MaterialTheme.colorScheme.background),
        transitionSpec = {
            // Forward into a category slides in from the end; back to the list slides the other way
            val forward = targetState != null
            (slideInHorizontally { if (forward) it / 4 else -it / 4 } + fadeIn()) togetherWith
                (slideOutHorizontally { if (forward) -it / 4 else it / 4 } + fadeOut())
        }
    ) { page ->
        SettingsPageScaffold(
            title = stringResource(page?.titleRes ?: R.string.sheet_settings_title),
            onBack = { if (page != null) backToList() else onBack() }
        ) {
            when (page) {
                null -> {
                    SettingsGroup(
                        items = SettingsCategory.entries.map { entry ->
                            {
                                NavigationItem(
                                    icon = entry.icon,
                                    title = stringResource(entry.titleRes),
                                    summary = stringResource(entry.summaryRes),
                                    onClick = { openCategory(entry) }
                                )
                            }
                        }
                    )
                    SettingsGroup(
                        title = stringResource(R.string.settings_section_about),
                        items = listOf {
                            NavigationItem(
                                icon = Icons.Rounded.Shield,
                                title = stringResource(R.string.sheet_privacy_title),
                                summary = null,
                                onClick = { showPrivacy = true }
                            )
                        }
                    )
                }

                SettingsCategory.GENERAL -> SettingsGroup(
                    items = listOf {
                        LanguageItem(settings.language, onLanguageChanged)
                    }
                )

                SettingsCategory.WEATHER -> SettingsGroup(
                    items = buildList<@Composable () -> Unit> {
                        add { ProviderItem(settings, onProviderChanged, onSaveApiKey) }
                        // The model only applies to Open-Meteo; OpenWeatherMap picks its own
                        if (settings.providerType == WeatherProviderType.OPEN_METEO) {
                            add {
                                NavigationItem(
                                    icon = Icons.Rounded.Insights,
                                    title = stringResource(R.string.forecast_model_title),
                                    summary = settings.forecastModel.title(),
                                    onClick = { showModels = true }
                                )
                            }
                        }
                        add { SyncIntervalItem(settings.syncInterval, onSyncIntervalChanged) }
                    }
                )

                SettingsCategory.UNITS -> SettingsGroup(
                    items = listOf(
                        { TemperatureUnitItem(settings.temperatureUnit, onTemperatureUnitChanged) },
                        { WindUnitItem(settings.windSpeedUnit, onWindSpeedUnitChanged) },
                        { PressureUnitItem(settings.pressureUnit, onPressureUnitChanged) },
                        { PrecipitationUnitItem(settings.precipitationUnit, onPrecipitationUnitChanged) }
                    )
                )

                SettingsCategory.WALLPAPER -> SettingsGroup(
                    items = listOf(
                        { EffectDurationItem(settings.effectDuration, onEffectDurationChanged) },
                        {
                            SwitchItem(
                                icon = Icons.Rounded.Home,
                                title = stringResource(R.string.settings_replay_home_title),
                                summary = stringResource(R.string.settings_replay_home_desc),
                                checked = settings.replayOnHomeReturn,
                                onCheckedChange = onReplayOnHomeReturnChanged
                            )
                        },
                        {
                            SwitchItem(
                                icon = Icons.Rounded.BatterySaver,
                                title = stringResource(R.string.settings_battery_saver_title),
                                summary = stringResource(R.string.settings_battery_saver_desc),
                                checked = config.batterySaverAdaptive,
                                onCheckedChange = onBatterySaverChanged
                            )
                        }
                    )
                )

                SettingsCategory.ALERTS -> {
                    val alertItems = buildList<@Composable () -> Unit> {
                        // Denied or turned off: the switches stay on, and the way to fix it is shown first
                        if (settings.enabledAlerts.isNotEmpty() && !canNotify) {
                            add { NotificationsBlockedItem(onOpenAppSettings) }
                        }
                        WeatherAlertType.entries.forEach { type ->
                            add {
                                SwitchItem(
                                    icon = type.icon(),
                                    title = stringResource(type.titleRes()),
                                    summary = null,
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
                    }
                    SettingsGroup(
                        description = stringResource(R.string.settings_alerts_desc),
                        items = alertItems
                    )

                    val summaryMinutes = settings.dailySummaryMinutes
                    var pickingTime by rememberSaveable { mutableStateOf(false) }
                    val summaryItems = buildList<@Composable () -> Unit> {
                        if (summaryMinutes != null && !canNotifySummary) {
                            add { NotificationsBlockedItem(onOpenAppSettings) }
                        }
                        add {
                            SwitchItem(
                                icon = Icons.Rounded.WbTwilight,
                                title = stringResource(R.string.settings_daily_summary_title),
                                summary = null,
                                checked = summaryMinutes != null,
                                onCheckedChange = { checked ->
                                    onDailySummaryChanged(if (checked) DailySummary.DEFAULT_MINUTES else null)
                                    if (checked && needsNotificationPermission(context)) {
                                        onRequestNotificationPermission()
                                    }
                                }
                            )
                        }
                        if (summaryMinutes != null) {
                            add {
                                NavigationItem(
                                    icon = Icons.Rounded.Schedule,
                                    title = stringResource(R.string.settings_daily_summary_time),
                                    summary = formatMinutesOfDay(context, summaryMinutes),
                                    onClick = { pickingTime = true }
                                )
                            }
                        }
                    }
                    SettingsGroup(
                        title = stringResource(R.string.settings_daily_summary_section),
                        description = stringResource(R.string.settings_daily_summary_desc),
                        items = summaryItems
                    )
                    if (pickingTime && summaryMinutes != null) {
                        TimePickerDialog(
                            title = stringResource(R.string.settings_daily_summary_time),
                            initialMinutes = summaryMinutes,
                            onDismiss = { pickingTime = false },
                            onConfirm = { minutes ->
                                pickingTime = false
                                onDailySummaryChanged(minutes)
                            }
                        )
                    }

                    var pickingQuietTime by rememberSaveable { mutableStateOf<QuietTimeTarget?>(null) }
                    val quietItems = buildList<@Composable () -> Unit> {
                        add {
                            SwitchItem(
                                icon = Icons.Rounded.NightsStay,
                                title = stringResource(R.string.settings_alerts_quiet_enabled),
                                summary = null,
                                checked = settings.quietHoursEnabled,
                                onCheckedChange = { enabled ->
                                    onQuietHoursChanged(
                                        enabled,
                                        settings.quietStartMinutes,
                                        settings.quietEndMinutes
                                    )
                                }
                            )
                        }
                        if (settings.quietHoursEnabled) {
                            add {
                                NavigationItem(
                                    icon = Icons.Rounded.Schedule,
                                    title = stringResource(R.string.settings_alerts_quiet_start),
                                    summary = formatMinutesOfDay(context, settings.quietStartMinutes),
                                    onClick = { pickingQuietTime = QuietTimeTarget.START }
                                )
                            }
                            add {
                                NavigationItem(
                                    icon = Icons.Rounded.Schedule,
                                    title = stringResource(R.string.settings_alerts_quiet_end),
                                    summary = formatMinutesOfDay(context, settings.quietEndMinutes),
                                    onClick = { pickingQuietTime = QuietTimeTarget.END }
                                )
                            }
                        }
                    }
                    SettingsGroup(
                        title = stringResource(R.string.settings_alerts_quiet_section),
                        items = quietItems
                    )
                    pickingQuietTime?.let { target ->
                        val isStart = target == QuietTimeTarget.START
                        TimePickerDialog(
                            title = stringResource(
                                if (isStart) R.string.settings_alerts_quiet_start
                                else R.string.settings_alerts_quiet_end
                            ),
                            initialMinutes = if (isStart) {
                                settings.quietStartMinutes
                            } else {
                                settings.quietEndMinutes
                            },
                            onDismiss = { pickingQuietTime = null },
                            onConfirm = { minutes ->
                                pickingQuietTime = null
                                onQuietHoursChanged(
                                    settings.quietHoursEnabled,
                                    if (isStart) minutes else settings.quietStartMinutes,
                                    if (isStart) settings.quietEndMinutes else minutes
                                )
                            }
                        )
                    }

                    SettingsGroup(
                        title = stringResource(R.string.settings_alerts_thresholds_section),
                        items = listOf {
                            AlertThresholdsContent(
                                thresholds = settings.alertThresholds,
                                settings = settings,
                                onCommit = onAlertThresholdsChanged
                            )
                        }
                    )

                    SettingsGroup(
                        items = listOf {
                            NavigationItem(
                                icon = Icons.Rounded.Notifications,
                                title = stringResource(R.string.settings_alerts_test_title),
                                summary = stringResource(R.string.settings_alerts_test_desc),
                                onClick = {
                                    if (needsNotificationPermission(context)) {
                                        onRequestNotificationPermission()
                                    } else {
                                        onSendTestAlert()
                                    }
                                }
                            )
                        }
                    )
                }
            }
        }
    }

    if (showModels) {
        ForecastModelSheet(
            settings = settings,
            onLoad = onCompareForecastModels,
            onSelect = onForecastModelChanged,
            onDismiss = { showModels = false }
        )
    }
    if (showPrivacy) {
        PrivacyBottomSheet(onDismiss = { showPrivacy = false })
    }
}

/** One settings page: large collapsing title with a back arrow over a scrolling column. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsPageScaffold(
    title: String,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text(text = title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.home_back)
                        )
                    }
                },
                scrollBehavior = scrollBehavior
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
            content = content
        )
    }
}

/* ---------- Layout building blocks ---------- */

/**
 * A titled section whose rows sit on separate tiles: the outer corners of the group are rounded
 * more than the inner ones, so the rows read as one block.
 */
@Composable
private fun SettingsGroup(
    items: List<@Composable () -> Unit>,
    title: String? = null,
    description: String? = null
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (title != null) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 16.dp, bottom = if (description == null) 6.dp else 2.dp)
            )
        }
        if (description != null) {
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 6.dp)
            )
        }
        items.forEachIndexed { index, item ->
            val outer = 24.dp
            val inner = 6.dp
            val shape = RoundedCornerShape(
                topStart = if (index == 0) outer else inner,
                topEnd = if (index == 0) outer else inner,
                bottomStart = if (index == items.lastIndex) outer else inner,
                bottomEnd = if (index == items.lastIndex) outer else inner
            )
            Surface(
                shape = shape,
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                item()
            }
        }
    }
}

@Composable
private fun transparentListItemColors() =
    ListItemDefaults.colors(containerColor = Color.Transparent)

@Composable
private fun NavigationItem(
    icon: ImageVector,
    title: String,
    summary: String?,
    onClick: () -> Unit
) {
    ListItem(
        headlineContent = { Text(text = title) },
        supportingContent = summary?.let { { Text(text = it) } },
        leadingContent = { Icon(imageVector = icon, contentDescription = null) },
        trailingContent = {
            Icon(imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null)
        },
        colors = transparentListItemColors(),
        modifier = Modifier.clickable(onClick = onClick)
    )
}

@Composable
private fun SwitchItem(
    icon: ImageVector,
    title: String,
    summary: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    ListItem(
        headlineContent = { Text(text = title) },
        supportingContent = summary?.let { { Text(text = it) } },
        leadingContent = { Icon(imageVector = icon, contentDescription = null) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        colors = transparentListItemColors(),
        modifier = Modifier.toggleable(
            value = checked,
            role = Role.Switch,
            onValueChange = onCheckedChange
        )
    )
}

/** A row with a title and a full-width control (segmented buttons, radio list…) below it. */
@Composable
private fun ChoiceItem(
    icon: ImageVector,
    title: String,
    summary: String? = null,
    content: @Composable () -> Unit
) {
    Column(modifier = Modifier.padding(bottom = 16.dp)) {
        ListItem(
            headlineContent = { Text(text = title) },
            supportingContent = summary?.let { { Text(text = it) } },
            leadingContent = { Icon(imageVector = icon, contentDescription = null) },
            colors = transparentListItemColors()
        )
        Column(modifier = Modifier.padding(horizontal = 16.dp)) {
            content()
        }
    }
}

/** Single-choice segmented buttons; [options] pairs each value with its label. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun <T> SegmentedChoice(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit
) {
    ButtonGroup(
        modifier = Modifier.fillMaxWidth(),
        overflowIndicator = { menuState ->
            ButtonGroupDefaults.OverflowIndicator(menuState = menuState)
        }
    ) {
        options.forEach { (value, label) ->
            segment(value == selected, label) { onSelect(value) }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private fun ButtonGroupScope.segment(checked: Boolean, label: String, onSelect: () -> Unit) {
    toggleableItem(
        weight = 1f,
        checked = checked,
        label = label,
        onCheckedChange = { if (it) onSelect() }
    )
}

/* ---------- Individual settings ---------- */

@Composable
private fun LanguageItem(language: AppLanguage, onChange: (AppLanguage) -> Unit) {
    ChoiceItem(icon = Icons.Rounded.Language, title = stringResource(R.string.settings_language_title)) {
        SegmentedChoice(
            options = listOf(
                AppLanguage.SYSTEM to stringResource(R.string.settings_language_system),
                AppLanguage.ENGLISH to stringResource(R.string.settings_language_en),
                AppLanguage.TURKISH to stringResource(R.string.settings_language_tr)
            ),
            selected = language,
            onSelect = onChange
        )
    }
}

@Composable
private fun ProviderItem(
    settings: UserSettings,
    onProviderChanged: (WeatherProviderType) -> Unit,
    onSaveApiKey: (String) -> Unit
) {
    var apiKeyInput by rememberSaveable(settings.openWeatherApiKey) {
        mutableStateOf(settings.openWeatherApiKey)
    }
    ChoiceItem(icon = Icons.Rounded.Cloud, title = stringResource(R.string.settings_provider_title)) {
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
            Column(
                modifier = Modifier.padding(top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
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
    }
}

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
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(modifier = Modifier.padding(start = 12.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SyncIntervalItem(interval: SyncInterval, onChange: (SyncInterval) -> Unit) {
    ChoiceItem(icon = Icons.Rounded.Sync, title = stringResource(R.string.settings_sync_interval_title)) {
        SegmentedChoice(
            options = listOf(
                SyncInterval.THIRTY_MINUTES to stringResource(R.string.settings_interval_30m),
                SyncInterval.ONE_HOUR to stringResource(R.string.settings_interval_1h),
                SyncInterval.THREE_HOURS to stringResource(R.string.settings_interval_3h)
            ),
            selected = interval,
            onSelect = onChange
        )
    }
}

@Composable
private fun TemperatureUnitItem(unit: TemperatureUnit, onChange: (TemperatureUnit) -> Unit) {
    ChoiceItem(icon = Icons.Rounded.Thermostat, title = stringResource(R.string.settings_units_title)) {
        SegmentedChoice(
            options = listOf(
                TemperatureUnit.CELSIUS to stringResource(R.string.settings_unit_celsius),
                TemperatureUnit.FAHRENHEIT to stringResource(R.string.settings_unit_fahrenheit)
            ),
            selected = unit,
            onSelect = onChange
        )
    }
}

@Composable
private fun WindUnitItem(unit: WindSpeedUnit, onChange: (WindSpeedUnit) -> Unit) {
    ChoiceItem(icon = Icons.Rounded.Air, title = stringResource(R.string.settings_unit_wind_title)) {
        SegmentedChoice(
            options = listOf(
                WindSpeedUnit.KMH to stringResource(R.string.settings_unit_wind_kmh),
                WindSpeedUnit.MS to stringResource(R.string.settings_unit_wind_ms),
                WindSpeedUnit.MPH to stringResource(R.string.settings_unit_wind_mph),
                WindSpeedUnit.KNOTS to stringResource(R.string.settings_unit_wind_kt)
            ),
            selected = unit,
            onSelect = onChange
        )
    }
}

@Composable
private fun PressureUnitItem(unit: PressureUnit, onChange: (PressureUnit) -> Unit) {
    ChoiceItem(icon = Icons.Rounded.Speed, title = stringResource(R.string.settings_unit_pressure_title)) {
        SegmentedChoice(
            options = listOf(
                PressureUnit.HPA to stringResource(R.string.settings_unit_pressure_hpa),
                PressureUnit.MMHG to stringResource(R.string.settings_unit_pressure_mmhg),
                PressureUnit.INHG to stringResource(R.string.settings_unit_pressure_inhg)
            ),
            selected = unit,
            onSelect = onChange
        )
    }
}

@Composable
private fun PrecipitationUnitItem(unit: PrecipitationUnit, onChange: (PrecipitationUnit) -> Unit) {
    ChoiceItem(icon = Icons.Rounded.WaterDrop, title = stringResource(R.string.settings_unit_precip_title)) {
        SegmentedChoice(
            options = listOf(
                PrecipitationUnit.MM to stringResource(R.string.settings_unit_precip_mm),
                PrecipitationUnit.INCH to stringResource(R.string.settings_unit_precip_in)
            ),
            selected = unit,
            onSelect = onChange
        )
    }
}

@Composable
private fun EffectDurationItem(duration: EffectDuration, onChange: (EffectDuration) -> Unit) {
    ChoiceItem(
        icon = Icons.Rounded.Timer,
        title = stringResource(R.string.settings_effect_duration_title),
        summary = stringResource(R.string.settings_effect_duration_desc)
    ) {
        SegmentedChoice(
            options = EffectDuration.entries.map {
                it to stringResource(R.string.settings_effect_duration_seconds, it.seconds)
            },
            selected = duration,
            onSelect = onChange
        )
    }
}

@Composable
private fun NotificationsBlockedItem(onOpenAppSettings: () -> Unit) {
    ListItem(
        headlineContent = {
            Text(
                text = stringResource(R.string.settings_alerts_blocked),
                color = MaterialTheme.colorScheme.error
            )
        },
        leadingContent = {
            Icon(
                imageVector = Icons.Rounded.NotificationsOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error
            )
        },
        trailingContent = {
            TextButton(onClick = onOpenAppSettings) {
                Text(text = stringResource(R.string.settings_alerts_open_settings))
            }
        },
        colors = transparentListItemColors()
    )
}

/* ---------- Helpers ---------- */

@Composable
private fun AlertThresholdsContent(
    thresholds: AlertThresholds,
    settings: UserSettings,
    onCommit: (AlertThresholds) -> Unit
) {
    val context = LocalContext.current
    var draft by remember(thresholds) { mutableStateOf(thresholds) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ThresholdSlider(
            label = stringResource(R.string.settings_alerts_threshold_rain, draft.rainProbabilityMin),
            value = draft.rainProbabilityMin.toFloat(),
            valueRange = 30f..90f,
            steps = 11,
            onValueChange = { v ->
                val snapped = ((v / 5f).roundToInt() * 5).coerceIn(30, 90)
                draft = draft.copy(rainProbabilityMin = snapped)
            },
            onValueChangeFinished = { onCommit(draft) }
        )
        ThresholdSlider(
            label = stringResource(
                R.string.settings_alerts_threshold_frost,
                UnitFormat.temperature(draft.frostMaxCelsius, settings.temperatureUnit)
            ),
            value = draft.frostMaxCelsius.toFloat(),
            valueRange = -10f..5f,
            steps = 14,
            onValueChange = { v ->
                draft = draft.copy(frostMaxCelsius = v.roundToInt().coerceIn(-10, 5).toDouble())
            },
            onValueChangeFinished = { onCommit(draft) }
        )
        ThresholdSlider(
            label = stringResource(
                R.string.settings_alerts_threshold_heat,
                UnitFormat.temperature(draft.heatMinCelsius, settings.temperatureUnit)
            ),
            value = draft.heatMinCelsius.toFloat(),
            valueRange = 28f..45f,
            steps = 16,
            onValueChange = { v ->
                draft = draft.copy(heatMinCelsius = v.roundToInt().coerceIn(28, 45).toDouble())
            },
            onValueChangeFinished = { onCommit(draft) }
        )
        ThresholdSlider(
            label = stringResource(R.string.settings_alerts_threshold_uv, draft.highUvMin.roundToInt()),
            value = draft.highUvMin.toFloat(),
            valueRange = 5f..11f,
            steps = 5,
            onValueChange = { v ->
                draft = draft.copy(highUvMin = v.roundToInt().coerceIn(5, 11).toDouble())
            },
            onValueChangeFinished = { onCommit(draft) }
        )
        ThresholdSlider(
            label = stringResource(R.string.settings_alerts_threshold_aqi, draft.poorAirAbove),
            value = draft.poorAirAbove.toFloat(),
            valueRange = 40f..120f,
            steps = 15,
            onValueChange = { v ->
                val snapped = ((v / 5f).roundToInt() * 5).coerceIn(40, 120)
                draft = draft.copy(poorAirAbove = snapped)
            },
            onValueChangeFinished = { onCommit(draft) }
        )
        ThresholdSlider(
            label = stringResource(
                R.string.settings_alerts_threshold_wind,
                UnitFormat.windSpeed(context, draft.strongWindMinKmh, settings.windSpeedUnit)
            ),
            value = draft.strongWindMinKmh.toFloat(),
            valueRange = 30f..90f,
            steps = 11,
            onValueChange = { v ->
                val snapped = ((v / 5f).roundToInt() * 5).coerceIn(30, 90).toDouble()
                draft = draft.copy(strongWindMinKmh = snapped)
            },
            onValueChangeFinished = { onCommit(draft) }
        )
        TextButton(
            onClick = {
                val defaults = AlertThresholds()
                draft = defaults
                onCommit(defaults)
            },
            modifier = Modifier.align(Alignment.End)
        ) {
            Text(text = stringResource(R.string.settings_alerts_thresholds_reset))
        }
    }
}

@Composable
private fun ThresholdSlider(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium
        )
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = valueRange,
            steps = steps
        )
    }
}

private fun formatMinutesOfDay(context: Context, minutes: Int): String {
    val pattern = if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a"
    val locales = context.resources.configuration.locales
    val locale = if (!locales.isEmpty) locales[0] else Locale.getDefault()
    return LocalTime.of((minutes / 60).coerceIn(0, 23), (minutes % 60).coerceIn(0, 59))
        .format(DateTimeFormatter.ofPattern(pattern, locale))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimePickerDialog(
    title: String,
    initialMinutes: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit
) {
    val context = LocalContext.current
    val state = rememberTimePickerState(
        initialHour = (initialMinutes / 60).coerceIn(0, 23),
        initialMinute = (initialMinutes % 60).coerceIn(0, 59),
        is24Hour = DateFormat.is24HourFormat(context)
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = title) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                TimePicker(state = state)
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(state.hour * 60 + state.minute) }) {
                Text(text = stringResource(android.R.string.ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(android.R.string.cancel))
            }
        }
    )
}

/** Alert switches use the notification titles. */
@StringRes
private fun WeatherAlertType.titleRes(): Int = when (this) {
    WeatherAlertType.RAIN_SOON -> R.string.alert_rain_soon_title
    WeatherAlertType.FROST -> R.string.alert_frost_title
    WeatherAlertType.HEAT -> R.string.alert_heat_title
    WeatherAlertType.HIGH_UV -> R.string.alert_high_uv_title
    WeatherAlertType.POOR_AIR -> R.string.alert_poor_air_title
    WeatherAlertType.STRONG_WIND -> R.string.alert_strong_wind_title
}

private fun WeatherAlertType.icon(): ImageVector = when (this) {
    WeatherAlertType.RAIN_SOON -> Icons.Rounded.Umbrella
    WeatherAlertType.FROST -> Icons.Rounded.AcUnit
    WeatherAlertType.HEAT -> Icons.Rounded.LocalFireDepartment
    WeatherAlertType.HIGH_UV -> Icons.Rounded.WbSunny
    WeatherAlertType.POOR_AIR -> Icons.Rounded.Masks
    WeatherAlertType.STRONG_WIND -> Icons.Rounded.Air
}

/** POST_NOTIFICATIONS is a runtime permission only from API 33. */
private fun needsNotificationPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
        PackageManager.PERMISSION_GRANTED
