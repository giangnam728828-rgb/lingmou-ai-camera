package com.lingmou.aicamera.media

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoSaverTest {
    private class FakeGateway : MediaStoreGateway {
        var insertResult: String? = "content://media/external/images/media/1"
        var openResult: OutputStream? = ByteArrayOutputStream()
        var updateResult: Int = 1
        var updateException: Throwable? = null
        var deleteResult: Int = 1
        var deleteException: Throwable? = null

        var insertCalls = 0
        var openCalls = 0
        var updateCalls = 0
        var deleteCalls = 0
        var insertedName: String? = null
        var insertedMime: String? = null
        var insertedPath: String? = null
        var updatedPendingValue: Boolean? = null
        var lastUri: String? = null
        val written = ByteArrayOutputStream()

        override fun insert(displayName: String, mimeType: String, relativePath: String): String? {
            insertCalls++
            insertedName = displayName
            insertedMime = mimeType
            insertedPath = relativePath
            return insertResult
        }

        override fun openOutputStream(uri: String): OutputStream? {
            openCalls++
            lastUri = uri
            val stream = openResult ?: return null
            if (stream is ByteArrayOutputStream) {
                return object : OutputStream() {
                    override fun write(b: Int) {
                        written.write(b)
                    }

                    override fun write(b: ByteArray, off: Int, len: Int) {
                        written.write(b, off, len)
                    }

                    override fun flush() = Unit

                    override fun close() = Unit
                }
            }
            return stream
        }

        override fun updatePending(uri: String, pending: Boolean): Int {
            updateCalls++
            lastUri = uri
            updatedPendingValue = pending
            updateException?.let { throw it }
            return updateResult
        }

        override fun delete(uri: String): Int {
            deleteCalls++
            lastUri = uri
            deleteException?.let { throw it }
            return deleteResult
        }
    }

    private val payload = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3, 0xFF.toByte(), 0xD9.toByte())

    @Test
    fun successfulInsertWriteAndPublishReturnsSavedPhoto() {
        val gateway = FakeGateway()
        val saver = PhotoSaver(gateway)
        val saved = saver.saveToGallery(payload)

        assertEquals("content://media/external/images/media/1", saved.uri)
        assertTrue(saved.displayName.startsWith("IMG_LINGMOU_"))
        assertTrue(saved.displayName.endsWith(".jpg"))
        assertEquals(payload.size.toLong(), saved.bytes)
        assertArrayEquals(payload, gateway.written.toByteArray())
        assertEquals(1, gateway.insertCalls)
        assertEquals("image/jpeg", gateway.insertedMime)
        assertEquals("DCIM/Lingmou", gateway.insertedPath)
        assertEquals(1, gateway.openCalls)
        assertEquals(1, gateway.updateCalls)
        assertEquals(false, gateway.updatedPendingValue)
        assertEquals("publish must only clear IS_PENDING once", 0, gateway.deleteCalls)
    }

    @Test
    fun consecutiveSavesUseDifferentNames() {
        val gateway = FakeGateway()
        val saver = PhotoSaver(gateway)
        val first = saver.saveToGallery(payload)
        val second = saver.saveToGallery(payload)
        assertTrue(first.displayName != second.displayName)
    }

    @Test
    fun insertFailureDoesNotWriteOrPublish() {
        val gateway = FakeGateway().apply { insertResult = null }
        val saver = PhotoSaver(gateway)
        var thrown: IOException? = null
        try {
            saver.saveToGallery(payload)
        } catch (e: IOException) {
            thrown = e
        }
        assertTrue(thrown?.message?.contains("insert returned null") == true)
        assertEquals(1, gateway.insertCalls)
        assertEquals(0, gateway.openCalls)
        assertEquals(0, gateway.updateCalls)
        assertEquals(0, gateway.deleteCalls)
    }

    @Test
    fun outputStreamOpenFailureDeletesPendingRecord() {
        val gateway = FakeGateway().apply { openResult = null }
        val saver = PhotoSaver(gateway)
        var thrown: IOException? = null
        try {
            saver.saveToGallery(payload)
        } catch (e: IOException) {
            thrown = e
        }
        assertTrue(thrown?.message?.contains("Cannot open MediaStore output") == true)
        assertEquals(1, gateway.deleteCalls)
        assertEquals(0, gateway.updateCalls)
    }

    @Test
    fun writeFailureDeletesPendingRecordAndPreservesError() {
        val gateway = FakeGateway().apply {
            openResult = object : OutputStream() {
                override fun write(b: Int) {
                    throw IOException("disk full")
                }
            }
        }
        val saver = PhotoSaver(gateway)
        var thrown: IOException? = null
        try {
            saver.saveToGallery(payload)
        } catch (e: IOException) {
            thrown = e
        }
        assertEquals("disk full", thrown?.message)
        assertEquals(0, gateway.updateCalls)
        assertEquals(1, gateway.deleteCalls)
    }

    @Test
    fun publishUpdateReturningZeroIsTreatedAsFailureAndCleansUp() {
        val gateway = FakeGateway().apply { updateResult = 0 }
        val saver = PhotoSaver(gateway)
        var thrown: IOException? = null
        try {
            saver.saveToGallery(payload)
        } catch (e: IOException) {
            thrown = e
        }
        assertTrue("publish failure must be reported", thrown?.message?.contains("publish failed") == true)
        assertTrue(thrown?.message?.contains("returned 0") == true)
        assertEquals(1, gateway.updateCalls)
        assertEquals(1, gateway.deleteCalls)
    }

    @Test
    fun publishUpdateThrowingIsPropagatedAndCleansUp() {
        val gateway = FakeGateway().apply { updateException = IOException("update failed") }
        val saver = PhotoSaver(gateway)
        var thrown: IOException? = null
        try {
            saver.saveToGallery(payload)
        } catch (e: IOException) {
            thrown = e
        }
        assertEquals("update failed", thrown?.message)
        assertEquals(1, gateway.updateCalls)
        assertEquals(1, gateway.deleteCalls)
    }

    @Test
    fun cleanupFailureIsRecordedWithoutHidingOriginalPublishFailure() {
        val gateway = FakeGateway().apply {
            updateResult = 0
            deleteException = IllegalStateException("cleanup failed")
        }
        val saver = PhotoSaver(gateway)
        var thrown: IOException? = null
        try {
            saver.saveToGallery(payload)
        } catch (e: IOException) {
            thrown = e
        }
        assertTrue(thrown?.message?.contains("publish failed") == true)
        assertEquals(1, gateway.deleteCalls)
        assertEquals(1, thrown?.suppressed?.size)
        assertEquals("cleanup failed", thrown?.suppressed?.get(0)?.message)
    }

    @Test
    fun cleanupFailureIsRecordedWhenUpdateThrowsOriginalException() {
        val original = IOException("update exploded")
        val gateway = FakeGateway().apply {
            updateException = original
            deleteException = IllegalStateException("delete exploded")
        }
        val saver = PhotoSaver(gateway)
        var thrown: IOException? = null
        try {
            saver.saveToGallery(payload)
        } catch (e: IOException) {
            thrown = e
        }
        assertTrue(thrown === original)
        assertEquals("update exploded", thrown?.message)
        assertEquals("delete exploded", thrown?.suppressed?.get(0)?.message)
    }

    @Test
    fun nonIoPublishExceptionBecomesIoExceptionWithCauseAndSuppressedCleanup() {
        val root = IllegalStateException("resolver state")
        val gateway = FakeGateway().apply {
            updateException = root
            deleteException = IllegalStateException("cleanup failed")
        }
        val saver = PhotoSaver(gateway)
        var thrown: IOException? = null
        try {
            saver.saveToGallery(payload)
        } catch (e: IOException) {
            thrown = e
        }
        assertTrue(thrown != null)
        assertTrue(thrown?.cause === root)
        assertEquals(1, thrown?.cause?.suppressed?.size)
        assertEquals("cleanup failed", thrown?.cause?.suppressed?.get(0)?.message)
    }
}
