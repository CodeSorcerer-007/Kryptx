package com.kryptx.app.core.security

import com.kryptx.app.core.crypto.CryptoEngine
import com.kryptx.app.core.crypto.SecureMemory
import com.kryptx.app.core.model.CustomField
import com.kryptx.app.core.model.ItemType
import com.kryptx.app.core.model.VaultItem
import java.security.SecureRandom
import java.util.concurrent.ConcurrentLinkedQueue

/** Keeps password and notes encrypted in the pending queue while the vault is locked. */
object AutofillStagingManager {

    private val random = SecureRandom()
    private val stagingBuffer: java.nio.ByteBuffer = SecureMemory.allocateSecureBuffer(32).also { buf ->
        val raw = ByteArray(32)
        random.nextBytes(raw)
        buf.put(raw)
        buf.flip()
        SecureMemory.wipe(raw)
    }

    private fun getStagingKey(): ByteArray {
        val key = ByteArray(32)
        synchronized(stagingBuffer) {
            stagingBuffer.position(0)
            stagingBuffer.get(key)
            stagingBuffer.position(0)
        }
        return key
    }

    data class EncryptedStagedItem(
        val id: String,
        val type: ItemType,
        val title: String,
        val username: String,
        val encryptedPassword: ByteArray?,
        val website: String,
        val encryptedNotes: ByteArray?,
        val customFields: List<CustomField>,
        val isFavorite: Boolean,
        val createdAt: Long,
        val updatedAt: Long,
        val lastUsedAt: Long
    ) {
        fun toVaultItem(): VaultItem {
            fun decode(ciphertext: ByteArray?): String {
                if (ciphertext == null) return ""
                val key = getStagingKey()
                try {
                    val bytes = CryptoEngine.decrypt(ciphertext, key)
                    return try {
                        String(bytes, Charsets.UTF_8)
                    } finally {
                        SecureMemory.wipe(bytes)
                    }
                } finally {
                    SecureMemory.wipe(key)
                }
            }

            return VaultItem(
                id = id,
                type = type,
                title = title,
                username = username,
                password = decode(encryptedPassword),
                website = website,
                notes = decode(encryptedNotes),
                customFields = customFields,
                isFavorite = isFavorite,
                createdAt = createdAt,
                updatedAt = updatedAt,
                lastUsedAt = lastUsedAt
            )
        }

        fun wipe() {
            encryptedPassword?.let { SecureMemory.wipe(it) }
            encryptedNotes?.let { SecureMemory.wipe(it) }
        }
    }

    class PendingEntry internal constructor(
        internal val staged: EncryptedStagedItem,
        val item: VaultItem
    )

    private val queueLock = Any()
    private val queue = ConcurrentLinkedQueue<EncryptedStagedItem>()

    fun stage(item: VaultItem) {
        fun encode(value: String): ByteArray? {
            if (value.isEmpty()) return null
            val key = getStagingKey()
            val bytes = value.toByteArray(Charsets.UTF_8)
            return try {
                CryptoEngine.encrypt(bytes, key)
            } finally {
                SecureMemory.wipe(bytes)
                SecureMemory.wipe(key)
            }
        }

        val staged = EncryptedStagedItem(
            id = item.id,
            type = item.type,
            title = item.title,
            username = item.username,
            encryptedPassword = encode(item.password),
            website = item.website,
            encryptedNotes = encode(item.notes),
            customFields = item.customFields,
            isFavorite = item.isFavorite,
            createdAt = item.createdAt,
            updatedAt = item.updatedAt,
            lastUsedAt = item.lastUsedAt
        )
        synchronized(queueLock) {
            queue.offer(staged)
        }
    }

    /** Returns the head entry without removing it so callers keep it queued until write confirmation. */
    fun peekNext(): PendingEntry? {
        while (true) {
            val entry = synchronized(queueLock) {
                val staged = queue.peek() ?: return null
                try {
                    PendingEntry(staged, staged.toVaultItem())
                } catch (e: Exception) {
                    // Never turn an unreadable entry into an empty password update.
                    removeByReferenceLocked(staged)
                    staged.wipe()
                    SecurityLogger.error("AutofillStagingManager", "Unable to read pending login", e)
                    null
                }
            }
            if (entry != null) return entry
        }
    }

    /** Removes and wipes [entry] only if that exact queued instance is still present. */
    fun remove(entry: PendingEntry): Boolean {
        val removed = synchronized(queueLock) {
            removeByReferenceLocked(entry.staged)
        }
        if (removed) {
            entry.staged.wipe()
        }
        return removed
    }

    private fun removeByReferenceLocked(target: EncryptedStagedItem): Boolean {
        val iterator = queue.iterator()
        while (iterator.hasNext()) {
            if (iterator.next() === target) {
                iterator.remove()
                return true
            }
        }
        return false
    }

    fun pollNext(): VaultItem? {
        while (true) {
            val staged = synchronized(queueLock) {
                queue.poll() ?: return null
            }
            try {
                return staged.toVaultItem()
            } catch (e: Exception) {
                // Never turn an unreadable entry into an empty password update.
                SecurityLogger.error("AutofillStagingManager", "Unable to read pending login", e)
            } finally {
                staged.wipe()
            }
        }
    }

    fun hasPending(): Boolean = synchronized(queueLock) { !queue.isEmpty() }

    fun pendingCount(): Int = synchronized(queueLock) { queue.size }

    fun clear() {
        synchronized(queueLock) {
            while (queue.isNotEmpty()) {
                queue.poll()?.wipe()
            }
        }
    }
}
