package com.savsir.skylayer.segmentation

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.nio.FloatBuffer
import kotlin.math.roundToInt

data class SegmentationOutcome(
    val hasSubject: Boolean,
    val maskBitmap: Bitmap?
)

class SubjectSegmenter {

    suspend fun extractSubjectMask(sourceBitmap: Bitmap): SegmentationOutcome =
        withContext(Dispatchers.Default) {
            var segmenter: com.google.mlkit.vision.segmentation.subject.SubjectSegmenter? = null
            try {
                val options = SubjectSegmenterOptions.Builder()
                    .enableForegroundConfidenceMask()
                    .build()
                val client = SubjectSegmentation.getClient(options)
                segmenter = client
                val inputImage = InputImage.fromBitmap(sourceBitmap, 0)
                val result = client.process(inputImage).await()
                val maskBuffer: FloatBuffer = result.foregroundConfidenceMask
                    ?: return@withContext SegmentationOutcome(hasSubject = false, maskBitmap = null)

                val width = sourceBitmap.width
                val height = sourceBitmap.height
                if (width <= 0 || height <= 0) {
                    return@withContext SegmentationOutcome(hasSubject = false, maskBitmap = null)
                }
                val totalPixelsLong = width.toLong() * height.toLong()
                if (totalPixelsLong > Int.MAX_VALUE) {
                    return@withContext SegmentationOutcome(hasSubject = false, maskBitmap = null)
                }
                val totalPixels = totalPixelsLong.toInt()
                maskBuffer.rewind()
                if (maskBuffer.remaining() < totalPixels) {
                    Log.w(TAG, "mask buffer too small: remaining=${maskBuffer.remaining()} total=$totalPixels")
                    return@withContext SegmentationOutcome(hasSubject = false, maskBitmap = null)
                }

                var foregroundCount = 0
                for (i in 0 until totalPixels) {
                    val alpha = smoothstep(0.32f, 0.72f, maskBuffer.get())
                    if (alpha > 0.5f) {
                        foregroundCount++
                    }
                }

                val coverage = foregroundCount.toFloat() / totalPixels.toFloat()
                if (coverage < 0.02f || coverage > 0.94f) {
                    return@withContext SegmentationOutcome(hasSubject = false, maskBitmap = null)
                }

                maskBuffer.rewind()
                val rowPixels = IntArray(width)
                val maskBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                try {
                    for (y in 0 until height) {
                        for (x in 0 until width) {
                            val alpha = smoothstep(0.32f, 0.72f, maskBuffer.get())
                            val byteAlpha = (alpha * 255f).roundToInt().coerceIn(0, 255)
                            rowPixels[x] = Color.argb(byteAlpha, byteAlpha, byteAlpha, byteAlpha)
                        }
                        maskBitmap.setPixels(rowPixels, 0, width, 0, y, width, 1)
                    }
                } catch (t: Throwable) {
                    maskBitmap.recycle()
                    throw t
                }
                SegmentationOutcome(hasSubject = true, maskBitmap = maskBitmap)
            } catch (e: CancellationException) {
                throw e
            } catch (e: OutOfMemoryError) {
                Log.w(TAG, "out of memory while extracting subject mask", e)
                SegmentationOutcome(hasSubject = false, maskBitmap = null)
            } catch (e: Exception) {
                Log.w(TAG, "could not extract subject mask", e)
                SegmentationOutcome(hasSubject = false, maskBitmap = null)
            } finally {
                runCatching { segmenter?.close() }
            }
        }

    private fun smoothstep(edge0: Float, edge1: Float, value: Float): Float {
        val t = ((value - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private companion object {
        const val TAG = "SubjectSegmenter"
    }
}
