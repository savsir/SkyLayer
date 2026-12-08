package com.savsir.skylayer.widget

import android.annotation.SuppressLint
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.RowScope
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.savsir.skylayer.MainActivity
import com.savsir.skylayer.R
import com.savsir.skylayer.SkyLayerApp
import com.savsir.skylayer.domain.model.WeatherState
import com.savsir.skylayer.worker.WeatherSyncWorker
import kotlinx.coroutines.flow.first

/**
 * Material 3 Expressive weather widget. One widget that changes shape with its size:
 *
 * - one row (2x1 to 4x1): a pill; wider adds the condition and today's high/low, then the next hours
 * - two rows, narrow (2x2): a square card with the reading, high/low and a strip of three hours
 * - two rows, wide (3x2, 4x2): a rounded card with a header and hourly chips; 4x2 adds the wind
 *   and the next three days
 * - three rows and up: the square or the card with its hours at a fixed height over a scrolling
 *   list of the next days (the card's with their chance of rain); taller widgets show more of
 *   the week
 *
 * [SizeMode.Responsive]: every layout below is composed once per bucket and, from Android 12, the
 * launcher picks the largest one that fits the widget's real size. Exact sizes are not used: some
 * launchers report sizes that differ from what they draw, and the layout would then be clipped.
 * Each layout may only assume [LocalSize] (the bucket) as its minimum size.
 */
class WeatherWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Responsive(BUCKETS)

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val preferences = (context.applicationContext as SkyLayerApp).container.preferences
        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        val initialSnapshot = preferences.snapshotFlow.first()
        val initialForecast = preferences.forecastFlow.first()
        val initialSavedPlaces = preferences.savedPlacesFlow.first()
        val initialPlaceWeather = preferences.placeWeatherFlow.first()
        val initialWidgetPlaces = preferences.widgetPlacesFlow.first()

        provideContent {
            val snapshot by preferences.snapshotFlow.collectAsState(initialSnapshot)
            val forecast by preferences.forecastFlow.collectAsState(initialForecast)
            val savedPlaces by preferences.savedPlacesFlow.collectAsState(initialSavedPlaces)
            val placeWeather by preferences.placeWeatherFlow.collectAsState(initialPlaceWeather)
            val widgetPlaces by preferences.widgetPlacesFlow.collectAsState(initialWidgetPlaces)

            val boundPlaceId = widgetPlaces[appWidgetId]
            val boundPlace = boundPlaceId?.let { pid -> savedPlaces.firstOrNull { it.id == pid } }
            val currentContext = LocalContext.current
            val data = if (boundPlace != null) {
                val cached = placeWeather[boundPlace.id]
                WeatherWidgetData.from(
                    context = currentContext,
                    weather = cached?.weather ?: WeatherState(locationName = boundPlace.name),
                    forecast = cached?.forecast,
                    settings = snapshot.settings,
                    placeId = boundPlace.id,
                    placeNameOverride = boundPlace.name
                )
            } else {
                WeatherWidgetData.from(
                    context = currentContext,
                    weather = snapshot.weather,
                    forecast = forecast,
                    settings = snapshot.settings,
                    placeId = null
                )
            }
            WeatherWidgetContent(data)
        }
    }

    companion object {
        /** Whether any SkyLayer weather widget is on a home screen. */
        fun isPlaced(context: Context): Boolean =
            AppWidgetManager.getInstance(context)
                .getAppWidgetIds(ComponentName(context, WeatherWidgetReceiver::class.java))
                .isNotEmpty()
    }
}

class WeatherWidgetRefreshAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        WeatherSyncWorker.refreshNow(context)
    }
}

/**
 * The widget's own color roles (widget_colors.xml in the res/values folders): Material You tones of the wallpaper
 * from Android 12, the app's scheme before. Resource colors, so the launcher resolves them and they
 * follow light/dark and wallpaper changes without a redraw. Own roles rather than Glance's theme:
 * its dark surface made near-black chips on a brown container.
 */
