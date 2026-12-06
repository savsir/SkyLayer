package com.savsir.skylayer.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import com.savsir.skylayer.SkyLayerApp
import com.savsir.skylayer.worker.WeatherSyncWorker

class WeatherWidgetReceiver : GlanceAppWidgetReceiver() {

    override val glanceAppWidget: GlanceAppWidget = WeatherWidget()

    /**
     * After an app update the launcher shows the initial layout until the widget is drawn again,
     * and no APPWIDGET_UPDATE comes on its own: draw every placed widget now.
     */
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, WeatherWidgetReceiver::class.java))
            if (ids.isNotEmpty()) onUpdate(context, manager, ids)
            return
        }
        super.onReceive(context, intent)
    }

    /** The first widget was placed: fetch now, so it does not wait for the next periodic sync. */
    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        WeatherSyncWorker.refreshNow(context)
    }

    /** Let Glance clean up its widget session/state, and prune our city bindings asynchronously. */
    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        (context.applicationContext as? SkyLayerApp)?.onWidgetsDeleted(appWidgetIds)
    }
}
