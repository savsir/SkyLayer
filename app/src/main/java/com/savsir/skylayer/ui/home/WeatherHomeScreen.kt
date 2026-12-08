package com.savsir.skylayer.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddLocationAlt
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.NearMe
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.savsir.skylayer.R
import com.savsir.skylayer.data.local.WallpaperStorage
import com.savsir.skylayer.domain.model.Freshness
import com.savsir.skylayer.domain.model.LocationMode
import com.savsir.skylayer.domain.model.WeatherProviderType
import com.savsir.skylayer.domain.model.WeatherState
import com.savsir.skylayer.ui.studio.StudioSheet
import com.savsir.skylayer.ui.studio.StudioUiState
import com.savsir.skylayer.ui.studio.StudioViewModel
import kotlinx.coroutines.delay
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.roundToInt

/**
 * The app's main screen: one page per place, the current location first, each with today's
 * weather, the hours and week ahead and the details. The current location's page also holds the
 * live wallpaper studio, one tap away.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun WeatherHomeScreen(
    uiState: StudioUiState,
    wallpaperStorage: WallpaperStorage,
    viewModel: StudioViewModel,
    onOpenStudio: () -> Unit,
    onPickWallpaper: () -> Unit,
    onApplyWallpaper: () -> Unit,
    onRequestLocationPermission: () -> Unit
) {
    val snapshot = uiState.snapshot
    val transient = uiState.transient
    val weather = snapshot.weather
    val savedPlaces = uiState.savedPlaces

    // Moves "now" along while the screen stays open, so the current hour and day keep up
    val lifecycleOwner = LocalLifecycleOwner.current
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L)
            nowMillis = System.currentTimeMillis()
        }
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                nowMillis = System.currentTimeMillis()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val pagerState = rememberPagerState(pageCount = { 1 + savedPlaces.size })

    // The places sheet or a widget tap picks a page; wait until savedPlaces loads so pageCount includes it
    val pendingPage by viewModel.pageRequests.collectAsState()
    LaunchedEffect(pendingPage, pagerState.pageCount) {
        val page = pendingPage ?: return@LaunchedEffect
        if (page in 0 until pagerState.pageCount) {
            viewModel.consumePageRequest()
            pagerState.animateScrollToPage(page)
        }
    }
    val settledPlaceId = savedPlaces.getOrNull(pagerState.settledPage - 1)?.id
    LaunchedEffect(pagerState.settledPage, settledPlaceId) {
        val id = settledPlaceId ?: return@LaunchedEffect
        viewModel.refreshPlaceIfOld(id)
    }

    // The top bar shows the page in view
    val visiblePlace = savedPlaces.getOrNull(pagerState.currentPage - 1)
    val visibleWeather = if (visiblePlace == null) weather else uiState.placeWeather[visiblePlace.id]?.weather
    val visibleForecast = if (visiblePlace == null) uiState.forecast else uiState.placeWeather[visiblePlace.id]?.forecast
    val visibleZone: ZoneId = visibleForecast?.let { ZoneOffset.ofTotalSeconds(it.utcOffsetSeconds) }
        ?: ZoneId.systemDefault()
    val formats = rememberFormats(visibleZone)

    val locationLabel = visiblePlace?.name
        ?: weather.locationName.takeIf { it.isNotBlank() }
        ?: snapshot.settings.manualCityName.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.studio_weather_unknown_location)
    val visibleUpdatedAt = visibleWeather?.updatedAtMillis ?: 0L
    val updatedLabel = when {
        visibleUpdatedAt <= 0L -> null
        nowMillis - visibleUpdatedAt < 60_000L -> stringResource(R.string.studio_weather_updated_just_now)
        else -> stringResource(R.string.studio_weather_updated_at, formats.time(visibleUpdatedAt))
    }
    val pageCount = 1 + savedPlaces.size

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { viewModel.openSheet(StudioSheet.PLACES) }
                            .padding(end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (visiblePlace == null) Icons.Rounded.LocationOn else Icons.Rounded.Place,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = locationLabel,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        // Says the name opens the places list
                        Icon(
                            imageVector = Icons.Rounded.ArrowDropDown,
                            contentDescription = stringResource(R.string.home_open_places),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                subtitle = updatedLabel?.let { label ->
                    {
                        Text(
                            text = label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { viewModel.openSheet(StudioSheet.ADD_PLACE) }) {
                        Icon(
                            imageVector = Icons.Rounded.AddLocationAlt,
                            contentDescription = stringResource(R.string.places_add_title)
                        )
                    }
                    IconButton(onClick = { viewModel.openSheet(StudioSheet.SETTINGS) }) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = stringResource(R.string.studio_settings)
                        )
                    }
                    var menuOpen by remember { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(
                                imageVector = Icons.Rounded.MoreVert,
                                contentDescription = stringResource(R.string.home_more_options)
                            )
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.studio_refresh_weather)) },
                                leadingIcon = { Icon(Icons.Rounded.Refresh, contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    val place = savedPlaces.getOrNull(pagerState.currentPage - 1)
                                    if (place == null) viewModel.refreshWeather() else viewModel.refreshPlace(place.id)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.home_wallpaper_open)) },
                                leadingIcon = { Icon(Icons.Rounded.Wallpaper, contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    onOpenStudio()
                                }
                            )
                        }
                    }
                },
                scrollBehavior = scrollBehavior
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Under the top bar rather than in its subtitle: the subtitle slot is sized for one line of
            // text and clips the marks
            if (pageCount > 1) {
                // Only while the top bar is expanded: the marks fold away with it as the page
                // scrolls, following the finger rather than popping. The fraction is read in the
                // layout and draw phases so scrolling doesn't recompose the screen every frame.
                val collapsedFraction = { scrollBehavior.state.collapsedFraction }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clipToBounds()
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints)
                            val shown = (1f - collapsedFraction()).coerceIn(0f, 1f)
                            layout(placeable.width, (placeable.height * shown).roundToInt()) {
                                placeable.placeRelative(0, 0)
                            }
                        }
                        .graphicsLayer {
                            // Gone by the time the bar is half collapsed
                            alpha = (1f - collapsedFraction() * 2f).coerceIn(0f, 1f)
                        }
                ) {
                    PageIndicator(
                        count = pageCount,
                        selected = pagerState.currentPage,
                        firstIsDeviceLocation = snapshot.settings.locationMode == LocationMode.GPS,
                        // The top bar already leaves about 24dp under its subtitle; the same gap under
                        // the marks keeps them midway between the subtitle and the first card
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, bottom = 24.dp)
                            .height(16.dp)
                    )
                }
            }
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                key = { page -> savedPlaces.getOrNull(page - 1)?.id ?: CURRENT_PAGE_KEY }
            ) { page ->
                val place = savedPlaces.getOrNull(page - 1)
                if (place == null) {
                    CurrentLocationPage(
                        uiState = uiState,
                        wallpaperStorage = wallpaperStorage,
                        viewModel = viewModel,
                        nowMillis = nowMillis,
                        isPageActive = pagerState.currentPage == 0,
                        nestedScrollConnection = scrollBehavior.nestedScrollConnection,
                        onOpenStudio = onOpenStudio,
                        onPickWallpaper = onPickWallpaper,
                        onApplyWallpaper = onApplyWallpaper,
                        onRequestLocationPermission = onRequestLocationPermission
                    )
                } else {
                    val cached = uiState.placeWeather[place.id]
                    val placeWeather = cached?.weather ?: WeatherState(locationName = place.name)
                    WeatherPage(
                        weather = placeWeather,
                        forecast = cached?.forecast,
                        settings = snapshot.settings,
                        freshness = Freshness.of(
                            updatedAtMillis = placeWeather.updatedAtMillis,
                            nowMillis = nowMillis,
                            syncInterval = snapshot.settings.syncInterval,
                            isOnline = transient.isOnline
                        ),
                        nowMillis = nowMillis,
                        isRefreshing = place.id in transient.refreshingPlaceIds,
                        onRefresh = { viewModel.refreshPlace(place.id) },
                        onChooseLocation = { viewModel.openSheet(StudioSheet.PLACES) },
                        nestedScrollConnection = scrollBehavior.nestedScrollConnection,
                        footer = { Spacer(Modifier.height(24.dp)) }
                    )
                }
            }
        }
    }
}

/** Pager key of the current location's page; saved places use their id. */
private const val CURRENT_PAGE_KEY = "current_location"

