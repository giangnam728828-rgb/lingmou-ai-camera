package com.lingmou.aicamera.media

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

data class SavedPhoto(
    val uri: String,
    val displayName: String,
    val bytes: Long,
)

/** Storage operations needed by [PhotoSaver]; injectable so publication logic is JVM-testable. */
interface MediaStoreGateway {
    fun insert(displayName: String, mimeType: String, relativePath: String): String?
    fun openOutputStream(uri: String): OutputStream?
    fun updatePending(uri: String, pending: Boolean): Int
    fun delete(uri: String): Int
}

class ContentResolverMediaStoreGateway(private val resolver: ContentResolver) : MediaStoreGateway {
    override fun insert(displayName: String, mimeType: String, relativePath: String): String? {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, mimeType)
            put(MediaStore.Images.Media.RELATIVE_PATH, relativePath)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        return resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)?.toString()
    }

    override fun openOutputStream(uri: String): OutputStream? =
        resolver.openOutputStream(Uri.parse(uri))

    override fun updatePending(uri: String, pending: Boolean): Int {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.IS_PENDING, if (pending) 1 else 0)
        }
        return resolver.update(Uri.parse(uri), values, null, null)
    }

    override fun delete(uri: String): Int = resolver.delete(Uri.parse(uri), null, null)
}

/**
 * Saves JPEG bytes to the system gallery under DCIM/Lingmou using MediaStore pending-write on
 * API 30+. A photo is reported as saved ONLY after the pending flag was cleared successfully
 * (ContentResolver.update returned > 0). Any failure deletes the pending record when possible and
 * rethrows the original failure (cleanup exceptions are attached as suppressed).
 */
class PhotoSaver(
    private val gateway: MediaStoreGateway,
    private val debugDir: File? = null,
) {
    constructor(context: Context) : this(
        gateway = ContentResolverMediaStoreGateway(context.applicationContext.contentResolver),
        debugDir = File(context.applicationContext.filesDir, "physical-route"),
    )

    fun saveToGallery(bytes: ByteArray): SavedPhoto {
        if (bytes.isEmpty()) throw IOException("Empty JPEG data")
        val name = uniqueName()
        val uri = gateway.insert(name, MIME_TYPE, RELATIVE_PATH)
            ?: throw IOException("MediaStore insert returned null")
        try {
            val stream = gateway.openOutputStream(uri)
                ?: throw IOException("Cannot open MediaStore output for $name")
            stream.use { out ->
                out.write(bytes)
                out.flush()
            }
            val updated = gateway.updatePending(uri, false)
            if (updated <= 0) {
                throw IOException("MediaStore publish failed: update returned $updated for $name")
            }
            return SavedPhoto(uri = uri, displayName = name, bytes = bytes.size.toLong())
        } catch (t: Throwable) {
            // Cleanup the pending record; never hide the original failure if cleanup also fails.
            try {
                gateway.delete(uri)
            } catch (cleanup: Throwable) {
                t.addSuppressed(cleanup)
            }
            if (t is IOException) throw t
            throw IOException("MediaStore save failed: ${t.javaClass.simpleName}: ${t.message}", t)
        }
    }

    /** Diagnostic-only save into app-private storage (used by physical route probing). */
    fun saveDebugJpeg(bytes: ByteArray, fileName: String): File {
        val dir = debugDir ?: throw IOException("Debug storage is not configured")
        if (!dir.exists() && !dir.mkdirs()) {
            throw IOException("Cannot create debug directory ${dir.absolutePath}")
        }
        val file = File(dir, fileName)
        file.writeBytes(bytes)
        return file
    }

    companion object {
        private const val MIME_TYPE = "image/jpeg"
        private const val RELATIVE_PATH = "DCIM/Lingmou" // Environment.DIRECTORY_DCIM + "/Lingmou"
        private val sequence = AtomicInteger(0)

        private fun uniqueName(timestampMs: Long = System.currentTimeMillis()): String {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date(timestampMs))
            val seq = sequence.incrementAndGet()
            return "IMG_LINGMOU_${stamp}_${seq}.jpg"
        }
    }
}
