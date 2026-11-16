package com.savsir.skylayer.engine.canvas

import android.os.Handler
import android.os.HandlerThread
import android.view.Choreographer
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Lets a plain (non-Looper) render thread start its frames right on a display VSync.
 *
 * Sleeping on a timer alone drifts against the display refresh, so frames get shown for an uneven
 * number of refreshes (visible stutter) even though the device does the full amount of work.
 * Waiting for the VSync turns the same work into an even cadence.
 */
internal class VsyncGate {

    private val thread = HandlerThread("SkyLayerVsync").apply { start() }
    private val handler = Handler(thread.looper)
    private val lock = ReentrantLock()
    private val vsyncArrived = lock.newCondition()
    private var requested = false
    private var vsyncCount = 0L
    private var lastVsyncNs = 0L

    private val frameCallback = Choreographer.FrameCallback { frameTimeNanos ->
        lock.withLock {
            requested = false
            lastVsyncNs = frameTimeNanos
            vsyncCount++
            vsyncArrived.signalAll()
        }
    }

    private val postCallback = Runnable {
        runCatching { Choreographer.getInstance().postFrameCallback(frameCallback) }
            .onFailure { lock.withLock { requested = false } }
    }

    /**
     * Blocks until the next VSync, or until [timeoutNs] elapsed (screen off, no display events).
     * @return the frame start time on the [System.nanoTime] clock.
     */
    @Throws(InterruptedException::class)
    fun awaitNextVsync(timeoutNs: Long): Long {
        lock.withLock {
            val target = vsyncCount + 1
            if (!requested) {
                requested = handler.post(postCallback)
            }
            val deadlineNs = System.nanoTime() + timeoutNs
            while (vsyncCount < target) {
                val remainingNs = deadlineNs - System.nanoTime()
                if (remainingNs <= 0L) return System.nanoTime()
                vsyncArrived.await(remainingNs, TimeUnit.NANOSECONDS)
            }
            val nowNs = System.nanoTime()
            return lastVsyncNs.coerceIn(nowNs - MAX_VSYNC_AGE_NS, nowNs)
        }
    }

    fun release() {
        thread.quitSafely()
    }

    private companion object {
        const val MAX_VSYNC_AGE_NS = 20_000_000L
    }
}
