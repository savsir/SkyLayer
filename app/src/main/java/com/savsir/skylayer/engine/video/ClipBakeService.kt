package com.savsir.skylayer.engine.video

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.RemoteException
import android.util.Log
import com.savsir.skylayer.data.local.WallpaperStorage
import com.savsir.skylayer.domain.model.SkyLayerSnapshot
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Runs [EffectClipBaker] in its own process (`:bake`, see the manifest).
 *
 * The baker draws with a hardware canvas, which runs on HWUI's RenderThread, and a process has only
 * one RenderThread, shared by all its windows. In the wallpaper process a stalled or dying encoder
 * therefore froze the wallpaper and MainActivity (ANR), timed out the finalizer of a renderer and
 * once aborted the whole process. Here it can only take down this process; [RemoteClipBaker] sees
 * that as a failed bake.
 */
class ClipBakeService : Service() {

    private val worker = HandlerThread("SkyLayerClipBaker").apply { start() }
    private val messenger = Messenger(BakeHandler(worker.looper))

    @Volatile
    private var baking = false

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    override fun onDestroy() {
        // The client gave up (timeout) while a bake still runs, possibly stuck in the encoder:
        // end the process instead of leaving a hardware encoder and large bitmaps held
        if (baking) Process.killProcess(Process.myPid())
        worker.quitSafely()
        super.onDestroy()
    }

    private inner class BakeHandler(looper: Looper) : Handler(looper) {
        override fun handleMessage(msg: Message) {
            if (msg.what != MSG_BAKE) return
            val replyTo = msg.replyTo ?: return
            val data = msg.data
            val reply = Message.obtain(null, MSG_RESULT)
            baking = true
            reply.data = try {
                val snapshot = json.decodeFromString(
                    SkyLayerSnapshot.serializer(),
                    requireNotNull(data.getString(KEY_SNAPSHOT)) { "no snapshot" }
                )
                val nowMillis = if (data.containsKey(KEY_NOW_MILLIS)) {
                    data.getLong(KEY_NOW_MILLIS)
                } else {
                    System.currentTimeMillis()
                }
                val result = EffectClipBaker(applicationContext, WallpaperStorage(applicationContext)).bake(
                    snapshot = snapshot,
                    width = data.getInt(KEY_WIDTH),
                    height = data.getInt(KEY_HEIGHT),
                    outFile = File(requireNotNull(data.getString(KEY_OUT_PATH)) { "no output path" }),
                    frozenNowMillis = nowMillis
                )
                Bundle().apply {
                    putInt(KEY_STATUS, STATUS_OK)
                    putString(KEY_MIME, result.mime)
                    putInt(KEY_WIDTH, result.width)
                    putInt(KEY_HEIGHT, result.height)
                    putInt(KEY_ENCODED_FRAMES, result.encodedFrames)
                    putLong(KEY_BAKE_MS, result.bakeMs)
                }
            } catch (e: EncoderStalledException) {
                Bundle().apply {
                    putInt(KEY_STATUS, STATUS_STALLED)
                    putString(KEY_ERROR, e.message)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "clip bake failed", t)
                Bundle().apply {
                    putInt(KEY_STATUS, STATUS_FAILED)
                    putString(KEY_ERROR, t.toString())
                }
            } finally {
                baking = false
            }
            try {
                replyTo.send(reply)
            } catch (_: RemoteException) {
                // The client is gone; nothing to report to
            }
        }
    }

    internal companion object {
        const val TAG = "SkyLayerVideo"
        const val MSG_BAKE = 1
        const val MSG_RESULT = 2
        const val KEY_SNAPSHOT = "snapshot"
        const val KEY_WIDTH = "width"
        const val KEY_HEIGHT = "height"
        const val KEY_OUT_PATH = "out_path"
        const val KEY_NOW_MILLIS = "now_millis"
        const val KEY_STATUS = "status"
        const val KEY_MIME = "mime"
        const val KEY_ENCODED_FRAMES = "encoded_frames"
        const val KEY_BAKE_MS = "bake_ms"
        const val KEY_ERROR = "error"
        const val STATUS_OK = 0
        const val STATUS_STALLED = 1
        const val STATUS_FAILED = 2

        val json = Json { ignoreUnknownKeys = true }
    }
}

/** Client side of [ClipBakeService]: one blocking bake per call. Never call it on the main thread. */
internal object RemoteClipBaker {

