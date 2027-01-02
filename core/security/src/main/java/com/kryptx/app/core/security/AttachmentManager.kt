package com.kryptx.app.core.security

import android.content.Context
import android.net.Uri
import com.kryptx.app.core.crypto.CryptoEngine
import com.kryptx.app.core.crypto.SecureMemory
import com.kryptx.app.core.model.VaultAttachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.UUID

/**
 * Enterprise Secure Attachment Engine supporting both fast small-file encryption
 * and constant-memory O(1) chunked authenticated AES-256-GCM streaming for large documents,
 * certificates, and photos.
 */
class AttachmentManager(
    private val context: Context,
    private val sessionManager: IVaultSessionManager
) : IAttachmentManager {

    companion object {
        const val MAX_ATTACHMENT_SIZE = 50 * 1024 * 1024L // 50MB maximum attachment ceiling
        private const val CHUNK_SIZE = 64 * 1024 // 64 KB per authenticated chunk
        private const val MAGIC_HEADER_V1 = 0x4B525950 // 'KRYP' (legacy read-only compatibility)
        private const val MAGIC_HEADER_V2 = 0x4B525932 // 'KRY2' (binds file ID + final EOF flag)

        private fun buildChunkAadV2(encryptedFileName: String, chunkIndex: Int, isFinal: Boolean): ByteArray {
            val nameBytes = encryptedFileName.toByteArray(Charsets.UTF_8)
            return ByteBuffer.allocate(5 + nameBytes.size)
                .putInt(chunkIndex)
                .put(if (isFinal) 1.toByte() else 0.toByte())
                .put(nameBytes)
                .array()
        }
    }

    private val attachmentsDir: File
        get() = File(context.filesDir, "vault_attachments").apply {
            if (!exists()) mkdirs()
        }

    /**
     * Encrypts and saves an attachment from a given input byte array.
     */
    override suspend fun saveAttachment(
        fileName: String,
        mimeType: String,
        data: ByteArray
    ): VaultAttachment? = withContext(Dispatchers.IO) {
        if (data.size > MAX_ATTACHMENT_SIZE) {
            com.kryptx.app.core.security.SecurityLogger.warn(
                "AttachmentManager",
                "Attachment '$fileName' exceeds 50MB size limit (${data.size} bytes)"
            )
            return@withContext null
        }
        val inputStream = ByteArrayInputStream(data)
        saveAttachmentStream(fileName, mimeType, inputStream)
    }

    /**
     * Reads, encrypts, and saves an attachment from an Android content Uri using streaming.
     */
    override suspend fun saveAttachmentFromUri(
        uri: Uri,
        fileName: String,
        mimeType: String
    ): VaultAttachment? = saveAttachmentFromUri(context, uri, fileName, mimeType)

    /**
     * Reads, encrypts, and saves an attachment from an Android content Uri using streaming,
     * leveraging callerContext (e.g. Activity) to avoid SecurityException on temporary SAF URI grants.
     */
    override suspend fun saveAttachmentFromUri(
        callerContext: Context,
        uri: Uri,
        fileName: String,
        mimeType: String
    ): VaultAttachment? = withContext(Dispatchers.IO) {
        val inputStream = try {
            callerContext.contentResolver.openInputStream(uri)
        } catch (e: Exception) {
            com.kryptx.app.core.security.SecurityLogger.warn(
                "AttachmentManager",
                "callerContext failed to openInputStream for $uri: ${e.message}, falling back to appContext"
            )
            try {
                context.contentResolver.openInputStream(uri)
            } catch (e2: Exception) {
                com.kryptx.app.core.security.SecurityLogger.error(
                    "AttachmentManager",
                    "appContext also failed to openInputStream for $uri: ${e2.message}",
                    e2
                )
                null
            }
        } ?: return@withContext null

        inputStream.use { stream ->
            saveAttachmentStream(fileName, mimeType, stream)
        }
    }

    /**
     * Encrypts an arbitrary-sized input stream in constant O(1) memory using chunked AES-256-GCM.
     */
    override suspend fun saveAttachmentStream(
        fileName: String,
        mimeType: String,
        inputStream: InputStream
    ): VaultAttachment? = withContext(Dispatchers.IO) {
        sessionManager.withVaultKey { activeVek ->
            val id = UUID.randomUUID().toString()
            val encryptedFileName = "$id.enc"
            val targetFile = File(attachmentsDir, encryptedFileName)

            var totalPlainBytes = 0L
            val buffer = ByteArray(CHUNK_SIZE)

            try {
                FileOutputStream(targetFile).use { fos ->
                    // Write V2 Magic Header & Chunk Size
                    val headerBuf = ByteBuffer.allocate(8)
                    headerBuf.putInt(MAGIC_HEADER_V2)
                    headerBuf.putInt(CHUNK_SIZE)
                    fos.write(headerBuf.array())

                    val readChunk = { dest: ByteArray ->
                        var total = 0
                        while (total < dest.size) {
                            val r = inputStream.read(dest, total, dest.size - total)
                            if (r == -1) break
                            total += r
                        }
                        total
                    }

                    var chunkIndex = 0
                    var currentSize = readChunk(buffer)
                    val nextBuffer = ByteArray(CHUNK_SIZE)
                    try {
                        if (currentSize == 0) {
                            // Authenticate empty files with an explicit final zero-length chunk
                            val aad = buildChunkAadV2(encryptedFileName, 0, true)
                            val encryptedChunk = CryptoEngine.encrypt(ByteArray(0), activeVek, aad)
                            fos.write(ByteBuffer.allocate(4).putInt(encryptedChunk.size).array())
                            fos.write(encryptedChunk)
                        } else {
                            var activeBuf = buffer
                            var pendingBuf = nextBuffer
                            while (currentSize > 0) {
                                totalPlainBytes += currentSize
                                if (totalPlainBytes > MAX_ATTACHMENT_SIZE) {
                                    com.kryptx.app.core.security.SecurityLogger.warn(
                                        "AttachmentManager",
                                        "Attachment stream '$fileName' exceeded 50MB size limit"
                                    )
                                    throw IllegalArgumentException("Attachment exceeds maximum allowed size of 50MB")
                                }
                                val nextSize = readChunk(pendingBuf)
                                val isFinal = (nextSize == 0)
                                val chunkPlaintext = if (currentSize == CHUNK_SIZE) activeBuf else activeBuf.copyOf(currentSize)
                                val aad = buildChunkAadV2(encryptedFileName, chunkIndex, isFinal)
                                val encryptedChunk = try {
                                    CryptoEngine.encrypt(chunkPlaintext, activeVek, aad)
                                } finally {
                                    if (chunkPlaintext !== activeBuf) SecureMemory.wipe(chunkPlaintext)
                                }

                                fos.write(ByteBuffer.allocate(4).putInt(encryptedChunk.size).array())
                                fos.write(encryptedChunk)
                                chunkIndex++

                                val tmp = activeBuf
                                activeBuf = pendingBuf
                                pendingBuf = tmp
                                currentSize = nextSize
                            }
                        }
                    } finally {
                        SecureMemory.wipe(nextBuffer)
                    }
                }

                VaultAttachment(
                    id = id,
                    fileName = fileName,
                    mimeType = mimeType,
                    sizeBytes = totalPlainBytes,
                    encryptedFileName = encryptedFileName,
                    createdAt = System.currentTimeMillis()
                )
            } catch (e: Exception) {
                if (targetFile.exists()) targetFile.delete()
                null
            } finally {
                SecureMemory.wipe(buffer)
            }
        }
    }

    /**
     * Decrypts an encrypted attachment into an in-memory byte array.
     */
    override suspend fun loadDecryptedAttachment(attachment: VaultAttachment): ByteArray? = withContext(Dispatchers.IO) {
        try {
            val baos = ByteArrayOutputStream()
            val success = writeDecryptedToStream(attachment, baos)
            if (success) baos.toByteArray() else null
        } catch (_: Throwable) {
            null
        }
    }

    private fun getSecureAttachmentFile(fileName: String): File {
        val cleanName = File(fileName).name
        if (cleanName.contains("..") || cleanName.contains("/") || cleanName.contains("\\") || cleanName.isBlank()) {
            throw SecurityException("Invalid attachment filename: path traversal sequence detected")
        }
        val target = File(attachmentsDir, cleanName).canonicalFile
        val parent = attachmentsDir.canonicalFile
        if (target.parentFile != parent) {
            throw SecurityException("Path traversal escape detected: $fileName")
        }
        return target
    }

    /**
     * Decrypts an encrypted attachment and streams plaintext bytes directly into an output stream.
     */
    override suspend fun writeDecryptedToStream(
        attachment: VaultAttachment,
        outputStream: OutputStream
    ): Boolean = withContext(Dispatchers.IO) {
        sessionManager.withVaultKey { activeVek ->
            val encryptedFile = try {
                getSecureAttachmentFile(attachment.encryptedFileName)
            } catch (_: SecurityException) {
                return@withVaultKey false
            }
            if (!encryptedFile.exists()) return@withVaultKey false

            try {
                FileInputStream(encryptedFile).use { fis ->
                    val headerBuf = ByteArray(8)
                    val headerRead = fis.read(headerBuf)
                    if (headerRead != 8) return@withVaultKey false

                    val magic = ByteBuffer.wrap(headerBuf, 0, 4).int
                    if (magic != MAGIC_HEADER_V1 && magic != MAGIC_HEADER_V2) {
                        // Bounded fallback to legacy non-chunked single-payload decrypt
                        if (encryptedFile.length() > MAX_ATTACHMENT_SIZE + 1024L * 1024L) {
                            return@withVaultKey false
                        }
                        val fullEncrypted = encryptedFile.readBytes()
                        val decrypted = CryptoEngine.decrypt(fullEncrypted, activeVek)
                        outputStream.write(decrypted)
                        SecureMemory.wipe(decrypted)
                        return@withVaultKey true
                    }

                    val isV2 = (magic == MAGIC_HEADER_V2)
                    val canonicalFileName = encryptedFile.name
                    var chunkIndex = 0
                    var sawFinalChunk = false
                    val lenBuf = ByteArray(4)

                    val readNextChunk: () -> ByteArray? = {
                        val first = fis.read(lenBuf, 0, 1)
                        if (first == -1) {
                            null
                        } else {
                            var lenRead = first
                            while (lenRead < 4) {
                                val r = fis.read(lenBuf, lenRead, 4 - lenRead)
                                if (r == -1) throw IllegalStateException("Truncated chunk length")
                                lenRead += r
                            }
                            val chunkLen = ByteBuffer.wrap(lenBuf).int
                            // Defensive guard: reject negative or abnormally huge chunks (> 10 MB) from corrupted files
                            if (chunkLen <= 0 || chunkLen > 10 * 1024 * 1024) {
                                throw IllegalStateException("Invalid chunk length: $chunkLen")
                            }
                            val encryptedChunk = ByteArray(chunkLen)
                            var readSoFar = 0
                            while (readSoFar < chunkLen) {
                                val r = fis.read(encryptedChunk, readSoFar, chunkLen - readSoFar)
                                if (r == -1) break
                                readSoFar += r
                            }
                            if (readSoFar != chunkLen) {
                                throw IllegalStateException("Unexpected EOF reading chunk")
                            }
                            encryptedChunk
                        }
                    }

                    if (isV2) {
                        var currentChunk = readNextChunk() ?: return@withVaultKey false
                        while (true) {
                            val nextChunk = readNextChunk()
                            val isFinal = (nextChunk == null)
                            val aad = buildChunkAadV2(canonicalFileName, chunkIndex, isFinal)
                            val decryptedChunk = CryptoEngine.decrypt(currentChunk, activeVek, aad)
                            try {
                                if (decryptedChunk.isNotEmpty()) {
                                    outputStream.write(decryptedChunk)
                                }
                            } finally {
                                SecureMemory.wipe(decryptedChunk)
                            }
                            chunkIndex++
                            if (isFinal) {
                                sawFinalChunk = true
                                break
                            }
                            currentChunk = nextChunk
                        }
                        if (!sawFinalChunk) return@withVaultKey false
                    } else {
                        while (true) {
                            val encryptedChunk = readNextChunk() ?: break
                            val aad = ByteBuffer.allocate(4).putInt(chunkIndex).array()
                            val decryptedChunk = CryptoEngine.decrypt(encryptedChunk, activeVek, aad)
                            try {
                                outputStream.write(decryptedChunk)
                            } finally {
                                SecureMemory.wipe(decryptedChunk)
                            }
                            chunkIndex++
                        }
                    }
                }
                true
            } catch (_: Throwable) {
                false
            }
        } ?: false
    }

    /**
     * Deletes an encrypted attachment file from disk with defensive zeroization.
     */
    override suspend fun deleteAttachment(attachment: VaultAttachment): Boolean = withContext(Dispatchers.IO) {
        val encryptedFile = try {
            getSecureAttachmentFile(attachment.encryptedFileName)
        } catch (_: SecurityException) {
            return@withContext false
        }
        if (encryptedFile.exists()) {
            try {
                val junk = ByteArray(encryptedFile.length().toInt().coerceAtMost(4096))
                encryptedFile.writeBytes(junk)
                SecureMemory.wipe(junk)
            } catch (_: Exception) {}
            encryptedFile.delete()
        } else {
            true
        }
    }

    /**
     * Clears all encrypted attachment files in the sandbox.
     */
    override suspend fun clearAllAttachments(): Unit = withContext(Dispatchers.IO) {
        attachmentsDir.listFiles()?.forEach { file ->
            try {
                file.delete()
            } catch (_: Exception) {}
        }
        Unit
    }
}