@SuppressLint("RestrictedApi")
private object WidgetColors {
    val container = ColorProvider(R.color.widget_container)
    val onContainer = ColorProvider(R.color.widget_on_container)
    val badge = ColorProvider(R.color.widget_badge)
    val onBadge = ColorProvider(R.color.widget_on_badge)
    val chip = ColorProvider(R.color.widget_chip)
    val onChip = ColorProvider(R.color.widget_on_chip)
}

// Size classes, declared before BUCKETS: top-level values initialize in file order.
// One launcher row is 70–100dp high on common grids, two cells 160–180dp wide.
private val TWO_ROWS = 120.dp
private val MEDIUM_WIDTH = 220.dp
private val WIDE_WIDTH = 250.dp
private val SQUARE_ROOMY = 140.dp
private val SQUARE_PADDING = 12.dp
private val CARD_PADDING = 14.dp
/** From this width the wide card adds a panel with the next days, [DAYS_PANEL_WIDTH] wide. */
private val DAYS_WIDTH = 300.dp
private val DAYS_PANEL_WIDTH = 130.dp

/**
 * From this height (three rows and up) the cards stop stretching their hours: chips keep
 * [TALL_CHIP_HEIGHT] (the square's strip [TALL_STRIP_HEIGHT]) and a scrolling list of the next
 * days takes the rest. The list shows as many [DAY_ROW_HEIGHT] rows as the real height has room
 * for, so one bucket per width serves every height from three rows up.
 */
private val TALL = 240.dp
private val TALL_CHIP_HEIGHT = 84.dp
private val TALL_STRIP_HEIGHT = 64.dp
private val DAY_ROW_HEIGHT = 34.dp

/**
 * At most 16: the platform limit for size-mapped RemoteViews. Widths step by about 40dp past
 * [WIDE_WIDTH], so a 3- or 4-cell widget (250–360dp on phones) gets the hours it has room for.
 */
private val BUCKETS = setOf(
    // One row: pill (compact, then condition + high/low, then 2, 3 and 4 hours)
    DpSize(110.dp, 48.dp), DpSize(110.dp, 80.dp),
    DpSize(MEDIUM_WIDTH, 80.dp), DpSize(WIDE_WIDTH, 80.dp),
    DpSize(290.dp, 80.dp), DpSize(330.dp, 80.dp),
    // Two rows, narrow: square card, the taller one with a strip of hours
    DpSize(110.dp, TWO_ROWS), DpSize(SQUARE_ROOMY, SQUARE_ROOMY),
    // Two rows, wide: card; taller ones have room for the hourly chips, the widest for the days
    DpSize(MEDIUM_WIDTH, TWO_ROWS), DpSize(MEDIUM_WIDTH, 170.dp),
    DpSize(260.dp, 170.dp), DpSize(DAYS_WIDTH, 170.dp),
    // Three rows and up: hours over a scrolling list of days; 3, 4 and 5 chips in the card
    DpSize(SQUARE_ROOMY, TALL), DpSize(MEDIUM_WIDTH, TALL),
    DpSize(260.dp, TALL), DpSize(DAYS_WIDTH, TALL)
)

@Composable
private fun WeatherWidgetContent(data: WeatherWidgetData) {
    val size = LocalSize.current
    val context = LocalContext.current
    val openAppAction = actionStartActivity(
        Intent(context, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_PLACE_ID, data.placeId)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
    )
    val root = GlanceModifier
        .fillMaxSize()
        .clickable(openAppAction)
    when {
        size.height < TWO_ROWS -> PillLayout(data, size, root)
        size.width < MEDIUM_WIDTH -> SquareLayout(data, size, root, openAppAction)
        else -> CardLayout(data, size, root, openAppAction)
    }
}

// ---- One row: pill ---------------------------------------------------------------------------

