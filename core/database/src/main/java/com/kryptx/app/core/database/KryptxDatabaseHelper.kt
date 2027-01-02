package com.kryptx.app.core.database

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.os.Build
import net.zetetic.database.sqlcipher.SQLiteDatabase
import net.zetetic.database.sqlcipher.SQLiteOpenHelper
import net.zetetic.database.sqlcipher.SQLiteDatabaseHook
import com.kryptx.app.core.crypto.CryptoEngine
import com.kryptx.app.core.model.CustomField
import com.kryptx.app.core.model.ItemType
import com.kryptx.app.core.model.VaultItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom

/**
 * High-performance SQLCipher database helper with zero-plaintext storage and transactional integrity.
 * The entire database file is now encrypted at the page-level using SQLCipher 4.
 */
open class KryptxDatabaseHelper(
    private val context: Context,
    private val databaseName: String = DATABASE_NAME
) {
    @Volatile
    private var internalHelper: InternalOpenHelper? = null

    init {
        try {
            System.loadLibrary("sqlcipher")
        } catch (t: Throwable) {
            com.kryptx.app.core.security.SecurityLogger.warn("KryptxDatabaseHelper", "System.loadLibrary sqlcipher caught", t)
        }
    }

    private class InternalOpenHelper(
        context: Context,
        name: String,
        password: ByteArray,
        version: Int
    ) : SQLiteOpenHelper(
        context,
        name,
        password,
        null,
        version,
        0,
        null,
        object : SQLiteDatabaseHook {
            override fun preKey(connection: net.zetetic.database.sqlcipher.SQLiteConnection?) {}
            override fun postKey(connection: net.zetetic.database.sqlcipher.SQLiteConnection?) {
                connection?.executeRaw("PRAGMA cipher_memory_security = ON", null, null)
            }
        },
        true
    ) {
        override fun onConfigure(db: SQLiteDatabase) {
            super.onConfigure(db)
            val pragmas = mapOf(
                "enableWriteAheadLogging" to { db.enableWriteAheadLogging() },
                "PRAGMA foreign_keys = ON" to { db.execSQL("PRAGMA foreign_keys = ON") },
                "PRAGMA busy_timeout = 5000" to { db.execSQL("PRAGMA busy_timeout = 5000") },
                "PRAGMA auto_vacuum = FULL" to { db.execSQL("PRAGMA auto_vacuum = FULL") },
                "PRAGMA mmap_size = 67108864" to { db.execSQL("PRAGMA mmap_size = 67108864") },
                "PRAGMA temp_store = MEMORY" to { db.execSQL("PRAGMA temp_store = MEMORY") },
                "PRAGMA synchronous = FULL" to { db.execSQL("PRAGMA synchronous = FULL") },
                "PRAGMA secure_delete = FAST" to { db.execSQL("PRAGMA secure_delete = FAST") }
            )
            pragmas.forEach { (name, action) ->
                try {
                    action()
                } catch (e: Exception) {
                    // Log but continue — partial configuration is better than no database access.
                    // cipher_memory_security is enforced in postKey hook so this is secondary hardening.
                    com.kryptx.app.core.security.SecurityLogger.warn(
                        "KryptxDatabaseHelper",
                        "Database PRAGMA failed to apply: $name",
                        e
                    )
                }
            }
        }

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(KryptxDbSchema.SQL_CREATE_TABLE_VAULT_ITEMS)
            db.execSQL(KryptxDbSchema.SQL_CREATE_TABLE_VAULT_METADATA)
            db.execSQL(KryptxDbSchema.SQL_CREATE_TABLE_SECURITY_HISTORY)
            db.execSQL(KryptxDbSchema.SQL_CREATE_TABLE_ACTIVITY_LOG)
            db.execSQL(KryptxDbSchema.SQL_CREATE_TABLE_SEARCH_TOKENS)
            KryptxDbSchema.SQL_CREATE_INDICES.forEach { db.execSQL(it) }
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            KryptxDbMigrations.onUpgrade(db, oldVersion, newVersion)
        }

        override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            com.kryptx.app.core.security.SecurityLogger.warn(
                "KryptxDatabaseHelper",
                "Database downgrade requested ($oldVersion -> $newVersion). Preserving existing database."
            )
        }
    }

    /**
     * Sets the SQLCipher database encryption key derived from the active VEK.
     * Call this once at setup and once at every successful unlock before any DB access.
     * Also derives and caches the search HMAC key from the VEK.
     */
    @Synchronized
    fun setDatabaseKey(key: ByteArray) {
        internalHelper?.close()
        internalHelper = InternalOpenHelper(context, databaseName, key, DATABASE_VERSION)
        searchIndex.initKey(key)
    }

    /**
     * Rekeys the underlying SQLCipher database file with a new encryption key.
     * This is required when rotating the Vault Encryption Key (VEK) so that page-level
     * encryption matches the new key derived from the rotated VEK.
     * Enforces immediate post-rekey integrity verification.
     */
    @Synchronized
    open fun rekeyDatabase(newKey: ByteArray) {
        val helper = internalHelper
            ?: throw IllegalStateException("SQLCipher database key is not set — vault must be unlocked before rekeying.")
        val db = helper.writableDatabase
        db.changePassword(newKey)
        helper.close()

        val newHelper = InternalOpenHelper(context, databaseName, newKey, DATABASE_VERSION)
        val verifyDb = newHelper.writableDatabase
        verifyDb.rawQuery("PRAGMA integrity_check", null).use { cursor ->
            if (cursor.moveToFirst()) {
                val result = cursor.getString(0)
                if (!result.equals("ok", ignoreCase = true)) {
                    throw IllegalStateException("Database integrity check failed after rekeying: $result")
                }
            } else {
                throw IllegalStateException("Database integrity check returned no results after rekeying")
            }
        }
        internalHelper = newHelper
    }

    /**
     * Clears the in-memory SQLCipher key and closes database connections. Call when vault is locked.
     * Also wipes the search HMAC key from RAM and clears in-memory item flows to prevent
     * plaintext secret retention while locked.
     */
    @Synchronized
    fun clearDatabaseKey() {
        try {
            internalHelper?.close()
        } finally {
            internalHelper = null
            searchIndex.clearKey()
            _itemsFlow.value = emptyList()
            _trashFlow.value = emptyList()
        }
    }

    fun close() = clearDatabaseKey()

    // Pass the SQLCipher key to all database accessors
    @get:com.kryptx.app.core.security.RequiresVaultKey
    val writableDatabase: SQLiteDatabase
        get() = internalHelper?.writableDatabase
            ?: throw IllegalStateException(
                "SQLCipher database key is not set — vault must be unlocked before accessing the database."
            )

    @get:com.kryptx.app.core.security.RequiresVaultKey
    val readableDatabase: SQLiteDatabase
        get() = internalHelper?.readableDatabase
            ?: throw IllegalStateException(
                "SQLCipher database key is not set — vault must be unlocked before accessing the database."
            )

    companion object {
        const val DATABASE_NAME = KryptxDbSchema.DATABASE_NAME
        const val DATABASE_VERSION = KryptxDbSchema.DATABASE_VERSION

        // Tables
        const val TABLE_VAULT_ITEMS = KryptxDbSchema.TABLE_VAULT_ITEMS
        const val TABLE_VAULT_METADATA = KryptxDbSchema.TABLE_VAULT_METADATA
        const val TABLE_SECURITY_HISTORY = KryptxDbSchema.TABLE_SECURITY_HISTORY
        const val TABLE_ACTIVITY_LOG = KryptxDbSchema.TABLE_ACTIVITY_LOG
        const val TABLE_SEARCH_TOKENS = KryptxDbSchema.TABLE_SEARCH_TOKENS

        // Columns for vault_items
        const val COL_ID = KryptxDbSchema.COL_ID
        const val COL_TYPE = KryptxDbSchema.COL_TYPE
        const val COL_IS_FAVORITE = KryptxDbSchema.COL_IS_FAVORITE
        const val COL_ENCRYPTED_PAYLOAD = KryptxDbSchema.COL_ENCRYPTED_PAYLOAD
        const val COL_CREATED_AT = KryptxDbSchema.COL_CREATED_AT
        const val COL_UPDATED_AT = KryptxDbSchema.COL_UPDATED_AT
        const val COL_LAST_USED_AT = KryptxDbSchema.COL_LAST_USED_AT

        // Columns for vault_metadata
        const val COL_META_KEY = KryptxDbSchema.COL_META_KEY
        const val COL_META_VALUE = KryptxDbSchema.COL_META_VALUE

        // Columns for security_history
        const val COL_HIST_TIMESTAMP = KryptxDbSchema.COL_HIST_TIMESTAMP
        const val COL_HIST_SCORE = KryptxDbSchema.COL_HIST_SCORE

        // Columns for activity_log
        const val COL_ACT_ID = KryptxDbSchema.COL_ACT_ID
        const val COL_ACT_TIMESTAMP = KryptxDbSchema.COL_ACT_TIMESTAMP
        const val COL_ACT_TYPE = KryptxDbSchema.COL_ACT_TYPE
        const val COL_ACT_DESC = KryptxDbSchema.COL_ACT_DESC

        // Metadata keys
        const val KEY_SALT = KryptxDbSchema.KEY_SALT
        const val KEY_VERIFICATION_TOKEN = KryptxDbSchema.KEY_VERIFICATION_TOKEN
        const val KEY_BIOMETRIC_WRAPPED_VEK = KryptxDbSchema.KEY_BIOMETRIC_WRAPPED_VEK
        const val KEY_BIOMETRIC_IV = KryptxDbSchema.KEY_BIOMETRIC_IV
        const val KEY_HAS_SETUP = KryptxDbSchema.KEY_HAS_SETUP
        const val KEY_DURESS_SALT = KryptxDbSchema.KEY_DURESS_SALT
        const val KEY_DURESS_TOKEN = KryptxDbSchema.KEY_DURESS_TOKEN
        const val KEY_HAS_DURESS = KryptxDbSchema.KEY_HAS_DURESS
        const val KEY_ACTIVE_VAULT = KryptxDbSchema.KEY_ACTIVE_VAULT
        const val KEY_KDF_ALGORITHM = KryptxDbSchema.KEY_KDF_ALGORITHM
        const val KEY_PQC_IDENTITY_PUBLIC_KEY = KryptxDbSchema.KEY_PQC_IDENTITY_PUBLIC_KEY
        const val KEY_PQC_IDENTITY_PRIVATE_KEY_CIPHERTEXT = KryptxDbSchema.KEY_PQC_IDENTITY_PRIVATE_KEY_CIPHERTEXT
        const val KEY_PQC_SIGNATURE_PUBLIC_KEY = KryptxDbSchema.KEY_PQC_SIGNATURE_PUBLIC_KEY
        const val KEY_PQC_SIGNATURE_PRIVATE_KEY_CIPHERTEXT = KryptxDbSchema.KEY_PQC_SIGNATURE_PRIVATE_KEY_CIPHERTEXT
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val secureRandom = SecureRandom()
    private val _itemsFlow = MutableStateFlow<List<VaultItem>>(emptyList())
    val itemsFlow: Flow<List<VaultItem>> = _itemsFlow.asStateFlow()
    private val _trashFlow = MutableStateFlow<List<VaultItem>>(emptyList())
    val trashFlow: Flow<List<VaultItem>> = _trashFlow.asStateFlow()

    /** HMAC blind search index — key is derived from VEK on unlock, cleared on lock. */
    val searchIndex = HmacSearchIndex()

    // ==========================================
    // Metadata / Vault Auth Storage (Migrated to EncryptedSharedPreferences)
    // ==========================================

    @Volatile
    private var cachedPrefs: android.content.SharedPreferences? = null

    @Volatile
    private var isDegradedStorage = false

    private val _degradedStorageFlow = MutableStateFlow(false)
    val degradedStorageFlow: StateFlow<Boolean> = _degradedStorageFlow.asStateFlow()

    /**
     * Indicates whether the database helper is running in Degraded Storage Mode
     * (software-backed SharedPreferences) due to hardware Keystore / EncryptedSharedPreferences failure.
     */
    fun isDegradedStorageMode(): Boolean = isDegradedStorage

    private val isDefaultDatabase: Boolean
        get() = databaseName == DATABASE_NAME

    private val sanitizedDbSuffix: String
        get() = databaseName.replace(Regex("[^A-Za-z0-9_]"), "_")

    internal val metadataPrefsName: String
        get() = if (isDefaultDatabase) "kryptx_metadata_prefs" else "kryptx_metadata_prefs_$sanitizedDbSuffix"

    internal val fallbackMetadataPrefsName: String
        get() = if (isDefaultDatabase) "kryptx_metadata_prefs_fallback" else "kryptx_metadata_prefs_fallback_$sanitizedDbSuffix"

    internal val fallbackKeyFileName: String
        get() = if (isDefaultDatabase) ".sys_meta_k" else ".sys_meta_k_$sanitizedDbSuffix"

    internal val attachmentsDirName: String
        get() = if (isDefaultDatabase) "vault_attachments" else "vault_attachments_$sanitizedDbSuffix"

    private fun getSecurePrefs(): android.content.SharedPreferences? {
        cachedPrefs?.let { return it }
        return synchronized(this) {
            cachedPrefs ?: try {
                androidx.security.crypto.EncryptedSharedPreferences.create(
                    context,
                    metadataPrefsName,
                    androidx.security.crypto.MasterKey.Builder(context)
                        .setKeyScheme(androidx.security.crypto.MasterKey.KeyScheme.AES256_GCM)
                        .build(),
                    androidx.security.crypto.EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    androidx.security.crypto.EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                )
            } catch (t: Throwable) {
                isDegradedStorage = true
                _degradedStorageFlow.value = true
                com.kryptx.app.core.security.SecurityLogger.warn(
                    "KryptxDatabaseHelper",
                    "EncryptedSharedPreferences unavailable; activating Degraded Storage fallback mode: ${t.message}",
                    t
                )
                try {
                    context.getSharedPreferences(fallbackMetadataPrefsName, android.content.Context.MODE_PRIVATE)
                } catch (_: Throwable) {
                    null
                }
            }.also { cachedPrefs = it }
        }
    }

    private fun stealthKeyMapping(key: String): String {
        return when (key) {
            KEY_DURESS_SALT -> "sys_cache_seed"
            KEY_DURESS_TOKEN -> "sys_cache_token"
            KEY_HAS_DURESS -> "sys_cache_enabled"
            KryptxDbSchema.KEY_PANIC_SALT -> "sys_sync_seed"
            KryptxDbSchema.KEY_PANIC_TOKEN -> "sys_sync_token"
            KryptxDbSchema.KEY_PANIC_HASH -> "sys_sync_hash"
            KryptxDbSchema.KEY_HAS_PANIC -> "sys_sync_enabled"
            KryptxDbSchema.KEY_PANIC_KDF_ALGORITHM -> "sys_sync_alg"
            else -> key
        }
    }

    @Volatile
    private var softwareFallbackKey: ByteArray? = null

    private fun getOrCreateSoftwareFallbackKey(): ByteArray {
        softwareFallbackKey?.let { return it }
        return synchronized(this) {
            softwareFallbackKey ?: run {
                val key = ByteArray(32)
                var loaded = false
                val filesDir = try { context.filesDir } catch (_: Throwable) { null }
                val keyFile = if (filesDir != null) File(filesDir, fallbackKeyFileName) else null
                if (keyFile != null && keyFile.exists() && keyFile.length() == 32L) {
                    try {
                        keyFile.inputStream().use { it.read(key) }
                        loaded = true
                    } catch (_: Throwable) {}
                }
                if (!loaded) {
                    secureRandom.nextBytes(key)
                    if (keyFile != null) {
                        try {
                            keyFile.outputStream().use { it.write(key) }
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                                keyFile.setReadable(false, false)
                                keyFile.setReadable(true, true)
                                keyFile.setWritable(false, false)
                                keyFile.setWritable(true, true)
                            }
                        } catch (_: Throwable) {}
                    }
                }
                softwareFallbackKey = key
                key
            }
        }
    }

    private fun encryptFallbackValueIfNeeded(value: String): String {
        if (!isDegradedStorage) return value
        return try {
            val key = getOrCreateSoftwareFallbackKey()
            val iv = ByteArray(12)
            secureRandom.nextBytes(iv)
            val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                javax.crypto.Cipher.ENCRYPT_MODE,
                javax.crypto.spec.SecretKeySpec(key, "AES"),
                javax.crypto.spec.GCMParameterSpec(128, iv)
            )
            val ciphertext = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            val ivBase64 = java.util.Base64.getEncoder().encodeToString(iv)
            val ctBase64 = java.util.Base64.getEncoder().encodeToString(ciphertext)
            "enc:v1:$ivBase64:$ctBase64"
        } catch (t: Throwable) {
            com.kryptx.app.core.security.SecurityLogger.warn("KryptxDatabaseHelper", "Fallback software encryption failed", t)
            value
        }
    }

    private fun decryptFallbackValueIfNeeded(rawValue: String): String {
        if (!rawValue.startsWith("enc:v1:")) return rawValue
        return try {
            val parts = rawValue.split(":")
            if (parts.size != 4) return rawValue
            val iv = java.util.Base64.getDecoder().decode(parts[2])
            val ct = java.util.Base64.getDecoder().decode(parts[3])
            val key = getOrCreateSoftwareFallbackKey()
            val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                javax.crypto.Cipher.DECRYPT_MODE,
                javax.crypto.spec.SecretKeySpec(key, "AES"),
                javax.crypto.spec.GCMParameterSpec(128, iv)
            )
            val decryptedBytes = cipher.doFinal(ct)
            try {
                String(decryptedBytes, Charsets.UTF_8)
            } finally {
                com.kryptx.app.core.crypto.SecureMemory.wipe(decryptedBytes)
            }
        } catch (t: Throwable) {
            com.kryptx.app.core.security.SecurityLogger.warn("KryptxDatabaseHelper", "Fallback software decryption failed", t)
            rawValue
        }
    }

    open fun getMetadata(key: String): String? {
        val prefs = getSecurePrefs() ?: return null
        val stealthKey = stealthKeyMapping(key)
        val rawValue = try {
            val v = prefs.getString(stealthKey, null)
            if (v != null) {
                v
            } else if (stealthKey != key) {
                prefs.getString(key, null)
            } else {
                null
            }
        } catch (t: Throwable) {
            com.kryptx.app.core.security.SecurityLogger.warn("KryptxDatabaseHelper", "Failed to read secure metadata for $key", t)
            null
        } ?: return null

        return decryptFallbackValueIfNeeded(rawValue)
    }

    @SuppressLint("ApplySharedPref")
    open fun setMetadata(key: String, value: String): Boolean {
        return try {
            val prefs = getSecurePrefs()
            if (prefs == null) {
                com.kryptx.app.core.security.SecurityLogger.warn(
                    "KryptxDatabaseHelper",
                    "SharedPreferences unavailable; failed to write secure metadata for $key"
                )
                return false
            }
            val stealthKey = stealthKeyMapping(key)
            val storedValue = encryptFallbackValueIfNeeded(value)
            val editor = prefs.edit().putString(stealthKey, storedValue)
            if (stealthKey != key) {
                editor.remove(key)
            }
            val committed = editor.commit()
            if (!committed) {
                com.kryptx.app.core.security.SecurityLogger.warn(
                    "KryptxDatabaseHelper",
                    "SharedPreferences.commit() returned false for secure metadata key: $key"
                )
            }
            committed
        } catch (t: Throwable) {
            com.kryptx.app.core.security.SecurityLogger.warn("KryptxDatabaseHelper", "Failed to write secure metadata for $key", t)
            false
        }
    }

    @SuppressLint("ApplySharedPref")
    open fun removeMetadata(key: String): Boolean {
        return try {
            val prefs = getSecurePrefs()
            if (prefs == null) {
                com.kryptx.app.core.security.SecurityLogger.warn(
                    "KryptxDatabaseHelper",
                    "SharedPreferences unavailable; failed to remove secure metadata for $key"
                )
                return false
            }
            val stealthKey = stealthKeyMapping(key)
            val editor = prefs.edit().remove(stealthKey)
            if (stealthKey != key) {
                editor.remove(key)
            }
            val committed = editor.commit()
            if (!committed) {
                com.kryptx.app.core.security.SecurityLogger.warn(
                    "KryptxDatabaseHelper",
                    "SharedPreferences.commit() returned false when removing secure metadata key: $key"
                )
            }
            committed
        } catch (t: Throwable) {
            com.kryptx.app.core.security.SecurityLogger.warn("KryptxDatabaseHelper", "Failed to remove secure metadata for $key", t)
            false
        }
    }

    @SuppressLint("ApplySharedPref")
    open fun setMetadataBatch(entries: Map<String, String>): Boolean {
        if (entries.isEmpty()) return true
        return try {
            val prefs = getSecurePrefs()
            if (prefs == null) {
                com.kryptx.app.core.security.SecurityLogger.warn(
                    "KryptxDatabaseHelper",
                    "SharedPreferences unavailable; failed to write secure metadata batch of size ${entries.size}"
                )
                return false
            }
            val editor = prefs.edit()
            for ((key, value) in entries) {
                val stealthKey = stealthKeyMapping(key)
                val storedValue = encryptFallbackValueIfNeeded(value)
                editor.putString(stealthKey, storedValue)
                if (stealthKey != key) {
                    editor.remove(key)
                }
            }
            val committed = editor.commit()
            if (!committed) {
                com.kryptx.app.core.security.SecurityLogger.warn(
                    "KryptxDatabaseHelper",
                    "SharedPreferences.commit() returned false for secure metadata batch of size ${entries.size}"
                )
            }
            committed
        } catch (t: Throwable) {
            com.kryptx.app.core.security.SecurityLogger.warn(
                "KryptxDatabaseHelper",
                "Failed to write secure metadata batch",
                t
            )
            false
        }
    }

    @SuppressLint("ApplySharedPref")
    open fun removeMetadataBatch(keys: Collection<String>): Boolean {
        if (keys.isEmpty()) return true
        return try {
            val prefs = getSecurePrefs()
            if (prefs == null) {
                com.kryptx.app.core.security.SecurityLogger.warn(
                    "KryptxDatabaseHelper",
                    "SharedPreferences unavailable; failed to remove secure metadata keys: $keys"
                )
                return false
            }
            val editor = prefs.edit()
            for (key in keys) {
                val stealthKey = stealthKeyMapping(key)
                editor.remove(stealthKey)
                if (stealthKey != key) {
                    editor.remove(key)
                }
            }
            val committed = editor.commit()
            if (!committed) {
                com.kryptx.app.core.security.SecurityLogger.warn(
                    "KryptxDatabaseHelper",
                    "SharedPreferences.commit() returned false when removing secure metadata keys: $keys"
                )
            }
            committed
        } catch (t: Throwable) {
            com.kryptx.app.core.security.SecurityLogger.warn(
                "KryptxDatabaseHelper",
                "Failed to remove secure metadata keys: $keys",
                t
            )
            false
        }
    }

    open fun hasVaultSetup(): Boolean {
        return getMetadata(KEY_HAS_SETUP) == "true" && getMetadata(KEY_VERIFICATION_TOKEN) != null
    }

    // ==========================================
    // Vault Items CRUD with AES-256-GCM & Transactions
    // ==========================================

    /**
     * Direct single-item lookup from SQLite without full vault decryption.
     */
    @com.kryptx.app.core.security.RequiresVaultKey
    suspend fun loadItemById(itemId: String, vaultKey: ByteArray): VaultItem? = withContext(Dispatchers.IO) {
        // Check current in-memory cache first
        _itemsFlow.value.firstOrNull { it.id == itemId }?.let { return@withContext it }

        val db = readableDatabase
        val cursor = db.query(
            TABLE_VAULT_ITEMS,
            arrayOf(COL_ENCRYPTED_PAYLOAD),
            "$COL_ID = ?",
            arrayOf(itemId),
            null,
            null,
            null
        )

        cursor.use {
            if (it.moveToFirst()) {
                val encryptedPayload = it.getString(0)
                val aad = itemId.toByteArray(Charsets.UTF_8)
                try {
                    val decryptedJson = try {
                        CryptoEngine.decryptString(encryptedPayload, vaultKey, aad)
                    } catch (_: Exception) {
                        // Backward compatibility fallback for items encrypted without AAD
                        CryptoEngine.decryptString(encryptedPayload, vaultKey, null)
                    }
                    json.decodeFromString<VaultItem>(decryptedJson)
                } catch (_: Exception) {
                    null
                }
            } else null
        }
    }

    @com.kryptx.app.core.security.RequiresVaultKey
    open suspend fun loadAllItems(vaultKey: ByteArray): List<VaultItem> = withContext(Dispatchers.IO) {
        val activeItems = mutableListOf<VaultItem>()
        val trashItems = mutableListOf<VaultItem>()
        val expiredTrashIds = mutableListOf<String>()
        val now = System.currentTimeMillis()
        val thirtyDaysMs = 30L * 24 * 60 * 60 * 1000L

        val db = readableDatabase
        val cursor = db.query(
            TABLE_VAULT_ITEMS,
            arrayOf(COL_ID, COL_TYPE, COL_IS_FAVORITE, COL_ENCRYPTED_PAYLOAD, COL_CREATED_AT, COL_UPDATED_AT, COL_LAST_USED_AT),
            null,
            null,
            null,
            null,
            "$COL_UPDATED_AT DESC"
        )

        cursor.use {
            while (it.moveToNext()) {
                val itemId = it.getString(0)
                val encryptedPayload = it.getString(3)
                val aad = itemId.toByteArray(Charsets.UTF_8)
                try {
                    val decryptedJson = try {
                        CryptoEngine.decryptString(encryptedPayload, vaultKey, aad)
                    } catch (_: Exception) {
                        // Backward compatibility fallback for items encrypted without AAD
                        CryptoEngine.decryptString(encryptedPayload, vaultKey, null)
                    }
                    val item = json.decodeFromString<VaultItem>(decryptedJson)
                    if (item.isDeleted) {
                        val deletedAt = item.deletedAt ?: now
                        if (now - deletedAt > thirtyDaysMs) {
                            expiredTrashIds.add(itemId)
                        } else {
                            trashItems.add(item)
                        }
                    } else {
                        activeItems.add(item)
                    }
                } catch (e: Exception) {
                    com.kryptx.app.core.security.SecurityLogger.warn(
                        "KryptxDatabaseHelper",
                        "Failed to decrypt vault item $itemId — possible tampering or corruption",
                        e
                    )
                }
            }
        }

        // Auto-purge items in trash older than 30 days atomically
        if (expiredTrashIds.isNotEmpty()) {
            val writeDb = writableDatabase
            writeDb.beginTransaction()
            try {
                for (id in expiredTrashIds) {
                    try {
                        writeDb.delete(TABLE_VAULT_ITEMS, "$COL_ID = ?", arrayOf(id))
                        searchIndex.deleteTokens(writeDb, id)
                    } catch (_: Exception) {
                    }
                }
                writeDb.setTransactionSuccessful()
            } finally {
                writeDb.endTransaction()
            }
        }

        _itemsFlow.value = activeItems
        _trashFlow.value = trashItems

        // Lazily rebuild the HMAC blind index if the table is empty.
        // This handles: first unlock after migration from DB v4, or a fresh install.
        if (searchIndex.isKeyAvailable && searchIndex.isTableEmpty(writableDatabase)) {
            try {
                searchIndex.rebuildAll(writableDatabase, activeItems)
            } catch (e: Exception) {
                com.kryptx.app.core.security.SecurityLogger.warn(
                    "KryptxDatabaseHelper", "HMAC index lazy rebuild failed", e
                )
            }
        }

        activeItems
    }

    @com.kryptx.app.core.security.RequiresVaultKey
    suspend fun saveItem(item: VaultItem, vaultKey: ByteArray): Boolean = withContext(Dispatchers.IO) {
        val plainBytes = json.encodeToString(item).toByteArray(Charsets.UTF_8)
        val aad = item.id.toByteArray(Charsets.UTF_8)
        val encryptedPayload = try {
            val encrypted = CryptoEngine.encrypt(plainBytes, vaultKey, aad)
            java.util.Base64.getEncoder().encodeToString(encrypted)
        } finally {
            com.kryptx.app.core.crypto.SecureMemory.wipe(plainBytes)
        }

        val db = writableDatabase
        // Store a random opaque sort token instead of real timestamp to prevent
        // metadata leakage (actual timestamps are inside the encrypted payload only).
        val opaqueToken = secureRandom.nextLong()
        val values = ContentValues().apply {
            put(COL_ID, item.id)
            put(COL_TYPE, "ENCRYPTED") // Opaque marker — no plaintext type on disk
            put(COL_IS_FAVORITE, 0)
            put(COL_ENCRYPTED_PAYLOAD, encryptedPayload)
            put(COL_CREATED_AT, 0L)
            put(COL_UPDATED_AT, opaqueToken) // Opaque random token — not a real timestamp
            put(COL_LAST_USED_AT, 0L)
        }

        // Write the encrypted payload and update the HMAC blind index atomically.
        var result = -1L
        db.beginTransaction()
        try {
            result = db.insertWithOnConflict(
                TABLE_VAULT_ITEMS, null, values, SQLiteDatabase.CONFLICT_REPLACE
            )
            if (result != -1L && !item.isDeleted) {
                searchIndex.upsertTokens(db, item)
            } else if (result != -1L && item.isDeleted) {
                // Soft-deleted items are not searchable — remove from index
                searchIndex.deleteTokens(db, item.id)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        if (result != -1L) {
            if (item.isDeleted) {
                _trashFlow.update { current ->
                    val mutable = current.toMutableList()
                    val index = mutable.indexOfFirst { it.id == item.id }
                    if (index >= 0) {
                        mutable[index] = item
                    } else {
                        mutable.add(0, item)
                    }
                    mutable
                }
                _itemsFlow.update { current -> current.filter { it.id != item.id } }
            } else {
                _itemsFlow.update { current ->
                    val mutable = current.toMutableList()
                    val index = mutable.indexOfFirst { it.id == item.id }
                    if (index >= 0) {
                        mutable[index] = item
                    } else {
                        mutable.add(0, item)
                    }
                    mutable
                }
                _trashFlow.update { current -> current.filter { it.id != item.id } }
            }
            true
        } else {
            false
        }
    }

    /**
     * Batch-inserts multiple vault items within a single atomic SQLite transaction.
     */
    open suspend fun saveItemsBatch(items: List<VaultItem>, vaultKey: ByteArray): Int = withContext(Dispatchers.IO) {
        if (items.isEmpty()) return@withContext 0

        val db = writableDatabase
        var successCount = 0

        db.beginTransaction()
        try {
            for (item in items) {
                val plainBytes = json.encodeToString(item).toByteArray(Charsets.UTF_8)
                val aad = item.id.toByteArray(Charsets.UTF_8)
                val encryptedPayload = try {
                    val encrypted = CryptoEngine.encrypt(plainBytes, vaultKey, aad)
                    java.util.Base64.getEncoder().encodeToString(encrypted)
                } finally {
                    com.kryptx.app.core.crypto.SecureMemory.wipe(plainBytes)
                }

                val values = ContentValues().apply {
                    put(COL_ID, item.id)
                    put(COL_TYPE, "ENCRYPTED")
                    put(COL_IS_FAVORITE, 0)
                    put(COL_ENCRYPTED_PAYLOAD, encryptedPayload)
                    put(COL_CREATED_AT, 0L)
                    put(COL_UPDATED_AT, secureRandom.nextLong()) // Opaque random token — no plaintext timestamp
                    put(COL_LAST_USED_AT, 0L)
                }

                val res = db.insertWithOnConflict(
                    TABLE_VAULT_ITEMS,
                    null,
                    values,
                    SQLiteDatabase.CONFLICT_REPLACE
                )
                check(res != -1L) { "Could not save all imported items" }
                // Keep the search index in sync, including restores of soft-deleted records.
                if (item.isDeleted) searchIndex.deleteTokens(db, item.id)
                else searchIndex.upsertTokens(db, item)
                successCount++
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        if (successCount > 0) {
            loadAllItems(vaultKey)
        }

        successCount
    }

    /**
     * Atomically decrypts all vault items using oldKey and re-encrypts with newKey within a single
     * SQLite transaction. If any decryption or re-encryption operation fails, the transaction is
     * immediately rolled back to maintain complete data integrity.
     */
    @com.kryptx.app.core.security.RequiresVaultKey
    open suspend fun reEncryptVaultWithNewKey(oldKey: ByteArray, newKey: ByteArray): Int = withContext(Dispatchers.IO) {
        val db = writableDatabase
        var updatedCount = 0
        var stagedAttachments: List<Pair<File, File>> = emptyList()

        db.beginTransaction()
        try {
            val cursor = db.query(
                TABLE_VAULT_ITEMS,
                arrayOf(COL_ID, COL_ENCRYPTED_PAYLOAD),
                null,
                null,
                null,
                null,
                null
            )

            cursor.use {
                while (it.moveToNext()) {
                    val itemId = it.getString(0)
                    val encryptedPayload = it.getString(1)
                    val aad = itemId.toByteArray(Charsets.UTF_8)
                    val encryptedBytes = java.util.Base64.getDecoder().decode(encryptedPayload)
                    val plainBytes = try {
                        CryptoEngine.decrypt(encryptedBytes, oldKey, aad)
                    } catch (_: Exception) {
                        CryptoEngine.decrypt(encryptedBytes, oldKey, null)
                    }
                    val newEncryptedPayload = try {
                        val encrypted = CryptoEngine.encrypt(plainBytes, newKey, aad)
                        try {
                            java.util.Base64.getEncoder().encodeToString(encrypted)
                        } finally {
                            com.kryptx.app.core.crypto.SecureMemory.wipe(encrypted)
                        }
                    } finally {
                        com.kryptx.app.core.crypto.SecureMemory.wipe(plainBytes)
                    }

                    val values = ContentValues().apply {
                        put(COL_ENCRYPTED_PAYLOAD, newEncryptedPayload)
                        put(COL_UPDATED_AT, secureRandom.nextLong())
                    }
                    val rows = db.update(
                        TABLE_VAULT_ITEMS,
                        values,
                        "$COL_ID = ?",
                        arrayOf(itemId)
                    )
                    if (rows > 0) updatedCount++
                }
            }

            // Atomically update search tokens inside the transaction without mutating live HMAC key yet
            try {
                searchIndex.reKeyAllInTransaction(db, newKey, _itemsFlow.value)
            } catch (e: Exception) {
                com.kryptx.app.core.security.SecurityLogger.error(
                    "KryptxDatabaseHelper", "HMAC index rekey failed during VEK rotation, aborting transaction", e
                )
                throw e
            }

            // Stage re-encrypted disk attachments as .tmp files BEFORE committing SQLite transaction
            stagedAttachments = stageReEncryptAttachmentsOnDisk(oldKey, newKey)

            db.setTransactionSuccessful()
        } catch (e: Exception) {
            discardStagedAttachments(stagedAttachments)
            throw e
        } finally {
            try {
                db.endTransaction()
            } catch (endEx: Exception) {
                discardStagedAttachments(stagedAttachments)
                throw endEx
            }
        }

        // Only update the live HMAC search key and replace attachment files AFTER SQLite commit succeeds
        searchIndex.initKey(newKey)
        commitStagedAttachments(stagedAttachments)

        loadAllItems(newKey)
        updatedCount
    }

    private fun buildChunkAadV2(fileName: String, chunkIndex: Int, isFinal: Boolean): ByteArray {
        val nameBytes = fileName.toByteArray(Charsets.UTF_8)
        return ByteBuffer.allocate(5 + nameBytes.size)
            .putInt(chunkIndex)
            .put(if (isFinal) 1.toByte() else 0.toByte())
            .put(nameBytes)
            .array()
    }

    private fun discardStagedAttachments(tempPairs: List<Pair<File, File>>) {
        for ((_, tempFile) in tempPairs) {
            try {
                if (tempFile.exists()) tempFile.delete()
            } catch (_: Exception) {}
        }
    }

    private fun commitStagedAttachments(tempPairs: List<Pair<File, File>>) {
        for ((origFile, tempFile) in tempPairs) {
            try {
                java.nio.file.Files.move(
                    tempFile.toPath(),
                    origFile.toPath(),
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: Exception) {
                java.nio.file.Files.move(
                    tempFile.toPath(),
                    origFile.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING
                )
            }
        }
    }

    /**
     * Stages re-encrypted attachment temp files using the KRY2 authenticated chunk format
     * (binding chunk index, final-chunk EOF flag, and attachment filename in AAD).
     */
    internal suspend fun stageReEncryptAttachmentsOnDisk(oldKey: ByteArray, newKey: ByteArray): List<Pair<File, File>> = withContext(Dispatchers.IO) {
        val attachmentsDir = File(context.filesDir, attachmentsDirName)
        if (!attachmentsDir.exists() || !attachmentsDir.isDirectory) return@withContext emptyList()
        val files = attachmentsDir.listFiles { f -> f.extension == "enc" } ?: return@withContext emptyList()
        if (files.isEmpty()) return@withContext emptyList()

        val magicHeaderV1 = 0x4B525950 // 'KRYP'
        val magicHeaderV2 = 0x4B525932 // 'KRY2'
        val maxLegacyBytes = 50L * 1024L * 1024L + 1024L * 1024L
        val tempPairs = mutableListOf<Pair<File, File>>()

        try {
            for (file in files) {
                val tempFile = File(attachmentsDir, "${file.name}.tmp")
                tempPairs.add(file to tempFile)
                FileInputStream(file).use { fis ->
                    val headerBuf = ByteArray(8)
                    val headerRead = fis.read(headerBuf)
                    if (headerRead != 8) {
                        throw IllegalStateException("Attachment header corrupt for ${file.name}")
                    }
                    val magic = ByteBuffer.wrap(headerBuf, 0, 4).int
                    val chunkSize = ByteBuffer.wrap(headerBuf, 4, 4).int
                    if (magic != magicHeaderV1 && magic != magicHeaderV2) {
                        // Legacy single-payload format with bounded read guard
                        if (file.length() > maxLegacyBytes) {
                            throw IllegalStateException("Legacy attachment exceeds size cap: ${file.name}")
                        }
                        val fullEncrypted = file.readBytes()
                        val decrypted = CryptoEngine.decrypt(fullEncrypted, oldKey)
                        val reEncrypted = try {
                            CryptoEngine.encrypt(decrypted, newKey)
                        } finally {
                            com.kryptx.app.core.crypto.SecureMemory.wipe(decrypted)
                        }
                        tempFile.writeBytes(reEncrypted)
                        com.kryptx.app.core.crypto.SecureMemory.wipe(reEncrypted)
                    } else {
                        val isV2 = (magic == magicHeaderV2)
                        val outHeader = ByteBuffer.allocate(8)
                            .putInt(magicHeaderV2)
                            .putInt(chunkSize)
                            .array()
                        FileOutputStream(tempFile).use { fos ->
                            fos.write(outHeader)
                            var chunkIndex = 0
                            val lenBuf = ByteArray(4)
                            val readChunk: () -> ByteArray? = {
                                val firstByte = fis.read(lenBuf, 0, 1)
                                if (firstByte == -1) {
                                    null
                                } else {
                                    var lenRead = firstByte
                                    while (lenRead < 4) {
                                        val r = fis.read(lenBuf, lenRead, 4 - lenRead)
                                        if (r == -1) throw IllegalStateException("Truncated chunk length in ${file.name}")
                                        lenRead += r
                                    }
                                    val chunkLen = ByteBuffer.wrap(lenBuf).int
                                    if (chunkLen <= 0 || chunkLen > 10 * 1024 * 1024) {
                                        throw IllegalStateException("Corrupted chunk length $chunkLen in ${file.name}")
                                    }
                                    val encryptedChunk = ByteArray(chunkLen)
                                    var readSoFar = 0
                                    while (readSoFar < chunkLen) {
                                        val r = fis.read(encryptedChunk, readSoFar, chunkLen - readSoFar)
                                        if (r == -1) break
                                        readSoFar += r
                                    }
                                    if (readSoFar != chunkLen) {
                                        throw IllegalStateException("Unexpected EOF in ${file.name}")
                                    }
                                    encryptedChunk
                                }
                            }

                            var currentChunk = readChunk()
                            if (currentChunk == null) {
                                if (isV2) {
                                    throw IllegalStateException("Missing final chunk marker in ${file.name}")
                                }
                                // Empty legacy v1 file -> emit authenticated empty final chunk in v2
                                val emptyAad = buildChunkAadV2(file.name, 0, true)
                                val emptyEnc = CryptoEngine.encrypt(ByteArray(0), newKey, emptyAad)
                                fos.write(ByteBuffer.allocate(4).putInt(emptyEnc.size).array())
                                fos.write(emptyEnc)
                            } else {
                                while (currentChunk != null) {
                                    val nextChunk = readChunk()
                                    val isFinal = (nextChunk == null)
                                    val oldAad = if (isV2) {
                                        buildChunkAadV2(file.name, chunkIndex, isFinal)
                                    } else {
                                        ByteBuffer.allocate(4).putInt(chunkIndex).array()
                                    }
                                    val decryptedChunk = CryptoEngine.decrypt(currentChunk, oldKey, oldAad)
                                    val newAad = buildChunkAadV2(file.name, chunkIndex, isFinal)
                                    val newEncryptedChunk = try {
                                        CryptoEngine.encrypt(decryptedChunk, newKey, newAad)
                                    } finally {
                                        com.kryptx.app.core.crypto.SecureMemory.wipe(decryptedChunk)
                                    }
                                    fos.write(ByteBuffer.allocate(4).putInt(newEncryptedChunk.size).array())
                                    fos.write(newEncryptedChunk)
                                    chunkIndex++
                                    currentChunk = nextChunk
                                }
                            }
                        }
                    }
                }
            }
            tempPairs
        } catch (e: Exception) {
            com.kryptx.app.core.security.SecurityLogger.error(
                "KryptxDatabaseHelper", "Failed to stage re-encrypted attachment files during VEK rotation", e
            )
            discardStagedAttachments(tempPairs)
            throw e
        }
    }

    /**
     * Atomically re-encrypts all disk-backed attachment files from oldKey to newKey.
     * Uses temporary files and atomic renaming to prevent data loss or corruption during VEK rotation.
     */
    open suspend fun reEncryptAttachmentsOnDisk(oldKey: ByteArray, newKey: ByteArray): Unit = withContext(Dispatchers.IO) {
        val staged = stageReEncryptAttachmentsOnDisk(oldKey, newKey)
        try {
            commitStagedAttachments(staged)
        } catch (e: Exception) {
            discardStagedAttachments(staged)
            throw e
        }
    }

    /**
     * Soft-deletes an item into the encrypted trash bin with a timestamp.
     */
    suspend fun moveToTrash(itemId: String, vaultKey: ByteArray): Boolean = withContext(Dispatchers.IO) {
        val currentItem = _itemsFlow.value.firstOrNull { it.id == itemId }
            ?: loadItemById(itemId, vaultKey)
            ?: return@withContext false
        val trashedItem = currentItem.copy(
            deletedAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis()
        )
        saveItem(trashedItem, vaultKey)
    }

    /**
     * Restores an item from the encrypted trash bin back to the active vault.
     */
    suspend fun restoreFromTrash(itemId: String, vaultKey: ByteArray): Boolean = withContext(Dispatchers.IO) {
        val currentItem = _trashFlow.value.firstOrNull { it.id == itemId }
            ?: loadItemById(itemId, vaultKey)
            ?: return@withContext false
        val restoredItem = currentItem.copy(
            deletedAt = null,
            updatedAt = System.currentTimeMillis()
        )
        saveItem(restoredItem, vaultKey)
    }

    /**
     * Empties all items currently in the trash bin permanently.
     *
     * Each item's encrypted payload column is overwritten with a random blob of the **same
     * byte length** as the original ciphertext before the row is deleted. This ensures that
     * the SQLCipher page containing the data is dirtied with fresh random content, preventing
     * residual ciphertext recovery from partially reclaimed pages. The [secure_delete FAST]
     * PRAGMA subsequently zeros the freed page before it is reused.
     */
    suspend fun emptyTrash(vaultKey: ByteArray): Int = withContext(Dispatchers.IO) {
        val trashItems = _trashFlow.value.toList()
        var deletedCount = 0
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (item in trashItems) {
                // Size-proportional random overwrite — matches the actual ciphertext length
                // so the full page segment is overwritten rather than just the first 128 bytes.
                try {
                    val base64String = db.query(
                        TABLE_VAULT_ITEMS,
                        arrayOf(COL_ENCRYPTED_PAYLOAD),
                        "$COL_ID = ?",
                        arrayOf(item.id),
                        null, null, null
                    ).use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    }
                    if (base64String != null) {
                        val actualCiphertextSize = try {
                            android.util.Base64.decode(base64String, android.util.Base64.NO_WRAP).size
                        } catch (_: Exception) {
                            (base64String.length * 3 / 4).coerceAtLeast(64)
                        }
                        val wipeSize = actualCiphertextSize.coerceAtLeast(64)
                        val randomJunk = ByteArray(wipeSize)
                        secureRandom.nextBytes(randomJunk)
                        val wipeBase64 = android.util.Base64.encodeToString(randomJunk, android.util.Base64.NO_WRAP)
                        val wipeValues = ContentValues().apply {
                            put(COL_ENCRYPTED_PAYLOAD, wipeBase64)
                        }
                        db.update(TABLE_VAULT_ITEMS, wipeValues, "$COL_ID = ?", arrayOf(item.id))
                        com.kryptx.app.core.crypto.SecureMemory.wipe(randomJunk)
                    }
                } catch (_: Exception) {}
                val rows = db.delete(TABLE_VAULT_ITEMS, "$COL_ID = ?", arrayOf(item.id))
                if (rows > 0) {
                    try {
                        searchIndex.deleteTokens(db, item.id)
                    } catch (_: Exception) {}
                    deletedCount++
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        _trashFlow.value = emptyList()
        deletedCount
    }

    /**
     * Permanently deletes an item with size-proportional random overwriting before row removal.
     *
     * The encrypted payload column is first overwritten with random bytes matching the original
     * ciphertext length, ensuring the full SQLCipher page segment is dirtied before deletion.
     * The [secure_delete FAST] PRAGMA then zeros the freed page on reuse.
     */
    suspend fun deleteItem(itemId: String): Boolean = withContext(Dispatchers.IO) {
        val db = writableDatabase

        // Size-proportional random overwrite matching actual ciphertext byte length
        try {
            val base64String = db.query(
                TABLE_VAULT_ITEMS,
                arrayOf(COL_ENCRYPTED_PAYLOAD),
                "$COL_ID = ?",
                arrayOf(itemId),
                null, null, null
            ).use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
            if (base64String != null) {
                val actualCiphertextSize = try {
                    android.util.Base64.decode(base64String, android.util.Base64.NO_WRAP).size
                } catch (_: Exception) {
                    (base64String.length * 3 / 4).coerceAtLeast(64)
                }
                val wipeSize = actualCiphertextSize.coerceAtLeast(64)
                val randomJunk = ByteArray(wipeSize)
                secureRandom.nextBytes(randomJunk)
                val wipeBase64 = android.util.Base64.encodeToString(randomJunk, android.util.Base64.NO_WRAP)
                val wipeValues = ContentValues().apply {
                    put(COL_ENCRYPTED_PAYLOAD, wipeBase64)
                }
                db.update(TABLE_VAULT_ITEMS, wipeValues, "$COL_ID = ?", arrayOf(itemId))
                com.kryptx.app.core.crypto.SecureMemory.wipe(randomJunk)
            }
        } catch (_: Exception) {
            // Proceed with standard delete if wipe update fails
        }

        val rows = db.delete(TABLE_VAULT_ITEMS, "$COL_ID = ?", arrayOf(itemId))
        if (rows > 0) {
            searchIndex.deleteTokens(db, itemId)
            _itemsFlow.update { current -> current.filter { it.id != itemId } }
            _trashFlow.update { current -> current.filter { it.id != itemId } }
            true
        } else {
            false
        }
    }

    // ── HMAC Blind Index Query ─────────────────────────────────────────────────

    /**
     * Returns the set of item IDs matching all free-text tokens in [query] using the
     * HMAC blind index.  Returns null if the search HMAC key is unavailable (vault locked).
     *
     * Only free-text tokens are handled here; structured prefix filters (type:, is:, etc.)
     * are evaluated in-memory by [SearchQueryParser] after the item IDs are resolved.
     */
    fun queryByBlindIndex(query: String): Set<String>? {
        return try {
            searchIndex.queryItemIds(readableDatabase, query)
        } catch (e: Exception) {
            com.kryptx.app.core.security.SecurityLogger.warn(
                "KryptxDatabaseHelper", "Blind index query failed, falling back to in-memory", e
            )
            null
        }
    }

    suspend fun toggleFavorite(itemId: String, vaultKey: ByteArray): Boolean = withContext(Dispatchers.IO) {
        val currentItem = _itemsFlow.value.firstOrNull { it.id == itemId } ?: return@withContext false
        val updated = currentItem.copy(
            isFavorite = !currentItem.isFavorite,
            updatedAt = System.currentTimeMillis()
        )
        saveItem(updated, vaultKey)
    }

    suspend fun recordItemUsage(itemId: String, vaultKey: ByteArray): Boolean = withContext(Dispatchers.IO) {
        val currentItem = _itemsFlow.value.firstOrNull { it.id == itemId } ?: return@withContext false
        val updated = currentItem.copy(
            lastUsedAt = System.currentTimeMillis()
        )
        saveItem(updated, vaultKey)
    }

    // ==========================================
    // Security History Timeline
    // ==========================================

    suspend fun recordSecurityScore(score: Int) = withContext(Dispatchers.IO) {
        val db = writableDatabase
        val values = ContentValues().apply {
            put(COL_HIST_TIMESTAMP, System.currentTimeMillis())
            put(COL_HIST_SCORE, score)
        }
        db.insertWithOnConflict(TABLE_SECURITY_HISTORY, null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    suspend fun getSecurityScoreHistory(): List<Pair<Long, Int>> = withContext(Dispatchers.IO) {
        val result = mutableListOf<Pair<Long, Int>>()
        val db = readableDatabase
        val cursor = db.query(
            TABLE_SECURITY_HISTORY,
            arrayOf(COL_HIST_TIMESTAMP, COL_HIST_SCORE),
            null,
            null,
            null,
            null,
            "$COL_HIST_TIMESTAMP ASC"
        )
        cursor.use {
            while (it.moveToNext()) {
                result.add(Pair(it.getLong(0), it.getInt(1)))
            }
        }
        result
    }

    // ==========================================
    // Activity Log CRUD
    // ==========================================

    suspend fun insertActivityEvent(timestamp: Long, type: String, description: String) = withContext(Dispatchers.IO) {
        val db = writableDatabase
        val values = ContentValues().apply {
            put(COL_ACT_TIMESTAMP, timestamp)
            put(COL_ACT_TYPE, type)
            put(COL_ACT_DESC, description)
        }
        db.insert(TABLE_ACTIVITY_LOG, null, values)
    }

    suspend fun getActivityEvents(limit: Int): List<com.kryptx.app.core.model.ActivityEvent> = withContext(Dispatchers.IO) {
        val result = mutableListOf<com.kryptx.app.core.model.ActivityEvent>()
        val db = readableDatabase
        val cursor = db.query(
            TABLE_ACTIVITY_LOG,
            arrayOf(COL_ACT_TIMESTAMP, COL_ACT_TYPE, COL_ACT_DESC),
            null,
            null,
            null,
            null,
            "$COL_ACT_TIMESTAMP DESC",
            limit.toString()
        )
        cursor.use {
            while (it.moveToNext()) {
                result.add(com.kryptx.app.core.model.ActivityEvent(
                    timestamp = it.getLong(0),
                    type = it.getString(1),
                    description = it.getString(2)
                ))
            }
        }
        result
    }

    suspend fun enforceActivityEventLimit(limit: Int) = withContext(Dispatchers.IO) {
        val db = writableDatabase
        // Delete all rows older than the latest 'limit' rows
        db.execSQL(
            """
            DELETE FROM $TABLE_ACTIVITY_LOG 
            WHERE $COL_ACT_ID NOT IN (
                SELECT $COL_ACT_ID FROM $TABLE_ACTIVITY_LOG 
                ORDER BY $COL_ACT_TIMESTAMP DESC 
                LIMIT $limit
            )
            """.trimIndent()
        )
    }

    suspend fun clearActivityEvents() = withContext(Dispatchers.IO) {
        val db = writableDatabase
        db.delete(TABLE_ACTIVITY_LOG, null, null)
    }

    // ==========================================
    // Decoy Vault CRUD & Realistic Provisioning
    // ==========================================

    open fun hasDuressSetup(): Boolean {
        return getMetadata(KEY_HAS_DURESS) == "true" && !getMetadata(KEY_DURESS_TOKEN).isNullOrBlank()
    }

    open suspend fun provisionDefaultItems(vek: ByteArray) = withContext(Dispatchers.IO) {
        val existingDecoys = loadAllItems(vek)
        if (existingDecoys.isNotEmpty()) return@withContext

        val rng = java.security.SecureRandom()
        val num = rng.nextInt(900) + 100
        val alphabet = "abcdefghijklmnopqrstuvwxyz"
        val suffix = (1..4).map { alphabet[rng.nextInt(alphabet.length)] }.joinToString("")

        fun generateDecoySecret(): String {
            val pool = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789!@#$%^&*"
            return (1..18).map { pool[rng.nextInt(pool.length)] }.joinToString("")
        }

        val sampleDecoys = listOf(
            VaultItem(
                title = "Netflix",
                type = ItemType.LOGIN,
                username = "viewer_${suffix}${num}@gmail.com",
                password = generateDecoySecret(),
                website = "https://netflix.com"
            ),
            VaultItem(
                title = "Spotify Music",
                type = ItemType.LOGIN,
                username = "music_fan_${suffix}",
                password = generateDecoySecret(),
                website = "https://spotify.com"
            ),
            VaultItem(
                title = "Home Wi-Fi Network",
                type = ItemType.WIFI,
                wifiSsid = "Netgear_Home_${num}_5G",
                wifiPassword = generateDecoySecret(),
                wifiSecurityType = "WPA2/WPA3 Personal"
            ),
            VaultItem(
                title = "Amazon Shopping",
                type = ItemType.LOGIN,
                username = "shopper_${suffix}${num}@gmail.com",
                password = generateDecoySecret(),
                website = "https://amazon.com"
            )
        )

        for (decoy in sampleDecoys) {
            saveItem(decoy, vek)
        }
    }

    data class DatabaseDiagnostics(
        val isIntegrityOk: Boolean,
        val integrityReport: String,
        val totalRecords: Int,
        val pageSizeBytes: Long,
        val pageCount: Long,
        val freePageCount: Long,
        val databaseSizeBytes: Long
    )

    /**
     * Executes deep SQLite diagnostics including integrity checks and page stats.
     */
    fun runDiagnostics(): DatabaseDiagnostics {
        val db = readableDatabase
        var integrityOk = false
        var integrityReport = "Unknown"
        db.rawQuery("PRAGMA integrity_check", null).use { cursor ->
            if (cursor.moveToFirst()) {
                integrityReport = cursor.getString(0) ?: ""
                integrityOk = integrityReport.equals("ok", ignoreCase = true)
            }
        }

        var pageSize = 4096L
        db.rawQuery("PRAGMA page_size", null).use { cursor ->
            if (cursor.moveToFirst()) {
                pageSize = cursor.getLong(0)
            }
        }

        var pageCount = 0L
        db.rawQuery("PRAGMA page_count", null).use { cursor ->
            if (cursor.moveToFirst()) {
                pageCount = cursor.getLong(0)
            }
        }

        var freePages = 0L
        db.rawQuery("PRAGMA freelist_count", null).use { cursor ->
            if (cursor.moveToFirst()) {
                freePages = cursor.getLong(0)
            }
        }

        var recordCount = 0
        db.rawQuery("SELECT COUNT(*) FROM $TABLE_VAULT_ITEMS", null).use { cursor ->
            if (cursor.moveToFirst()) {
                recordCount = cursor.getInt(0)
            }
        }

        return DatabaseDiagnostics(
            isIntegrityOk = integrityOk,
            integrityReport = integrityReport,
            totalRecords = recordCount,
            pageSizeBytes = pageSize,
            pageCount = pageCount,
            freePageCount = freePages,
            databaseSizeBytes = pageCount * pageSize
        )
    }

    /**
     * Executes SQLite VACUUM to defragment storage and reclaim unused pages.
     */
    fun vacuumDatabase() {
        val db = writableDatabase
        db.execSQL("VACUUM")
    }

    data class DatabaseCleanupResult(
        val mainDbDeleted: Boolean,
        val walDeleted: Boolean,
        val shmDeleted: Boolean,
        val journalDeleted: Boolean,
        val securePrefsCleared: Boolean,
        val metadataFileDeleted: Boolean
    ) {
        val isSuccess: Boolean
            get() = mainDbDeleted && walDeleted && shmDeleted && journalDeleted && securePrefsCleared && metadataFileDeleted
    }

    private fun secureOverwriteAndDeleteFile(file: File): Boolean {
        if (!file.exists()) return true
        var overwritten = false
        try {
            val len = file.length()
            if (len > 0L) {
                java.io.RandomAccessFile(file, "rws").use { raf ->
                    val buf = ByteArray(4096.coerceAtMost(len.toInt().coerceAtLeast(1)))
                    secureRandom.nextBytes(buf)
                    var w = 0L
                    while (w < len) {
                        val chunk = (len - w).coerceAtMost(buf.size.toLong()).toInt()
                        raf.write(buf, 0, chunk)
                        w += chunk
                    }
                    raf.fd.sync()
                    com.kryptx.app.core.crypto.SecureMemory.wipe(buf)
                    raf.setLength(0L)
                    raf.fd.sync()
                }
            }
            overwritten = true
        } catch (t: Throwable) {
            com.kryptx.app.core.security.SecurityLogger.warn(
                "KryptxDatabaseHelper",
                "Secure overwrite or file-sync failed for ${file.name}",
                t
            )
            overwritten = false
        }
        val deleted = file.delete() || !file.exists()
        return overwritten && deleted
    }

    /**
     * Deletes the underlying encrypted database file, secure preferences, metadata XML,
     * and companion WAL, SHM, and journal files.
     * Returns a structured [DatabaseCleanupResult] detailing individual operation outcomes.
     */
    @SuppressLint("ApplySharedPref")
    fun deleteDatabaseFile(): DatabaseCleanupResult {
        close()
        var securePrefsCleared = false
        try {
            val prefs = getSecurePrefs()
            securePrefsCleared = prefs?.edit()?.clear()?.commit() ?: false
            cachedPrefs = null
        } catch (_: Throwable) {
            securePrefsCleared = false
        }

        var metadataFileDeleted = false
        try {
            val sharedPrefsDir = File(context.applicationInfo.dataDir, "shared_prefs")
            val metaFile = File(sharedPrefsDir, "$metadataPrefsName.xml")
            val fallbackMetaFile = File(sharedPrefsDir, "$fallbackMetadataPrefsName.xml")
            val metaDeleted = if (metaFile.exists()) secureOverwriteAndDeleteFile(metaFile) else true
            val fallbackDeleted = if (fallbackMetaFile.exists()) secureOverwriteAndDeleteFile(fallbackMetaFile) else true
            metadataFileDeleted = metaDeleted && fallbackDeleted

            val filesDir = try { context.filesDir } catch (_: Throwable) { null }
            if (filesDir != null) {
                val keyFile = File(filesDir, fallbackKeyFileName)
                if (keyFile.exists()) {
                    secureOverwriteAndDeleteFile(keyFile)
                }
            }
            synchronized(this) {
                softwareFallbackKey?.let { com.kryptx.app.core.crypto.SecureMemory.wipe(it) }
                softwareFallbackKey = null
            }
        } catch (_: Throwable) {
            metadataFileDeleted = false
        }

        _itemsFlow.value = emptyList()
        _trashFlow.value = emptyList()

        val dbFile = try { context.getDatabasePath(databaseName) } catch (_: Throwable) { null }
        val mainDbDeleted = try {
            val deleted = context.deleteDatabase(databaseName)
            deleted || (dbFile != null && !dbFile.exists())
        } catch (_: Throwable) {
            dbFile != null && !dbFile.exists()
        }

        var walDeleted = true
        var shmDeleted = true
        var journalDeleted = true

        val parentDir = dbFile?.parentFile
        if (parentDir != null) {
            val walFile = File(parentDir, "$databaseName-wal")
            walDeleted = secureOverwriteAndDeleteFile(walFile)

            val shmFile = File(parentDir, "$databaseName-shm")
            shmDeleted = secureOverwriteAndDeleteFile(shmFile)

            val journalFile = File(parentDir, "$databaseName-journal")
            journalDeleted = secureOverwriteAndDeleteFile(journalFile)
        }

        return DatabaseCleanupResult(
            mainDbDeleted = mainDbDeleted,
            walDeleted = walDeleted,
            shmDeleted = shmDeleted,
            journalDeleted = journalDeleted,
            securePrefsCleared = securePrefsCleared,
            metadataFileDeleted = metadataFileDeleted
        )
    }

    /**
     * Atomically clears all user data across all tables, purges secure preferences metadata,
     * clears in-memory state flows, and deletes the database file.
     * Returns true if all tables, attachments, and the database file were successfully purged.
     */
    @Synchronized
    open fun clearAllData(): Boolean {
        var tablesCleared = true
        var attachmentsCleared = true
        try {
            if (internalHelper != null) {
                val db = internalHelper?.writableDatabase
                db?.beginTransaction()
                try {
                    db?.execSQL("DELETE FROM $TABLE_SEARCH_TOKENS")
                    db?.execSQL("DELETE FROM $TABLE_VAULT_ITEMS")
                    db?.execSQL("DELETE FROM $TABLE_VAULT_METADATA")
                    db?.execSQL("DELETE FROM $TABLE_SECURITY_HISTORY")
                    db?.execSQL("DELETE FROM $TABLE_ACTIVITY_LOG")
                    db?.setTransactionSuccessful()
                } finally {
                    db?.endTransaction()
                }
            }
        } catch (_: Exception) {
            tablesCleared = false
        }
        try {
            val attachmentsDir = java.io.File(context.filesDir, attachmentsDirName)
            if (attachmentsDir.exists() && attachmentsDir.isDirectory) {
                attachmentsCleared = attachmentsDir.deleteRecursively() || !attachmentsDir.exists()
            }
        } catch (_: Exception) {
            attachmentsCleared = false
        }
        _itemsFlow.value = emptyList()
        _trashFlow.value = emptyList()
        searchIndex.clearKey()
        val cleanupResult = deleteDatabaseFile()
        return tablesCleared && attachmentsCleared && cleanupResult.isSuccess
    }
}
