package com.kryptx.app.feature.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.kryptx.app.KryptxApplication
import com.kryptx.app.core.crypto.SecureMemory
import com.kryptx.app.core.database.KryptxDbSchema
import com.kryptx.app.core.generator.EmergencyKitGenerator
import com.kryptx.app.core.generator.ShamirEmergencyKitGenerator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream
import java.net.URLEncoder

/** Owns the pending data until the document is written or the picker is dismissed. */
internal class BackupDocument(
    val discard: () -> Unit = {},
    private val write: (OutputStream) -> Unit
) {
    constructor(bytes: ByteArray) : this({ SecureMemory.wipe(bytes) }, { it.write(bytes) })

    fun save(open: () -> OutputStream?): Boolean {
        try {
            val destination = open() ?: return false
            destination.use {
                write(it)
                it.flush()
            }
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return false
        } finally {
            discard()
        }
    }
}

@Composable
internal fun rememberBackupSaver(
    app: KryptxApplication?,
    messages: SnackbarHostState,
    mimeType: String,
    success: String
): (String, BackupDocument) -> Unit {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var activeVault by remember { mutableStateOf<String?>(null) }
    var decoy by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<BackupDocument?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            if (pending != null) app?.sessionManager?.setPickerActive(false)
            pending?.discard?.invoke()
            pending = null
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mimeType)) { uri ->
        app?.sessionManager?.setPickerActive(false)
        val document = pending
        pending = null
        when {
            uri == null -> document?.discard?.invoke()
            document == null -> scope.launch { messages.showSnackbar("Export interrupted. Please try again.") }
            else -> scope.launch(start = CoroutineStart.UNDISPATCHED) {
                val expectedVault = activeVault
                val expectedDecoy = decoy
                var started = false
                val saved = try {
                    withContext(Dispatchers.IO) {
                        started = true
                        document.save {
                            if (app?.sessionManager?.isUnlocked?.value == true &&
                                app.sessionManager.isDecoy.value == expectedDecoy &&
                                app.vaultRepository.getActiveVaultId() == expectedVault) {
                                resolver.openOutputStream(uri, "wt")
                            } else null
                        }
                    }
                } finally {
                    // Cancellation before the dispatcher starts bypasses save's finally block.
                    if (!started) document.discard()
                }
                if (saved) {
                    if (mimeType == "text/csv") {
                        app?.activityLogManager?.logEvent("Security", "Exported plaintext CSV backup")
                    } else {
                        app?.activityLogManager?.logEvent("Backup", success)
                    }
                }
                messages.showSnackbar(if (saved) success else "Could not save the file. Please try again.")
            }
        }
    }
    return { name, document ->
        if (pending != null) {
            document.discard()
        } else {
            activeVault = app?.vaultRepository?.getActiveVaultId()
            decoy = app?.sessionManager?.isDecoy?.value == true
            pending = document
            app?.sessionManager?.setPickerActive(true)
            try {
                picker.launch(name)
            } catch (_: Exception) {
                pending = null
                document.discard()
                app?.sessionManager?.setPickerActive(false)
                scope.launch { messages.showSnackbar("Unable to open the file saver.") }
            }
        }
    }
}

// Keep a bounded set of chunks instead of doubling a large contiguous plaintext buffer.
internal fun readBackup(input: InputStream?, limit: Int = 50 * 1024 * 1024): ByteArray? {
    val chunks = mutableListOf<ByteArray>()
    try {
        return input?.use { stream ->
            var size = 0
            while (true) {
                val chunk = ByteArray(minOf(8192, limit - size + 1))
                chunks.add(chunk)
                var offset = 0
                while (offset < chunk.size) {
                    val n = stream.read(chunk, offset, chunk.size - offset)
                    if (n < 0) break
                    if (n == 0 || n > limit - size) return null
                    offset += n
                    size += n
                }
                if (offset < chunk.size) break
            }
            if (size == 0) return null
            val result = ByteArray(size)
            var start = 0
            for (chunk in chunks) {
                val length = minOf(chunk.size, size - start)
                chunk.copyInto(result, start, 0, length)
                start += length
            }
            result
        }
    } finally {
        chunks.forEach { it.fill(0) }
    }
}

// Generate directly into the selected document. No recovery PDF is left in the app cache.
internal fun recoveryDocument(
    app: KryptxApplication,
    viewModel: SettingsViewModel,
    threshold: Int? = null,
    total: Int = 0
): BackupDocument {
    val vault = app.vaultRepository.getActiveVaultId()
    val decoy = app.sessionManager.isDecoy.value
    return BackupDocument { output ->
        check(app.sessionManager.isUnlocked.value && app.sessionManager.isDecoy.value == decoy &&
            app.vaultRepository.getActiveVaultId() == vault)
        val db = app.dbHelper
        val salt = db.getMetadata(if (decoy) KryptxDbSchema.KEY_DURESS_SALT else KryptxDbSchema.KEY_SALT)
        check(!salt.isNullOrBlank())
        val algorithm = if (decoy) "argon2id" else db.getMetadata(KryptxDbSchema.KEY_KDF_ALGORITHM) ?: "argon2id"
        fun encode(value: String) = URLEncoder.encode(value, "UTF-8")
        val payload = "kryptx://recovery?vault=${encode(vault)}&salt=${encode(salt)}&kdf=${encode(algorithm)}"
        if (threshold == null) {
            val spec = buildString {
                append("AES-256-GCM + ").append(algorithm)
                if (!decoy && algorithm.equals("argon2id", ignoreCase = true)) {
                    val memory = db.getMetadata(KryptxDbSchema.KEY_ARGON2_MEMORY_KB)?.toIntOrNull()
                    val iterations = db.getMetadata(KryptxDbSchema.KEY_ARGON2_ITERATIONS)?.toIntOrNull()
                    val lanes = db.getMetadata(KryptxDbSchema.KEY_ARGON2_PARALLELISM)?.toIntOrNull()
                    if (memory != null && iterations != null && lanes != null) {
                        append(" ($memory KiB, $iterations passes, $lanes lanes)")
                    }
                }
            }
            EmergencyKitGenerator.generateEmergencyKitPdf(output, "$vault Vault", payload, spec)
        } else {
            val shares = viewModel.splitRecoveryPayloadIntoShards(payload, threshold, total)
            try {
                ShamirEmergencyKitGenerator.generateShamirKitPdf(output, shares, "$vault Vault")
            } finally {
                shares.forEach { SecureMemory.wipe(it.data) }
            }
        }
    }
}