    sealed interface Outcome {
        data class Baked(val mime: String, val width: Int, val height: Int, val encodedFrames: Int, val bakeMs: Long) :
            Outcome
        /** The encoder stalled (device busy); worth retrying later. */
        data class Stalled(val reason: String) : Outcome
        data class Failed(val reason: String) : Outcome
    }

    /** Long enough for the asset bake (up to 20 s) plus a 15 s cycle produced in real time. */
    private const val BAKE_TIMEOUT_MS = 90_000L

    private val replyThread by lazy {
        HandlerThread("SkyLayerBakeReply").apply {
            isDaemon = true
            start()
        }
    }

    fun bake(
        context: Context,
        snapshot: SkyLayerSnapshot,
        width: Int,
        height: Int,
        outFile: File,
        nowMillis: Long = System.currentTimeMillis()
    ): Outcome {
        val app = context.applicationContext
        val outcome = AtomicReference<Outcome?>(null)
        val done = CountDownLatch(1)
        fun finish(result: Outcome) {
            if (outcome.compareAndSet(null, result)) done.countDown()
        }

        val replyHandler = object : Handler(replyThread.looper) {
            override fun handleMessage(msg: Message) {
                if (msg.what != ClipBakeService.MSG_RESULT) return
                val data = msg.data
                finish(
                    when (data.getInt(ClipBakeService.KEY_STATUS, ClipBakeService.STATUS_FAILED)) {
                        ClipBakeService.STATUS_OK -> Outcome.Baked(
                            mime = data.getString(ClipBakeService.KEY_MIME).orEmpty(),
                            width = data.getInt(ClipBakeService.KEY_WIDTH),
                            height = data.getInt(ClipBakeService.KEY_HEIGHT),
                            encodedFrames = data.getInt(ClipBakeService.KEY_ENCODED_FRAMES),
                            bakeMs = data.getLong(ClipBakeService.KEY_BAKE_MS)
                        )
                        ClipBakeService.STATUS_STALLED ->
                            Outcome.Stalled(data.getString(ClipBakeService.KEY_ERROR).orEmpty())
                        else -> Outcome.Failed(data.getString(ClipBakeService.KEY_ERROR).orEmpty())
                    }
                )
            }
        }

        val request = Message.obtain(null, ClipBakeService.MSG_BAKE).apply {
            replyTo = Messenger(replyHandler)
            data = Bundle().apply {
                putString(ClipBakeService.KEY_SNAPSHOT, ClipBakeService.json.encodeToString(SkyLayerSnapshot.serializer(), snapshot))
                putInt(ClipBakeService.KEY_WIDTH, width)
                putInt(ClipBakeService.KEY_HEIGHT, height)
                putString(ClipBakeService.KEY_OUT_PATH, outFile.absolutePath)
                putLong(ClipBakeService.KEY_NOW_MILLIS, nowMillis)
            }
        }

        val deathRecipient = IBinder.DeathRecipient { finish(Outcome.Failed("bake process died")) }
        val boundBinder = AtomicReference<IBinder?>(null)
        val sent = AtomicBoolean(false)
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder) {
                boundBinder.set(service)
                try {
                    service.linkToDeath(deathRecipient, 0)
                    if (outcome.get() == null && sent.compareAndSet(false, true)) {
                        Messenger(service).send(request)
                    }
                } catch (e: RemoteException) {
                    finish(Outcome.Failed("bake process unreachable: $e"))
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                finish(Outcome.Failed("bake process disconnected"))
            }

            override fun onBindingDied(name: ComponentName?) {
                finish(Outcome.Failed("bake process binding died"))
            }

            override fun onNullBinding(name: ComponentName?) {
                finish(Outcome.Failed("bake service returned no binder"))
            }
        }

        val bound = runCatching {
            app.bindService(Intent(app, ClipBakeService::class.java), connection, Context.BIND_AUTO_CREATE)
        }.getOrDefault(false)
        if (!bound) {
            runCatching { app.unbindService(connection) }
            return Outcome.Failed("could not bind the bake service")
        }
        try {
            if (!done.await(BAKE_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                finish(Outcome.Stalled("bake timed out after $BAKE_TIMEOUT_MS ms"))
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            finish(Outcome.Failed("interrupted"))
        } finally {
            runCatching { boundBinder.get()?.unlinkToDeath(deathRecipient, 0) }
            // Unbinding destroys the service; one still baking (timeout) then ends its process
            runCatching { app.unbindService(connection) }
        }
        return outcome.get() ?: Outcome.Failed("no result")
    }
}
