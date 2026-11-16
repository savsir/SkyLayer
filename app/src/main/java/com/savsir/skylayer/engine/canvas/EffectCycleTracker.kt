package com.savsir.skylayer.engine.canvas

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Tracks the start time / generation of the current weather effect cycle.
 *
 * Restart requests that arrive almost simultaneously while a cycle is already running
 * (e.g. SCREEN_ON + USER_PRESENT + onVisibilityChanged) are merged into a single cycle so the
 * device is not asked to run several full-length effect cycles back to back.
 */
internal class EffectCycleTracker(
    private val clockNs: () -> Long = System::nanoTime,
    private val debounceNs: Long = RESTART_DEBOUNCE_NS
) {
    private val startNs = AtomicLong(clockNs())
    private val stopped = AtomicBoolean(false)
    private val generationCounter = AtomicInteger(0)

    val isStopped: Boolean get() = stopped.get()
    val generation: Int get() = generationCounter.get()
    val cycleStartNs: Long get() = startNs.get()

    /** @return true if a new cycle was started, false if the request was merged into the running one. */
    fun restart(): Boolean {
        val now = clockNs()
        if (!stopped.get() && now - startNs.get() < debounceNs) return false
        stopped.set(false)
        generationCounter.incrementAndGet()
        startNs.set(now)
        return true
    }

    fun stop() {
        stopped.set(true)
    }

    companion object {
        const val RESTART_DEBOUNCE_NS = 1_500_000_000L
    }
}
