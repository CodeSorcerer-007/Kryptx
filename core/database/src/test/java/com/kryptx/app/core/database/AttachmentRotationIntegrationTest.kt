package com.kryptx.app.core.database

import android.content.Context
import com.kryptx.app.core.crypto.CryptoEngine
import com.kryptx.app.core.crypto.SecureMemory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.mockito.Mockito
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.file.Files

class AttachmentRotationIntegrationTest {

    @Test
    fun testReEncryptAttachmentsOnDisk_migratesChunkedAttachmentsSeamlessly() = runBlocking {
        val tempDir = Files.createTempDirectory("kryptx_test_attachments").toFile()
        try {
            val attachmentsDir = File(tempDir, "vault_attachments").apply { mkdirs() }
            val mockContext = Mockito.mock(Context::class.java)
            Mockito.`when`(mockContext.filesDir).thenReturn(tempDir)

            val oldKey = CryptoEngine.generateVaultKey()
            val newKey = CryptoEngine.generateVaultKey()

            // Create a test attachment file in the chunked format
            val attachmentFile = File(attachmentsDir, "test_doc.enc")
            val originalPlaintext = "Confidential Passport Document Content 2026".toByteArray(Charsets.UTF_8)
            val magicHeader = 0x4B525950
            val chunkSize = 64 * 1024

            FileOutputStream(attachmentFile).use { fos ->
                val header = ByteBuffer.allocate(8).putInt(magicHeader).putInt(chunkSize).array()
                fos.write(header)

                val aad = ByteBuffer.allocate(4).putInt(0).array()
                val encryptedChunk = CryptoEngine.encrypt(originalPlaintext, oldKey, aad)
                val lenBuf = ByteBuffer.allocate(4).putInt(encryptedChunk.size).array()
                fos.write(lenBuf)
                fos.write(encryptedChunk)
            }

            val helper = KryptxDatabaseHelper(mockContext)
            helper.reEncryptAttachmentsOnDisk(oldKey, newKey)

            // Verify the file was migrated to KRY2 and re-encrypted with newKey + file-bound final-chunk AAD
            val magicHeaderV2 = 0x4B525932
            val nameBytes = attachmentFile.name.toByteArray(Charsets.UTF_8)
            val v2Aad = ByteBuffer.allocate(5 + nameBytes.size)
                .putInt(0)
                .put(1.toByte())
                .put(nameBytes)
                .array()

            FileInputStream(attachmentFile).use { fis ->
                val headerBuf = ByteArray(8)
                assertEquals(8, fis.read(headerBuf))
                assertEquals(magicHeaderV2, ByteBuffer.wrap(headerBuf, 0, 4).int)

                val lenBuf = ByteArray(4)
                assertEquals(4, fis.read(lenBuf))
                val chunkLen = ByteBuffer.wrap(lenBuf).int
                val encryptedChunk = ByteArray(chunkLen)
                assertEquals(chunkLen, fis.read(encryptedChunk))

                val decrypted = CryptoEngine.decrypt(encryptedChunk, newKey, v2Aad)
                assertArrayEquals(originalPlaintext, decrypted)

                // Wrong key must fail
                try {
                    CryptoEngine.decrypt(encryptedChunk, oldKey, v2Aad)
                    fail("Old key must not be able to decrypt the re-encrypted attachment")
                } catch (_: Exception) {}

                // Cross-file swap (different filename in AAD) must fail
                val wrongNameBytes = "other_doc.enc".toByteArray(Charsets.UTF_8)
                val wrongNameAad = ByteBuffer.allocate(5 + wrongNameBytes.size)
                    .putInt(0)
                    .put(1.toByte())
                    .put(wrongNameBytes)
                    .array()
                try {
                    CryptoEngine.decrypt(encryptedChunk, newKey, wrongNameAad)
                    fail("Swapped filename AAD must fail decryption")
                } catch (_: Exception) {}

                // Flipping isFinal EOF flag must fail
                val nonFinalAad = v2Aad.copyOf().also { it[4] = 0.toByte() }
                try {
                    CryptoEngine.decrypt(encryptedChunk, newKey, nonFinalAad)
                    fail("Truncated / non-final EOF flag AAD must fail decryption")
                } catch (_: Exception) {}
            }

            SecureMemory.wipe(oldKey)
            SecureMemory.wipe(newKey)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