@Composable
private fun PillLayout(data: WeatherWidgetData, size: DpSize, root: GlanceModifier) {
    val colors = WidgetColors
    val tall = size.height >= 80.dp
    val badge = if (tall) 56.dp else 36.dp
    Row(
        modifier = root
            .background(ImageProvider(R.drawable.widget_shape_pill), colorFilter = ColorFilter.tint(colors.container))
            .padding(start = 6.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        WeatherBadge(data, badge)
        Spacer(GlanceModifier.width(10.dp))
        Column {
            Text(
                text = data.temperature,
                style = textStyle(colors.onContainer, if (tall) 24.sp else 20.sp, FontWeight.Medium),
                maxLines = 1
            )
            SecondLine(data, colors.onContainer)
        }

        if (size.width >= MEDIUM_WIDTH && data.hasWeather) {
            // Each hour needs about 42dp next to the reading
            val hourCount = ((size.width - 150.dp) / 42.dp).toInt().coerceIn(0, 5)
            if (size.width >= WIDE_WIDTH && data.hours.size >= 2 && hourCount >= 2) {
                Spacer(GlanceModifier.width(8.dp))
                PillHours(data.hours.take(hourCount), showIcon = tall)
            } else {
                Spacer(GlanceModifier.defaultWeight())
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = data.condition,
                        style = textStyle(colors.onContainer, 13.sp, FontWeight.Medium),
                        maxLines = 1
                    )
                    data.highLow?.let {
                        Text(text = it, style = textStyle(colors.onContainer, 13.sp), maxLines = 1)
                    }
                }
            }
        }
    }
}

/** Under the temperature: today's chance of rain, or a hint when there is no weather yet. */
@Composable
private fun SecondLine(data: WeatherWidgetData, color: ColorProvider) {
    val context = LocalContext.current
    when {
        !data.hasWeather -> Text(
            text = context.getString(R.string.widget_no_data),
            style = textStyle(color, 12.sp),
            maxLines = 1
        )
        data.precipitationToday != null -> IconText(
            iconRes = R.drawable.ic_widget_heavy_rain,
            text = data.precipitationToday,
            color = color,
            fontSize = 13.sp
        )
    }
}

@Composable
private fun RowScope.PillHours(hours: List<WeatherWidgetHour>, showIcon: Boolean) {
    val color = WidgetColors.onContainer
    Row(modifier = GlanceModifier.defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
        hours.forEach { hour ->
            Column(
                modifier = GlanceModifier.defaultWeight(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(text = hour.label, style = textStyle(color, 11.sp), maxLines = 1)
                if (showIcon) {
                    Image(
                        provider = ImageProvider(hour.effect.widgetIconRes()),
                        contentDescription = null,
                        modifier = GlanceModifier.size(16.dp),
                        colorFilter = ColorFilter.tint(color)
                    )
                }
                Text(text = hour.temperature, style = textStyle(color, 13.sp, FontWeight.Medium), maxLines = 1)
            }
        }
    }
}

// ---- Two rows, narrow: square card --------------------------------------------------------------

@Composable
private fun SquareLayout(data: WeatherWidgetData, size: DpSize, root: GlanceModifier, openAppAction: Action) {
    val colors = WidgetColors
    val color = colors.onContainer
    val roomy = size.width >= SQUARE_ROOMY && size.height >= SQUARE_ROOMY
    if (roomy && size.height >= TALL) {
        TallSquareLayout(data, root, openAppAction)
        return
    }
    Column(
        modifier = root
            .background(ImageProvider(R.drawable.widget_shape_card), colorFilter = ColorFilter.tint(colors.container))
            .padding(SQUARE_PADDING)
    ) {
        SquareTop(data, roomy)
        if (roomy && data.hasWeather) {
            // High/low and the chance of rain share one line, the hours take the rest
            Spacer(GlanceModifier.height(4.dp))
            SquareDetails(data)
            val hours = data.hours.take(3)
            if (hours.isNotEmpty()) {
                Spacer(GlanceModifier.height(6.dp))
                SquareHourStrip(hours, GlanceModifier.fillMaxWidth().defaultWeight())
            }
        } else {
            // Details sit at the bottom, so the card has no empty band under them
            Spacer(GlanceModifier.defaultWeight())
            data.highLow?.let { Text(text = it, style = textStyle(color, 12.sp), maxLines = 1) }
            SecondLine(data, color)
        }
    }
}

/** The square's top: temperature and condition, with the badge beside them. */
@Composable
private fun SquareTop(data: WeatherWidgetData, roomy: Boolean) {
    val color = WidgetColors.onContainer
    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Column(modifier = GlanceModifier.defaultWeight()) {
            Text(
                text = data.temperature,
                style = textStyle(color, if (roomy) 30.sp else 26.sp, FontWeight.Medium),
                maxLines = 1
            )
            if (data.hasWeather) {
                Text(text = data.condition, style = textStyle(color, 12.sp, FontWeight.Medium), maxLines = 1)
            }
        }
        WeatherBadge(data, if (roomy) 44.dp else 36.dp)
    }
}

