package com.savsir.skylayer.data.local

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.palette.graphics.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

data class StoredWallpaperResult(
    val wallpaperPath: String,
    val bitmap: Bitmap,
    val seedColorInt: Int?
)

class WallpaperStorage(private val context: Context) {

    private val wallpaperDir: File
        get() = File(context.filesDir, "wallpapers").apply { mkdirs() }

    val wallpaperFile: File
        get() = File(wallpaperDir, "active_wallpaper.jpg")

    val maskFile: File
        get() = File(wallpaperDir, "subject_mask.png")

    suspend fun importWallpaperFromUri(uri: Uri, maxDimensionPx: Int = 2560): StoredWallpaperResult =
        withContext(Dispatchers.IO) {
            val decoded = decodeDownsampledBitmap(uri, maxDimensionPx)
            val destFile = wallpaperFile
            FileOutputStream(destFile).use { out ->
                decoded.compress(Bitmap.CompressFormat.JPEG, 93, out)
            }
            val palette = Palette.from(decoded).generate()
            val seedColor = palette.vibrantSwatch?.rgb
                ?: palette.lightVibrantSwatch?.rgb
                ?: palette.dominantSwatch?.rgb

            StoredWallpaperResult(
                wallpaperPath = destFile.absolutePath,
                bitmap = decoded,
                seedColorInt = seedColor
            )
        }

    suspend fun saveSubjectMask(maskBitmap: Bitmap): String = withContext(Dispatchers.IO) {
        val destFile = maskFile
        FileOutputStream(destFile).use { out ->
            maskBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        destFile.absolutePath
    }

    suspend fun clearSubjectMask() = withContext(Dispatchers.IO) {
        if (maskFile.exists()) {
            maskFile.delete()
        }
    }

    fun loadBitmap(path: String?): Bitmap? {
        if (path.isNullOrBlank()) return null
        val file = File(path)
        if (!file.exists()) return null
        return BitmapFactory.decodeFile(file.absolutePath)
    }

    private fun decodeDownsampledBitmap(uri: Uri, maxDimensionPx: Int): Bitmap {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val width = info.size.width
                val height = info.size.height
                val largest = max(width, height)
                if (largest > maxDimensionPx) {
                    val scale = maxDimensionPx.toFloat() / largest.toFloat()
                    decoder.setTargetSize(
                        (width * scale).roundToInt().coerceAtLeast(1),
                        (height * scale).roundToInt().coerceAtLeast(1)
                    )
                }
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = false
            }
        }

        val boundsOptions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOptions)
        }
        val largest = max(boundsOptions.outWidth, boundsOptions.outHeight).coerceAtLeast(1)
        var sampleSize = 1
        while (largest / sampleSize > maxDimensionPx * 2) {
            sampleSize *= 2
        }
        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOptions)
        } ?: error("Failed to decode wallpaper image")

        val rawLargest = max(raw.width, raw.height)
        if (rawLargest <= maxDimensionPx) return raw
        val scale = maxDimensionPx.toFloat() / rawLargest.toFloat()
        val scaled = Bitmap.createScaledBitmap(
            raw,
            (raw.width * scale).roundToInt().coerceAtLeast(1),
            (raw.height * scale).roundToInt().coerceAtLeast(1),
            true
        )
        if (scaled !== raw) raw.recycle()
        return scaled
    }
}
