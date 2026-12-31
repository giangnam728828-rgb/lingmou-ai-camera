package com.lingmou.aicamera.media

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

data class SavedPhoto(
    val uri: String,
    val displayName: String,
    val bytes: Long,
)

/**
 * Saves JPEG bytes to the system gallery under DCIM/Lingmou using MediaStore pending-write on
 * API 30+, requiring no storage permission.
 */
class PhotoSaver(private val context: Context) {
    private fun uniqueName(timestampMs: Long = System.currentTimeMillis()): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date(timestampMs))
        val seq = sequence.incrementAndGet()
        return "IMG_LINGMOU_${stamp}_${seq}.jpg"
    }

    fun saveToGallery(bytes: ByteArray): SavedPhoto {
        if (bytes.isEmpty()) throw IOException("Empty JPEG data")
        val resolver = context.contentResolver
        val name = uniqueName()
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_DCIM}/Lingmou")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("MediaStore insert returned null")
        try {
            val stream = resolver.openOutputStream(uri) ?: throw IOException("Cannot open MediaStore output")
            stream.use { out ->
                out.write(bytes)
                out.flush()
            }
            val publish = ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING, 0)
            }
            resolver.update(uri, publish, null, null)
            return SavedPhoto(uri = uri.toString(), displayName = name, bytes = bytes.size.toLong())
        } catch (t: Throwable) {
            try {
                resolver.delete(uri, null, null)
            } catch (_: Throwable) {
            }
            throw if (t is IOException) t else IOException(t.message, t)
        }
    }

    /** Diagnostic-only save into app-private storage (used by physical route probing). */
    fun saveDebugJpeg(bytes: ByteArray, fileName: String): File {
        val dir = File(context.filesDir, "physical-route").apply { mkdirs() }
        val file = File(dir, fileName)
        file.writeBytes(bytes)
        return file
    }

    companion object {
        private val sequence = AtomicInteger(0)
    }
}