/** Today's high/low and chance of rain on one line. */
@Composable
private fun SquareDetails(data: WeatherWidgetData) {
    val color = WidgetColors.onContainer
    Row(verticalAlignment = Alignment.CenterVertically) {
        data.highLow?.let {
            Text(text = it, style = textStyle(color, 12.sp), maxLines = 1)
            Spacer(GlanceModifier.width(8.dp))
        }
        data.precipitationToday?.let { IconText(R.drawable.ic_widget_heavy_rain, it, color, 12.sp) }
    }
}

/** The next hours side by side on one panel: time, icon and temperature. */
@Composable
private fun SquareHourStrip(hours: List<WeatherWidgetHour>, modifier: GlanceModifier) {
    val colors = WidgetColors
    Row(
        modifier = modifier
            .innerPanel(colors.chip, SQUARE_PADDING)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        hours.forEach { hour ->
            Column(
                modifier = GlanceModifier.defaultWeight(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(text = hour.label, style = textStyle(colors.onChip, 10.sp), maxLines = 1)
                Image(
                    provider = ImageProvider(hour.effect.widgetIconRes()),
                    contentDescription = null,
                    modifier = GlanceModifier.size(16.dp),
                    colorFilter = ColorFilter.tint(colors.onChip)
                )
                Text(
                    text = hour.temperature,
                    style = textStyle(colors.onChip, 12.sp, FontWeight.Medium),
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * The square three rows and up (2x3, 2x4): the strip of hours keeps [TALL_STRIP_HEIGHT] and a
 * scrolling list of the next days fills the rest.
 */
@Composable
private fun TallSquareLayout(data: WeatherWidgetData, root: GlanceModifier, openAppAction: Action) {
    val colors = WidgetColors
    Column(
        modifier = root
            .background(ImageProvider(R.drawable.widget_shape_card), colorFilter = ColorFilter.tint(colors.container))
            .padding(SQUARE_PADDING)
    ) {
        SquareTop(data, roomy = true)
        if (!data.hasWeather) {
            Spacer(GlanceModifier.defaultWeight())
            SecondLine(data, colors.onContainer)
            return@Column
        }
        Spacer(GlanceModifier.height(4.dp))
        SquareDetails(data)
        val hours = data.hours.take(3)
        if (hours.isNotEmpty()) {
            Spacer(GlanceModifier.height(6.dp))
            SquareHourStrip(hours, GlanceModifier.fillMaxWidth().height(TALL_STRIP_HEIGHT))
        }
        if (data.days.isNotEmpty()) {
            Spacer(GlanceModifier.height(6.dp))
            DayList(
                data.days,
                showChance = false,
                cardPadding = SQUARE_PADDING,
                openAppAction = openAppAction,
                modifier = GlanceModifier.fillMaxWidth().defaultWeight()
            )
        }
    }
}

// ---- Two rows, wide: card with hourly chips -------------------------------------------------

@Composable
private fun CardLayout(data: WeatherWidgetData, size: DpSize, root: GlanceModifier, openAppAction: Action) {
    val colors = WidgetColors
    val wide = size.width >= WIDE_WIDTH
    if (size.height >= TALL) {
        TallCardLayout(data, size, root, openAppAction)
        return
    }
    // Room left for the chips under the 46dp header, the 10dp gap and the 14dp padding
    val chipHeight = size.height - 84.dp
    // Chips always show the weather icon; without room for it the card shows only the header
    val content = when {
        chipHeight >= 80.dp -> ChipContent.FULL
        chipHeight >= 58.dp -> ChipContent.NO_CHANCE
        else -> null
    }
    // The widest cards give about 130dp to the next days, the hours share the rest
    val canShowDays = size.width >= DAYS_WIDTH && data.days.size >= 2
    val hoursWidth = size.width - 22.dp - if (canShowDays) DAYS_PANEL_WIDTH else 0.dp
    // Each chip wants about 52dp of width
    val chipCount = (hoursWidth / 52.dp).toInt().coerceIn(3, WeatherWidgetData.MAX_HOURS)
    val hours = data.hours.take(chipCount)
    val showDays = canShowDays && content != null && hours.isNotEmpty()
    Column(
        modifier = root
            .background(ImageProvider(R.drawable.widget_shape_card), colorFilter = ColorFilter.tint(colors.container))
            .padding(CARD_PADDING)
    ) {
        CardHeader(data, showHighLow = !showDays, showWind = wide)

        if (content != null && hours.isNotEmpty()) {
            Spacer(GlanceModifier.height(10.dp))
            Row(modifier = GlanceModifier.fillMaxWidth().defaultWeight()) {
                hours.forEach { hour ->
                    // Padding instead of spacers keeps the row under Glance's 10-children limit
                    Box(modifier = GlanceModifier.defaultWeight().fillMaxHeight().padding(horizontal = 3.dp)) {
                        HourChip(hour, content)
                    }
                }
                if (showDays) {
                    Box(modifier = GlanceModifier.width(DAYS_PANEL_WIDTH).fillMaxHeight().padding(start = 3.dp)) {
                        DaysPanel(data.days.take(SIDE_PANEL_DAYS))
                    }
                }
            }
        }
    }
}

/** Days in the side panel of the two-row card. */
private const val SIDE_PANEL_DAYS = 3

private enum class ChipContent { FULL, NO_CHANCE }

/** The card's top row: badge, temperature and place, then today's details on the right. */
@Composable
private fun CardHeader(data: WeatherWidgetData, showHighLow: Boolean, showWind: Boolean) {
    val color = WidgetColors.onContainer
    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        WeatherBadge(data, 46.dp)
        Spacer(GlanceModifier.width(10.dp))
        Column(modifier = GlanceModifier.defaultWeight()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text = data.temperature, style = textStyle(color, 28.sp, FontWeight.Medium), maxLines = 1)
                if (data.isStale) {
                    Spacer(GlanceModifier.width(6.dp))
                    Text(
                        text = LocalContext.current.getString(R.string.widget_outdated),
                        style = textStyle(color, 11.sp),
                        maxLines = 1,
                        modifier = GlanceModifier
                            .clickable(actionRunCallback<WeatherWidgetRefreshAction>())
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                    )
                }
            }
            if (data.hasWeather) {
                Text(text = data.conditionAndPlace, style = textStyle(color, 12.sp), maxLines = 1)
            } else {
                SecondLine(data, color)
            }
        }
        if (data.hasWeather) {
            Spacer(GlanceModifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                data.highLow?.takeIf { showHighLow }?.let {
                    Text(text = it, style = textStyle(color, 13.sp, FontWeight.Medium), maxLines = 1)
                }
                data.precipitationToday?.let {
                    IconText(R.drawable.ic_widget_heavy_rain, it, color, 13.sp)
                }
                if (showWind) {
                    IconText(R.drawable.ic_widget_wind, data.wind, color, 13.sp)
                }
            }
        }
    }
}

// ---- Three rows and up: chips over a list of days ------------------------------------------------

/**
 * The tall card: chips keep their size instead of stretching, and a scrolling list of the next
 * days (up to a week) takes the height that is left, showing as many as the real height fits.
 */
@Composable
private fun TallCardLayout(data: WeatherWidgetData, size: DpSize, root: GlanceModifier, openAppAction: Action) {
    val colors = WidgetColors
    val showDays = data.days.size >= 2
    // Each chip wants about 52dp of width; nothing sits beside them here
    val chipCount = ((size.width - 22.dp) / 52.dp).toInt().coerceIn(3, WeatherWidgetData.MAX_HOURS)
    val hours = data.hours.take(chipCount)
    Column(
        modifier = root
            .background(ImageProvider(R.drawable.widget_shape_card), colorFilter = ColorFilter.tint(colors.container))
            .padding(CARD_PADDING)
    ) {
        CardHeader(data, showHighLow = !showDays, showWind = size.width >= WIDE_WIDTH)
        if (hours.isNotEmpty()) {
            Spacer(GlanceModifier.height(8.dp))
            Row(modifier = GlanceModifier.fillMaxWidth().height(TALL_CHIP_HEIGHT)) {
                hours.forEach { hour ->
                    Box(modifier = GlanceModifier.defaultWeight().fillMaxHeight().padding(horizontal = 3.dp)) {
                        HourChip(hour, ChipContent.FULL)
                    }
                }
            }
        }
        if (showDays) {
            Spacer(GlanceModifier.height(8.dp))
            Box(modifier = GlanceModifier.fillMaxWidth().defaultWeight().padding(horizontal = 3.dp)) {
                DayList(
                    days = data.days,
                    showChance = true,
                    cardPadding = CARD_PADDING,
                    openAppAction = openAppAction,
                    modifier = GlanceModifier.fillMaxSize()
                )
            }
        }
    }
}

/**
 * The days on a panel that fills the space it is given: rows of [DAY_ROW_HEIGHT] in a list the
 * launcher scrolls, so the real height decides how many show. Rows inside a list do not pass
 * clicks to the card, so each opens the app itself.
 */
@Composable
private fun DayList(
    days: List<WeatherWidgetDay>,
    showChance: Boolean,
    cardPadding: Dp,
    openAppAction: Action,
    modifier: GlanceModifier
) {
    val colors = WidgetColors
    Box(modifier = modifier.innerPanel(colors.chip, cardPadding).padding(horizontal = 10.dp, vertical = 2.dp)) {
        LazyColumn(modifier = GlanceModifier.fillMaxSize()) {
            items(days) { day ->
                DayRow(
                    day,
                    showChance,
                    GlanceModifier
                        .fillMaxWidth()
                        .height(DAY_ROW_HEIGHT)
                        .clickable(openAppAction)
                )
            }
        }
    }
}

/** Today and the next days in the two-row card's side panel, sharing its height evenly. */
@Composable
private fun DaysPanel(days: List<WeatherWidgetDay>) {
    val colors = WidgetColors
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .innerPanel(colors.chip, CARD_PADDING)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        days.forEach { day ->
            DayRow(day, showChance = false, GlanceModifier.fillMaxWidth().defaultWeight())
        }
    }
}

/** One day: name, icon, high and low; with [showChance], its chance of rain or snow before the icon. */
@Composable
private fun DayRow(day: WeatherWidgetDay, showChance: Boolean, modifier: GlanceModifier) {
    val color = WidgetColors.onChip
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = day.label,
            style = textStyle(color, 12.sp, FontWeight.Medium),
            maxLines = 1,
            modifier = GlanceModifier.defaultWeight()
        )
        if (showChance && day.precipitation != null) {
            Text(text = day.precipitation, style = textStyle(color, 11.sp), maxLines = 1)
            Spacer(GlanceModifier.width(6.dp))
        }
        Image(
            provider = ImageProvider(day.effect.widgetIconRes()),
            contentDescription = null,
            modifier = GlanceModifier.size(16.dp),
            colorFilter = ColorFilter.tint(color)
        )
        Spacer(GlanceModifier.width(6.dp))
        Text(text = day.high, style = textStyle(color, 12.sp, FontWeight.Medium), maxLines = 1)
        Spacer(GlanceModifier.width(4.dp))
        Text(text = day.low, style = textStyle(color, 12.sp), maxLines = 1)
    }
}

