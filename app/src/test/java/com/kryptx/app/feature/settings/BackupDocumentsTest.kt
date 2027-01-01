package com.kryptx.app.feature.settings

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import org.junit.Assert.*
import org.junit.Test

class BackupDocumentsTest {
    @Test
    fun missingStreamAndProviderErrorsNeverReportSuccess() {
        val destinations = listOf<() -> OutputStream?>(
            { null },
            { throw SecurityException() },
            { object : ByteArrayOutputStream() { override fun close() = throw IOException() } },
            { object : ByteArrayOutputStream() { override fun flush() = throw IOException() } },
            { object : OutputStream() { override fun write(b: Int) = throw IOException() } }
        )
        for (open in destinations) {
            val data = "temporary".toByteArray()
            assertFalse(BackupDocument(data).save(open))
            assertTrue(data.all { it == 0.toByte() })
        }
    }

    @Test
    fun writesExactBytesThenClearsPendingData() {
        val output = ByteArrayOutputStream()
        val data = byteArrayOf(1, 2, 3)
        assertTrue(BackupDocument(data).save { output })
        assertArrayEquals(byteArrayOf(1, 2, 3), output.toByteArray())
        assertArrayEquals(ByteArray(3), data)
        val cancelled = byteArrayOf(4, 5)
        BackupDocument(cancelled).discard()
        assertArrayEquals(ByteArray(2), cancelled)
    }

    @Test
    fun readsShortChunksAndRejectsOversizeWithoutTruncation() {
        val bytes = ByteArray(16385) { it.toByte() }
        var closed = false
        val input = object : ByteArrayInputStream(bytes) {
            override fun read(buffer: ByteArray, offset: Int, len: Int) = super.read(buffer, offset, minOf(7, len))
            override fun close() { closed = true }
        }
        assertArrayEquals(bytes, readBackup(input, bytes.size))
        assertTrue(closed)
        assertNull(readBackup(bytes.inputStream(), bytes.size - 1))
        assertNull(readBackup(null))
        assertNull(readBackup(ByteArray(0).inputStream()))
    }
}
