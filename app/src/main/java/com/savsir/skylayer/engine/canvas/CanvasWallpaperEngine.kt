package com.savsir.skylayer.engine.canvas

import android.graphics.Canvas
import android.view.SurfaceHolder
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Lightweight render-thread engine that drives [CssWeatherOverlayRenderer] onto a
 * [SurfaceHolder] using hardware-accelerated Canvas locking (`lockHardwareCanvas`).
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

    /** 0 = normal, 1 = moderate (reduced), 2 = severe (effects paused until the device cools). */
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
        renderer.release()
    }

    private inner class RenderThread : Thread("SkyLayerCanvasThread") {
        override fun run() {
            try {
                var nextFrameDeadlineNs = System.nanoTime()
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
                            nextFrameDeadlineNs = System.nanoTime()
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
                            isDrawing = true
                        }
                    }

                    if (exitRequested) break
                    val targetHolder = holder ?: continue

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
                        } else if (forceSingleFrame) {
                            lock.withLock { needsInitialFrame = true }
                        }
                    } finally {
                        lock.withLock {
                            isDrawing = false
                            condition.signalAll()
                        }
                    }

                    val targetFrameNs = renderer.recommendedFrameIntervalMs(lowPower) * 1_000_000L
                    val nowNs = System.nanoTime()
                    nextFrameDeadlineNs = (nextFrameDeadlineNs + targetFrameNs).coerceAtLeast(nowNs + 2_000_000L)
                    val sleepNs = (nextFrameDeadlineNs - nowNs).coerceAtLeast(2_000_000L)
                    lock.withLock {
                        if (framePosted) {
                            frameSequence++
                            condition.signalAll()
                        }
                        if (!isVisible) {
                            // Drawn initial frame while hidden; sleep cleanly until visible
                            rendererIdle = true
                        } else if (!keepAnimating && !surfaceUpdated && !renderRequested && !needsInitialFrame) {
                            rendererIdle = true
                        } else if (!shouldExit && isVisible) {
                            condition.await(sleepNs, TimeUnit.NANOSECONDS)
                        }
                    }
                }
            } catch (_: InterruptedException) {
                currentThread().interrupt()
            }
        }

        private fun lockCanvasCompat(holder: SurfaceHolder): Canvas? {
            if (!holder.surface.isValid) return null
            return runCatching { holder.lockHardwareCanvas() }.getOrNull()
                ?: runCatching { holder.lockCanvas() }.getOrNull()
        }
    }
}