@Composable
private fun HourChip(hour: WeatherWidgetHour, content: ChipContent) {
    val colors = WidgetColors
    val background = colors.chip
    val color = colors.onChip
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(ImageProvider(R.drawable.widget_shape_pill), colorFilter = ColorFilter.tint(background))
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = hour.label, style = textStyle(color, 11.sp), maxLines = 1)
        Spacer(GlanceModifier.height(2.dp))
        Image(
            provider = ImageProvider(hour.effect.widgetIconRes()),
            contentDescription = null,
            modifier = GlanceModifier.size(20.dp),
            colorFilter = ColorFilter.tint(color)
        )
        Spacer(GlanceModifier.height(2.dp))
        Text(text = hour.temperature, style = textStyle(color, 14.sp, FontWeight.Medium), maxLines = 1)
        if (content == ChipContent.FULL) {
            Text(text = hour.precipitation ?: "–", style = textStyle(color, 10.sp), maxLines = 1)
        }
    }
}

// ---- Shared pieces ----------------------------------------------------------------------------

/**
 * A panel inside a card whose curve nests in the card's: the card's corner (the system widget
 * radius, widget_dimens.xml) minus the card's padding. Before Android 12 Glance cannot round
 * corners, so a fixed shape stands in.
 */
@Composable
private fun GlanceModifier.innerPanel(color: ColorProvider, cardPadding: Dp): GlanceModifier {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
        return background(ImageProvider(R.drawable.widget_shape_inner), colorFilter = ColorFilter.tint(color))
    }
    val resources = LocalContext.current.resources
    val cardRadius = (resources.getDimension(R.dimen.widget_card_radius) / resources.displayMetrics.density).dp
    return background(color).cornerRadius((cardRadius - cardPadding).coerceAtLeast(8.dp))
}