/**
 * Page 0: the place the wallpaper and the widgets follow, with the permission card, the
 * wallpaper card and the data source around the weather.
 */
@Composable
private fun CurrentLocationPage(
    uiState: StudioUiState,
    wallpaperStorage: WallpaperStorage,
    viewModel: StudioViewModel,
    nowMillis: Long,
    isPageActive: Boolean,
    nestedScrollConnection: NestedScrollConnection,
    onOpenStudio: () -> Unit,
    onPickWallpaper: () -> Unit,
    onApplyWallpaper: () -> Unit,
    onRequestLocationPermission: () -> Unit
) {
    val snapshot = uiState.snapshot
    val transient = uiState.transient
    val weather = snapshot.weather

    WeatherPage(
        weather = weather,
        forecast = uiState.forecast,
        settings = snapshot.settings,
        freshness = Freshness.of(
            updatedAtMillis = weather.updatedAtMillis,
            nowMillis = nowMillis,
            syncInterval = snapshot.settings.syncInterval,
            isOnline = transient.isOnline
        ),
        nowMillis = nowMillis,
        isRefreshing = transient.isRefreshingWeather,
        onRefresh = { viewModel.refreshWeather() },
        onChooseLocation = { viewModel.openSheet(StudioSheet.LOCATION) },
        nestedScrollConnection = nestedScrollConnection,
        header = {
            AnimatedVisibility(
                visible = !transient.hasLocationPermission &&
                    snapshot.settings.locationMode == LocationMode.GPS,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                PermissionCard(onRequestLocationPermission = onRequestLocationPermission)
            }
        },
        footer = {
            SectionTitle(stringResource(R.string.home_wallpaper_title))
            WallpaperCard(
                uiState = uiState,
                wallpaperStorage = wallpaperStorage,
                onOpenStudio = onOpenStudio,
                onPickWallpaper = onPickWallpaper,
                onApplyWallpaper = onApplyWallpaper,
                isPageActive = isPageActive
            )

            Text(
                text = stringResource(
                    R.string.home_data_source,
                    stringResource(
                        when (weather.providerType) {
                            WeatherProviderType.OPEN_METEO -> R.string.settings_provider_open_meteo
                            WeatherProviderType.OPEN_WEATHER_MAP -> R.string.settings_provider_openweathermap
                        }
                    )
                ),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 24.dp),
                textAlign = TextAlign.Center
            )
        }
    )
}

/**
 * One mark per home page, as in weather apps: the current location's page is an arrow when it
 * follows the device, the others are dots, and the page in view grows and takes the primary colour.
 */
@Composable
private fun PageIndicator(
    count: Int,
    selected: Int,
    firstIsDeviceLocation: Boolean,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(count) { index ->
            val isSelected = index == selected
            val color by animateColorAsState(
                targetValue = if (isSelected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                },
                label = "pageMarkColor"
            )
            if (index == 0 && firstIsDeviceLocation) {
                Icon(
                    imageVector = Icons.Rounded.NearMe,
                    contentDescription = null,
                    tint = color,
                    modifier = Modifier.size(if (isSelected) 16.dp else 12.dp)
                )
            } else {
                val width by animateDpAsState(
                    targetValue = if (isSelected) 20.dp else 8.dp,
                    label = "pageMarkWidth"
                )
                Box(
                    modifier = Modifier
                        .height(8.dp)
                        .width(width)
                        .clip(CircleShape)
                        .background(color)
                )
            }
        }
    }
}
