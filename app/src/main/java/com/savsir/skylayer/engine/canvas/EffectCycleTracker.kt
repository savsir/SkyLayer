package com.savsir.skylayer.engine.canvas

import java.util.concurrent.atomic.AtomicReference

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
    private data class State(
        val startNs: Long,
        val stopped: Boolean,
        val generation: Long
    )

    private val state = AtomicReference(State(startNs = clockNs(), stopped = false, generation = 0L))

    val isStopped: Boolean get() = state.get().stopped
    val generation: Int get() = state.get().generation.toInt()
    val cycleStartNs: Long get() = state.get().startNs

    /** @return true if a new cycle was started, false if the request was merged into the running one. */
    fun restart(): Boolean {
        val now = clockNs()
        while (true) {
            val current = state.get()
            if (!current.stopped && now - current.startNs < debounceNs) return false
            val next = State(startNs = now, stopped = false, generation = current.generation + 1L)
            if (state.compareAndSet(current, next)) return true
        }
    }

    fun stop() {
        while (true) {
            val current = state.get()
            if (current.stopped) return
            val next = current.copy(stopped = true)
            if (state.compareAndSet(current, next)) return
        }
    }

    companion object {
        const val RESTART_DEBOUNCE_NS = 1_500_000_000L
    }
}
