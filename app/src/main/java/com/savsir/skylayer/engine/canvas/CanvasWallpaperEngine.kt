package com.savsir.skylayer.engine.canvas

import android.graphics.Canvas
import android.os.Build
import android.view.Surface
import android.view.SurfaceHolder
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Lightweight render-thread engine that drives [CssWeatherOverlayRenderer] onto a
 * [SurfaceHolder] using hardware-accelerated Canvas locking (`lockHardwareCanvas`).
 *
 * While animating, frames start on a display VSync ([VsyncGate]) and the compositor is told the
 * intended frame rate, so the work done per second turns into an even cadence instead of jitter.
 */
class CanvasWallpaperEngine(
    private val renderer: CssWeatherOverlayRenderer
) {
    private val lock = ReentrantLock()
    private val condition = lock.newCondition()

    private var thread: RenderThread? = null
    private var activeHolder: SurfaceHolder? = null
    private var surfaceWidth: Int = 0
    private var surfaceHeight: Int = 0
    private var hasValidSize: Boolean = false
    private var isDrawing: Boolean = false
    private var surfaceUpdated: Boolean = false
    private var renderRequested: Boolean = false
    private var needsInitialFrame: Boolean = false
    private var rendererIdle: Boolean = false
    private var isVisible: Boolean = false
    private var lowPowerMode: Boolean = false
    private var thermalLevel: Int = RenderPolicy.THERMAL_NORMAL
    private var shouldExit: Boolean = false
    private var frameSequence: Long = 0L
    private val vsyncGate = VsyncGate()

    fun start() {
        lock.withLock {
            if (thread == null) {
                shouldExit = false
                thread = RenderThread().apply { start() }
            }
        }
    }

    fun onSurfaceAvailable(holder: SurfaceHolder, width: Int, height: Int) {
        lock.withLock {
            activeHolder = holder
            if (width > 1 && height > 1) {
                surfaceWidth = width
                surfaceHeight = height
                hasValidSize = true
                surfaceUpdated = true
                needsInitialFrame = true
                rendererIdle = false
            } else {
                hasValidSize = false
            }
            condition.signalAll()
        }
    }

    fun onSurfaceSizeChanged(width: Int, height: Int) {
        lock.withLock {
            if (width > 1 && height > 1) {
                surfaceWidth = width
                surfaceHeight = height
                hasValidSize = true
                surfaceUpdated = true
                needsInitialFrame = true
                rendererIdle = false
                condition.signalAll()
            }
        }
    }

    fun onSurfaceRedrawNeeded() {
        lock.withLock {
            if (!hasValidSize || activeHolder == null) return
            val targetSeq = frameSequence + 1L
            needsInitialFrame = true
            renderRequested = true
            rendererIdle = false
            condition.signalAll()

            if (thread != null && renderer.hasSnapshot()) {
                val deadlineNs = System.nanoTime() + 500_000_000L
                while (!shouldExit && activeHolder != null && hasValidSize && frameSequence < targetSeq) {
                    val remainingNs = deadlineNs - System.nanoTime()
                    if (remainingNs <= 0L) break
                    condition.await(remainingNs, TimeUnit.NANOSECONDS)
                }
            }
        }
    }

    fun onSurfaceDestroyed() {
        lock.withLock {
            activeHolder = null
            hasValidSize = false
            needsInitialFrame = false
            surfaceUpdated = true
            condition.signalAll()

            // Wait for any in-flight lockHardwareCanvas..unlockCanvasAndPost to finish
            val deadlineNs = System.nanoTime() + 500_000_000L
            while (isDrawing) {
                val remainingNs = deadlineNs - System.nanoTime()
                if (remainingNs <= 0L) break
                condition.await(remainingNs, TimeUnit.NANOSECONDS)
            }
        }
    }

    fun setVisible(visible: Boolean) {
        lock.withLock {
            isVisible = visible
            if (visible) {
                rendererIdle = false
                renderRequested = true
            }
            condition.signalAll()
        }
    }

    fun requestRender() {
        lock.withLock {
            renderRequested = true
            rendererIdle = false
            condition.signalAll()
        }
    }

    fun setLowPowerMode(enabled: Boolean) {
        lock.withLock {
            lowPowerMode = enabled
            renderer.setPerformanceHints(enabled, thermalLevel)
            condition.signalAll()
        }
    }

    /** 0 = normal, 1 = light, 2 = moderate (reduced), 3 = severe (effects paused until the device cools). */
    fun setThermalLevel(level: Int) {
        lock.withLock {
            if (thermalLevel == level) return
            thermalLevel = level
            renderer.setPerformanceHints(lowPowerMode, level)
            renderRequested = true
            rendererIdle = false
            condition.signalAll()
        }
    }

    fun release() {
        val worker: RenderThread? = lock.withLock {
            shouldExit = true
            isVisible = false
            activeHolder = null
            condition.signalAll()
            thread
        }
        try {
            worker?.join(1500L)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        lock.withLock {
            thread = null
        }
        vsyncGate.release()
        // If the render thread is still drawing after the join timeout, leave the renderer alone
        // (the GC frees it later) instead of tearing it down under that thread.
        if (worker == null || !worker.isAlive) {
            renderer.release()
        }
    }

    private companion object {
        /** Wake this long before a frame is due so the VSync it should start on is not missed. */
        const val VSYNC_SLACK_NS = 3_000_000L
        /** Fallback when no display events arrive (e.g. screen turning off). */
        const val VSYNC_TIMEOUT_NS = 34_000_000L
    }

    private inner class RenderThread : Thread("SkyLayerCanvasThread") {
        override fun run() {
            try {
                var frameStartNs = System.nanoTime()
                var paceToVsync = false
                var hintedSurface: Surface? = null
                var hintedFrameRate = 0f
                while (true) {
                    var holder: SurfaceHolder? = null
                    var width = 1
                    var height = 1
                    var lowPower = false
                    var exitRequested = false

                    var forceSingleFrame = false
                    lock.withLock {
                        while (!shouldExit && (
                                activeHolder == null ||
                                    !hasValidSize ||
                                    !renderer.hasSnapshot() ||
                                    (!needsInitialFrame && (!isVisible || (rendererIdle && !surfaceUpdated && !renderRequested)))
                                )
                        ) {
                            condition.await()
                            paceToVsync = false
                        }
                        if (shouldExit) {
                            exitRequested = true
                        } else {
                            holder = activeHolder
                            width = surfaceWidth
                            height = surfaceHeight
                            lowPower = lowPowerMode
                            forceSingleFrame = needsInitialFrame
                            needsInitialFrame = false
                            surfaceUpdated = false
                            renderRequested = false
                            rendererIdle = false
                        }
                    }

                    if (exitRequested) break
                    val targetHolder = holder ?: continue

                    frameStartNs = if (paceToVsync) {
                        vsyncGate.awaitNextVsync(VSYNC_TIMEOUT_NS)
                    } else {
                        System.nanoTime()
                    }
                    paceToVsync = false

                    var canDraw = false
                    lock.withLock {
                        if (shouldExit) {
                            exitRequested = true
                        } else if (activeHolder === targetHolder && hasValidSize) {
                            width = surfaceWidth
                            height = surfaceHeight
                            lowPower = lowPowerMode
                            isDrawing = true
                            canDraw = true
                        }
                    }
                    if (exitRequested) break
                    if (!canDraw) continue

                    var keepAnimating = false
                    var framePosted = false
                    try {
                        val canvas = lockCanvasCompat(targetHolder)
                        if (canvas != null) {
                            try {
                                keepAnimating = renderer.drawFrame(canvas, width, height)
                                framePosted = true
                            } finally {
                                runCatching { targetHolder.unlockCanvasAndPost(canvas) }
                            }
                        } else if (forceSingleFrame && targetHolder.surface?.isValid == true) {
                            lock.withLock {
                                if (activeHolder === targetHolder) {
                                    needsInitialFrame = true
                                }
                            }
                        }
                    } finally {
                        lock.withLock {
                            isDrawing = false
                            condition.signalAll()
                        }
                    }

                    val frameIntervalMs = renderer.recommendedFrameIntervalMs(lowPower)
                    // Wake slightly before the frame is due, then start it on the following VSync.
                    val sleepNs = frameStartNs + frameIntervalMs * 1_000_000L - VSYNC_SLACK_NS - System.nanoTime()
                    lock.withLock {
                        if (framePosted) {
                            frameSequence++
                            condition.signalAll()
                        }
                        val surface = targetHolder.surface
                        val surfaceValid = activeHolder === targetHolder && surface?.isValid == true
                        var goingIdle = false
                        if (!framePosted) {
                            if (!needsInitialFrame || shouldExit || activeHolder == null || surface?.isValid != true) {
                                if (activeHolder === targetHolder) {
                                    rendererIdle = true
                                }
                                goingIdle = true
                            }
                        } else if (!isVisible) {
                            // Drawn initial frame while hidden; sleep cleanly until visible
                            if (activeHolder === targetHolder) {
                                rendererIdle = true
                            }
                            goingIdle = true
                        } else if (!keepAnimating && !surfaceUpdated && !renderRequested && !needsInitialFrame) {
                            if (activeHolder === targetHolder) {
                                rendererIdle = true
                            }
                            goingIdle = true
                        }

                        // Tell the compositor which rate we animate at (0 = no preference while idle)
                        val wantedFrameRate = if (goingIdle || !keepAnimating) {
                            0f
                        } else {
                            RenderPolicy.frameRateHint(frameIntervalMs)
                        }
                        if (!shouldExit && surfaceValid && (surface !== hintedSurface || wantedFrameRate != hintedFrameRate)) {
                            hintedSurface = surface
                            hintedFrameRate = wantedFrameRate
                            applyFrameRateHint(surface, wantedFrameRate)
                        }

                        if (!framePosted) {
                            if (!goingIdle && needsInitialFrame && !shouldExit && activeHolder != null && surface?.isValid == true) {
                                condition.await(32L, TimeUnit.MILLISECONDS)
                            }
                        } else if (!goingIdle && !shouldExit) {
                            if (sleepNs > 0L) {
                                condition.await(sleepNs, TimeUnit.NANOSECONDS)
                            }
                            paceToVsync = keepAnimating
                        }
                    }
                }
            } catch (_: InterruptedException) {
                currentThread().interrupt()
            }
        }

        private fun applyFrameRateHint(surface: Surface?, frameRate: Float) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || surface == null) return
            runCatching {
                if (surface.isValid) {
                    surface.setFrameRate(frameRate, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
                }
            }
        }

        private fun lockCanvasCompat(holder: SurfaceHolder): Canvas? {
            if (holder.surface?.isValid != true) return null
            return runCatching { holder.lockHardwareCanvas() }.getOrNull()
        }
    }
}