/** The weather icon on its expressive shape (sun burst, moon circle or cookie). */
@Composable
private fun WeatherBadge(data: WeatherWidgetData, size: Dp) {
    val colors = WidgetColors
    Box(
        modifier = GlanceModifier
            .size(size)
            .background(ImageProvider(data.effect.widgetBadgeShapeRes()), colorFilter = ColorFilter.tint(colors.badge)),
        contentAlignment = Alignment.Center
    ) {
        Image(
            provider = ImageProvider(data.effect.widgetIconRes()),
            contentDescription = data.condition,
            modifier = GlanceModifier.size(size * 0.55f),
            colorFilter = ColorFilter.tint(colors.onBadge)
        )
    }
}

@Composable
private fun IconText(iconRes: Int, text: String, color: ColorProvider, fontSize: TextUnit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Image(
            provider = ImageProvider(iconRes),
            contentDescription = null,
            modifier = GlanceModifier.size((fontSize.value - 1f).dp),
            colorFilter = ColorFilter.tint(color)
        )
        Spacer(GlanceModifier.width(3.dp))
        Text(text = text, style = textStyle(color, fontSize), maxLines = 1)
    }
}

private fun textStyle(
    color: ColorProvider,
    fontSize: TextUnit,
    fontWeight: FontWeight = FontWeight.Normal
): TextStyle = TextStyle(color = color, fontSize = fontSize, fontWeight = fontWeight)
