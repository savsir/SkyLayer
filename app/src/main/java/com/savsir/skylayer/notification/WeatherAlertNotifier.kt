package com.savsir.skylayer.notification

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.text.format.DateFormat
import android.util.Log
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.savsir.skylayer.MainActivity
import com.savsir.skylayer.R
import com.savsir.skylayer.domain.model.DailySummary
import com.savsir.skylayer.domain.model.UserSettings
import com.savsir.skylayer.domain.model.WeatherAlert
import com.savsir.skylayer.domain.model.WeatherAlertType
import com.savsir.skylayer.domain.model.isPrecipitation
import com.savsir.skylayer.ui.format.UnitFormat
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Posts the weather alerts of a background sync, one notification per [WeatherAlertType], and the
 * morning [DailySummary] on its own channel.
 */
class WeatherAlertNotifier(context: Context) {

    private val context = context.applicationContext
    private val manager = NotificationManagerCompat.from(this.context)

    /** Whether a notification would reach the user: app notifications and the alerts channel are on. */
    fun canNotify(): Boolean = canNotifyOn(CHANNEL_ID)

    /** Whether the daily summary would reach the user: app notifications and its channel are on. */
    fun canNotifySummary(): Boolean = canNotifyOn(SUMMARY_CHANNEL_ID)

    private fun canNotifyOn(channelId: String): Boolean {
        if (!manager.areNotificationsEnabled()) return false
        // Not created yet (nothing sent on it so far) counts as on
        val channel = manager.getNotificationChannelCompat(channelId) ?: return true
        return channel.importance != NotificationManagerCompat.IMPORTANCE_NONE
    }

    private fun hasPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    /**
     * The morning summary of the day ahead at [placeName]; one notification, replaced each day.
     * @param utcOffsetSeconds offset of the forecast place, so the hour in the text is local there.
     */
    fun showDailySummary(
        summary: DailySummary,
        placeName: String,
        settings: UserSettings,
        utcOffsetSeconds: Int
    ) {
        if (!canNotifySummary() || !hasPermission()) return
        val localized = localizedContext(settings)
        val channel = NotificationChannelCompat.Builder(SUMMARY_CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_DEFAULT)
            .setName(localized.getString(R.string.notification_channel_daily_summary))
            .build()
        manager.createNotificationChannel(channel)

        val high = UnitFormat.temperature(summary.maxCelsius, settings.temperatureUnit)
        val low = UnitFormat.temperature(summary.minCelsius, settings.temperatureUnit)
        val title = if (placeName.isNotBlank()) {
            localized.getString(R.string.daily_summary_title_place, placeName, high, low)
        } else {
            localized.getString(R.string.daily_summary_title, high, low)
        }
        val hourFormat = hourFormatter(localized, ZoneOffset.ofTotalSeconds(utcOffsetSeconds))
        val parts = buildList {
            summary.effectType?.let { add(localized.getString(it.labelRes)) }
            val rainFrom = summary.rainFromMillis
            val chance = summary.precipitationProbabilityMax
            when {
                rainFrom != null -> add(
                    localized.getString(
                        R.string.daily_summary_rain_from,
                        hourFormat.format(Instant.ofEpochMilli(rainFrom))
                    )
                )
                chance != null && chance > 0 -> add(localized.getString(R.string.daily_summary_rain_chance, chance))
                chance == 0 || (chance == null && summary.effectType?.isPrecipitation() != true) ->
                    add(localized.getString(R.string.daily_summary_dry))
            }
        }
        val body = parts.joinToString(separator = ". ", postfix = ".")

        val notification = NotificationCompat.Builder(context, SUMMARY_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_weather)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(openAppIntent())
            .setAutoCancel(true)
            .build()
        try {
            manager.notify(SUMMARY_NOTIFICATION_ID, notification)
        } catch (error: SecurityException) {
            Log.w(TAG, "could not post the daily summary", error)
        }
    }

