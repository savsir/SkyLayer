package com.savsir.skylayer.data.local

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import androidx.palette.graphics.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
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

    /*
     * Every import gets new file names, written via a temp file and a rename. The files in use
     * (whose paths are in the preferences) are therefore never touched by a later import; an import
     * that fails half way only leaves unreferenced files, which [deleteUnusedFiles] removes.
     */

    suspend fun importWallpaperFromUri(uri: Uri, maxDimensionPx: Int = 2560): StoredWallpaperResult =
        withContext(Dispatchers.IO) {
            val decoded = decodeDownsampledBitmap(uri, maxDimensionPx)
            val destFile = newFile(prefix = "wallpaper_", suffix = ".jpg")
            try {
                writeAtomically(destFile) { out ->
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
            } catch (t: Throwable) {
                decoded.recycle()
                throw t
            }
        }

    suspend fun saveSubjectMask(maskBitmap: Bitmap): String = withContext(Dispatchers.IO) {
        val destFile = newFile(prefix = "mask_", suffix = ".png")
        writeAtomically(destFile) { out ->
            maskBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        destFile.absolutePath
    }

    /**
     * Deletes every stored wallpaper and mask except [keepPaths]. Call it only once the
     * preferences point at the files to keep. Temp files of a write still under way are left alone.
     */
    suspend fun deleteUnusedFiles(keepPaths: Set<String?>) = withContext(Dispatchers.IO) {
        wallpaperDir.listFiles()
            ?.filter { it.isFile && !it.name.endsWith(TMP_SUFFIX) && it.absolutePath !in keepPaths }
            ?.forEach { it.delete() }
    }

    private fun newFile(prefix: String, suffix: String): File =
        File(wallpaperDir, "$prefix${System.currentTimeMillis()}_${UUID.randomUUID()}$suffix")

    private fun writeAtomically(dest: File, write: (FileOutputStream) -> Boolean) {
        val tmp = File(dest.parentFile, dest.name + TMP_SUFFIX)
        try {
            FileOutputStream(tmp).use { out ->
                check(write(out)) { "Could not encode ${dest.name}" }
                out.fd.sync()
            }
            check(tmp.renameTo(dest)) { "Could not move ${dest.name} into place" }
        } finally {
            tmp.delete()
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

        val orientation = context.contentResolver.openInputStream(uri)?.use { stream ->
            runCatching {
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        } ?: ExifInterface.ORIENTATION_NORMAL

        val boundsOptions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOptions)
        }
        val largest = max(boundsOptions.outWidth, boundsOptions.outHeight).coerceAtLeast(1)
        var sampleSize = 1
        while (largest / (sampleSize * 2) >= maxDimensionPx) {
            sampleSize *= 2
        }
        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOptions)
        } ?: error("Failed to decode wallpaper image")

        val oriented = applyExifOrientation(raw, orientation)
        val orientedLargest = max(oriented.width, oriented.height)
        if (orientedLargest <= maxDimensionPx) return oriented
        val scale = maxDimensionPx.toFloat() / orientedLargest.toFloat()
        val scaled = Bitmap.createScaledBitmap(
            oriented,
            (oriented.width * scale).roundToInt().coerceAtLeast(1),
            (oriented.height * scale).roundToInt().coerceAtLeast(1),
            true
        )
        if (scaled !== oriented) oriented.recycle()
        return scaled
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        val transformed = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (transformed !== bitmap) bitmap.recycle()
        return transformed
    }

    private companion object {
        const val TMP_SUFFIX = ".tmp"
    }
}
