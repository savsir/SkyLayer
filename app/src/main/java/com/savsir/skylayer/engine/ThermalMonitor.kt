package com.savsir.skylayer.engine

import android.content.Context
import android.os.Build
import android.os.PowerManager
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Publishes a coarse thermal level (0 normal, 1 light, 2 moderate, 3 severe) from the platform
 * thermal status (API 29+). Listening is reference counted so it only runs while a renderer is alive.
 * On API < 29 the level is always 0.
 */
class ThermalMonitor(context: Context) {

    private val appContext = context.applicationContext
    private val _level = MutableStateFlow(0)
    val level: StateFlow<Int> = _level

    private var refCount = 0
    private var listener: Any? = null

    @Synchronized
    fun acquire() {
        refCount++
        if (refCount == 1 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            register()
        }
    }

    @Synchronized
    fun release() {
        if (refCount == 0) return
        refCount--
        if (refCount == 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            unregister()
            _level.value = 0
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun register() {
        val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        val thisListener = object : PowerManager.OnThermalStatusChangedListener {
            override fun onThermalStatusChanged(status: Int) {
                synchronized(this@ThermalMonitor) {
                    if (listener !== this) return
                    _level.value = levelForStatus(status)
                }
            }
        }
        listener = thisListener
        runCatching {
            pm.addThermalStatusListener(ContextCompat.getMainExecutor(appContext), thisListener)
            _level.value = levelForStatus(pm.currentThermalStatus)
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun unregister() {
        val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val l = listener as? PowerManager.OnThermalStatusChangedListener
        if (pm != null && l != null) {
            runCatching { pm.removeThermalStatusListener(l) }
        }
        listener = null
    }

    companion object {
        // Mirrors PowerManager.THERMAL_STATUS_* (NONE=0, LIGHT=1, MODERATE=2, SEVERE=3, ...)
        private const val STATUS_LIGHT = 1
        private const val STATUS_MODERATE = 2
        private const val STATUS_SEVERE = 3

        internal fun levelForStatus(status: Int): Int = when {
            status >= STATUS_SEVERE -> 3
            status >= STATUS_MODERATE -> 2
            status >= STATUS_LIGHT -> 1
            else -> 0
        }
    }
}
