package com.savsir.skylayer.segmentation

import android.graphics.Bitmap
import android.graphics.Color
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
                val totalPixels = width * height
                maskBuffer.rewind()
                val rawConfidences = FloatArray(totalPixels)
                maskBuffer.get(rawConfidences)

                var foregroundCount = 0
                val pixels = IntArray(totalPixels)
                for (i in 0 until totalPixels) {
                    val alpha = smoothstep(0.32f, 0.72f, rawConfidences[i])
                    if (alpha > 0.5f) {
                        foregroundCount++
                    }
                    val byteAlpha = (alpha * 255f).roundToInt().coerceIn(0, 255)
                    pixels[i] = Color.argb(byteAlpha, byteAlpha, byteAlpha, byteAlpha)
                }

                val coverage = foregroundCount.toFloat() / totalPixels.toFloat()
                if (coverage < 0.02f || coverage > 0.94f) {
                    return@withContext SegmentationOutcome(hasSubject = false, maskBitmap = null)
                }

                val maskBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
                    setPixels(pixels, 0, width, 0, 0, width, height)
                }
                SegmentationOutcome(hasSubject = true, maskBitmap = maskBitmap)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                SegmentationOutcome(hasSubject = false, maskBitmap = null)
            } finally {
                runCatching { segmenter?.close() }
            }
        }

    private fun smoothstep(edge0: Float, edge1: Float, value: Float): Float {
        val t = ((value - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