    /**
     * @param utcOffsetSeconds offset of the forecast place, so the hour in the text is local there;
     * null uses the phone's time zone.
     */
    fun show(
        alerts: List<WeatherAlert>,
        settings: UserSettings,
        utcOffsetSeconds: Int? = null
    ): List<WeatherAlertType> {
        if (alerts.isEmpty() || !canNotify() || !hasPermission()) return emptyList()

        val localized = localizedContext(settings)
        ensureChannel(localized)

        val zone: ZoneId = utcOffsetSeconds?.let { ZoneOffset.ofTotalSeconds(it) } ?: ZoneId.systemDefault()
        val hourFormat = hourFormatter(localized, zone)
        val contentIntent = openAppIntent()

        val posted = mutableListOf<WeatherAlertType>()
        alerts.forEach { alert ->
            val (title, body) = text(localized, alert, settings, hourFormat)
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_weather)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .build()
            try {
                manager.notify(notificationIdFor(alert.type), notification)
                posted += alert.type
            } catch (error: SecurityException) {
                // Permission revoked between the check and the post
                Log.w(TAG, "could not post a weather alert", error)
            }
        }
        return posted
    }

    fun showTestNotification(settings: UserSettings): Boolean {
        if (!canNotify() || !hasPermission()) return false
        val localized = localizedContext(settings)
        ensureChannel(localized)
        val title = localized.getString(R.string.alert_test_title)
        val body = localized.getString(R.string.alert_test_body)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_weather)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(openAppIntent())
            .setAutoCancel(true)
            .build()
        return try {
            manager.notify(TEST_NOTIFICATION_ID, notification)
            true
        } catch (error: SecurityException) {
            Log.w(TAG, "could not post the test alert", error)
            false
        }
    }

    private fun hourFormatter(localized: Context, zone: ZoneId): DateTimeFormatter =
        DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a")
            .withLocale(localized.resources.configuration.locales[0])
            .withZone(zone)

    /** Created on the first alert, not at start-up; re-creating only refreshes its (localized) name. */
    private fun ensureChannel(localized: Context) {
        val channel = NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_DEFAULT)
            .setName(localized.getString(R.string.notification_channel_alerts))
            .build()
        manager.createNotificationChannel(channel)
    }

    private fun notificationIdFor(type: WeatherAlertType): Int = when (type) {
        WeatherAlertType.RAIN_SOON -> NOTIFICATION_ID_BASE + 0
        WeatherAlertType.FROST -> NOTIFICATION_ID_BASE + 1
        WeatherAlertType.HEAT -> NOTIFICATION_ID_BASE + 2
        WeatherAlertType.HIGH_UV -> NOTIFICATION_ID_BASE + 3
        WeatherAlertType.POOR_AIR -> NOTIFICATION_ID_BASE + 4
        WeatherAlertType.STRONG_WIND -> NOTIFICATION_ID_BASE + 5
    }

    private fun text(
        localized: Context,
        alert: WeatherAlert,
        settings: UserSettings,
        hourFormat: DateTimeFormatter
    ): Pair<String, String> = when (alert.type) {
        WeatherAlertType.RAIN_SOON -> localized.getString(R.string.alert_rain_soon_title) to
            localized.getString(
                R.string.alert_rain_soon_body,
                alert.value.roundToInt(),
                hourFormat.format(Instant.ofEpochMilli(alert.atMillis))
            )
        WeatherAlertType.FROST -> localized.getString(R.string.alert_frost_title) to
            localized.getString(
                R.string.alert_frost_body,
                UnitFormat.temperature(alert.value, settings.temperatureUnit)
            )
        WeatherAlertType.HEAT -> localized.getString(R.string.alert_heat_title) to
            localized.getString(
                R.string.alert_heat_body,
                UnitFormat.temperature(alert.value, settings.temperatureUnit)
            )
        WeatherAlertType.HIGH_UV -> localized.getString(R.string.alert_high_uv_title) to
            localized.getString(R.string.alert_high_uv_body, alert.value.roundToInt())
        WeatherAlertType.POOR_AIR -> localized.getString(R.string.alert_poor_air_title) to
            localized.getString(R.string.alert_poor_air_body, alert.value.roundToInt())
        WeatherAlertType.STRONG_WIND -> localized.getString(R.string.alert_strong_wind_title) to
            localized.getString(
                R.string.alert_strong_wind_body,
                UnitFormat.windSpeed(localized, alert.value, settings.windSpeedUnit),
                hourFormat.format(Instant.ofEpochMilli(alert.atMillis))
            )
    }

    /**
     * The app language is applied to activities; a worker's application context may still carry
     * the system language (before API 33), so the chosen one is applied here.
     */
    private fun localizedContext(settings: UserSettings): Context {
        val tag = settings.language.tag
        if (tag.isEmpty()) return context
        val config = Configuration(context.resources.configuration)
        config.setLocale(Locale.forLanguageTag(tag))
        return context.createConfigurationContext(config)
    }

    companion object {
        const val CHANNEL_ID = "weather_alerts"
        const val SUMMARY_CHANNEL_ID = "daily_summary"
        private const val SUMMARY_NOTIFICATION_ID = 2000
        private const val NOTIFICATION_ID_BASE = 1000
        private const val TEST_NOTIFICATION_ID = NOTIFICATION_ID_BASE + 99
        private const val TAG = "WeatherAlertNotifier"
    }
}
