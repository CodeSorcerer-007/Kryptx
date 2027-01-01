package com.kryptx.app.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kryptx.app.core.crypto.SecureMemory
import com.kryptx.app.core.crypto.ShamirSecretSharing
import com.kryptx.app.core.crypto.ShamirShare
import com.kryptx.app.core.database.AppThemeMode
import com.kryptx.app.core.database.IPreferencesRepository
import com.kryptx.app.core.database.VaultRepository
import com.kryptx.app.core.migration.VaultExporter
import com.kryptx.app.core.migration.VaultImporter
import com.kryptx.app.core.model.EncryptedBackupPayload
import com.kryptx.app.core.security.ActivityEvent
import com.kryptx.app.core.security.ActivityLogManager
import com.kryptx.app.core.security.VaultSessionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement

class SettingsViewModel(
    private val preferencesRepository: IPreferencesRepository,
    private val vaultRepository: VaultRepository,
    private val sessionManager: VaultSessionManager,
    private val activityLogManager: ActivityLogManager? = null
) : ViewModel() {

    val themeMode = preferencesRepository.themeMode
    val dynamicColor = preferencesRepository.dynamicColor
    val autoLockSeconds = preferencesRepository.autoLockSeconds
    val lockOnBackground = preferencesRepository.lockOnBackground
    val biometricEnabled = preferencesRepository.biometricEnabled
    val clipboardTimeout = preferencesRepository.clipboardTimeout
    val flagSecureEnabled = preferencesRepository.flagSecureEnabled
    val visibleCategories = preferencesRepository.visibleCategories
    val minimalistDashboardMode = preferencesRepository.minimalistDashboardMode
    val quickUnlockEnabled = preferencesRepository.quickUnlockEnabled
    val scrambledPinDisabled = preferencesRepository.scrambledPinDisabled
    val shakeToLockEnabled = preferencesRepository.shakeToLockEnabled
    val acousticFeedbackEnabled = preferencesRepository.acousticFeedbackEnabled
    val autoDestructEnabled = preferencesRepository.autoDestructEnabled
    val autoDestructMaxAttempts = preferencesRepository.autoDestructMaxAttempts
    val deadManSwitchEnabled = preferencesRepository.deadManSwitchEnabled
    val deadManSwitchDays = preferencesRepository.deadManSwitchDays
    val lastAuthTimestamp = preferencesRepository.lastAuthTimestamp

    fun setAutoDestructEnabled(enabled: Boolean) {
        preferencesRepository.setAutoDestructEnabled(enabled)
    }

    fun setAutoDestructMaxAttempts(attempts: Int) {
        preferencesRepository.setAutoDestructMaxAttempts(attempts)
    }

    fun setDeadManSwitchEnabled(enabled: Boolean) {
        preferencesRepository.setDeadManSwitchEnabled(enabled)
    }

    fun setDeadManSwitchDays(days: Int) {
        preferencesRepository.setDeadManSwitchDays(days)
    }

    fun splitRecoveryPayloadIntoShards(payload: String, threshold: Int, totalShares: Int): List<ShamirShare> {
        val bytes = payload.toByteArray(Charsets.UTF_8)
        return try {
            ShamirSecretSharing.split(bytes, threshold = threshold, totalShares = totalShares)
        } finally {
            SecureMemory.wipe(bytes)
        }
    }

    fun reconstructRecoveryPayloadFromShards(shares: List<ShamirShare>): String {
        val bytes = ShamirSecretSharing.combine(shares)
        return try {
            String(bytes, Charsets.UTF_8)
        } finally {
            SecureMemory.wipe(bytes)
        }
    }

    val activityEvents: StateFlow<List<ActivityEvent>> = activityLogManager?.events
        ?: MutableStateFlow(emptyList<ActivityEvent>()).asStateFlow()

    private val _hasDuress = MutableStateFlow(false)
    val hasDuress: StateFlow<Boolean> = _hasDuress.asStateFlow()

    private val _hasPanic = MutableStateFlow(false)
    val hasPanic: StateFlow<Boolean> = _hasPanic.asStateFlow()

    private val _exportStatus = MutableStateFlow<String?>(null)
    val exportStatus: StateFlow<String?> = _exportStatus.asStateFlow()

    private val json = Json { ignoreUnknownKeys = true }

    init {
        viewModelScope.launch(Dispatchers.IO) {
            _hasDuress.value = vaultRepository.hasDuressPassword()
            _hasPanic.value = vaultRepository.hasPanicPassword()
        }
    }

    fun refreshActivityLog() {
        activityLogManager?.loadEvents()
    }

    fun clearActivityLog() {
        activityLogManager?.clearLog()
    }

    fun refreshDuressStatus() {
        viewModelScope.launch(Dispatchers.IO) {
            _hasDuress.value = vaultRepository.hasDuressPassword()
            _hasPanic.value = vaultRepository.hasPanicPassword()
        }
    }

    fun setThemeMode(mode: AppThemeMode) {
        preferencesRepository.setThemeMode(mode)
    }

    fun setDynamicColor(enable: Boolean) {
        preferencesRepository.setDynamicColor(enable)
    }

    fun setAutoLockSeconds(seconds: Long) {
        preferencesRepository.setAutoLockSeconds(seconds)
        val timeoutEnum = VaultSessionManager.AutoLockTimeout.entries.firstOrNull { it.seconds == seconds }
            ?: VaultSessionManager.AutoLockTimeout.FIVE_MINUTES
        sessionManager.setAutoLockTimeout(timeoutEnum)
    }

    fun setLockOnBackground(lock: Boolean) {
        preferencesRepository.setLockOnBackground(lock)
        sessionManager.setLockOnBackground(lock)
    }

    fun setBiometricEnabled(enabled: Boolean, onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            if (enabled) {
                val result = vaultRepository.setupBiometrics()
                val success = result.isSuccess
                preferencesRepository.setBiometricEnabled(success)
                onResult(success)
            } else {
                val result = vaultRepository.disableBiometrics()
                val success = result.isSuccess
                if (success) {
                    preferencesRepository.setBiometricEnabled(false)
                } else {
                    com.kryptx.app.core.security.SecurityLogger.warn(
                        "SettingsViewModel",
                        "Failed to disable biometrics: ${(result as? com.kryptx.app.core.model.KryptxResult.Error)?.message}"
                    )
                }
                onResult(success)
            }
        }
    }

    fun setClipboardTimeout(seconds: Int) {
        preferencesRepository.setClipboardTimeout(seconds)
    }

    fun setFlagSecureEnabled(enabled: Boolean) {
        preferencesRepository.setFlagSecureEnabled(enabled)
    }

    fun setQuickUnlockEnabled(enabled: Boolean) {
        preferencesRepository.setQuickUnlockEnabled(enabled)
    }

    fun setScrambledPinDisabled(disabled: Boolean) {
        preferencesRepository.setScrambledPinDisabled(disabled)
    }

    fun setShakeToLockEnabled(enabled: Boolean) {
        preferencesRepository.setShakeToLockEnabled(enabled)
    }

    fun toggleCategoryVisibility(category: com.kryptx.app.core.model.ItemType) {
        val current = visibleCategories.value.toMutableSet()
        if (current.contains(category.name)) {
            // Keep at least one category visible
            if (current.size > 1) {
                current.remove(category.name)
            }
        } else {
            current.add(category.name)
        }
        preferencesRepository.setVisibleCategories(current)
    }

    fun setMinimalistDashboardMode(enabled: Boolean) {
        preferencesRepository.setMinimalistDashboardMode(enabled)
    }

    fun setAcousticFeedbackEnabled(enabled: Boolean) {
        preferencesRepository.setAcousticFeedbackEnabled(enabled)
    }

    fun setupDuressPassword(duressPin: CharArray, onSuccess: () -> Unit, onError: (String) -> Unit) {
        if (duressPin.size < 4) {
            onError("Duress PIN/Password must be at least 4 characters")
            return
        }
        val chars = duressPin.copyOf()
        viewModelScope.launch {
            val result = try {
                vaultRepository.setupDuressPassword(chars)
            } finally {
                SecureMemory.wipe(chars)
            }
            when (result) {
                is com.kryptx.app.core.model.KryptxResult.Success -> {
                    _hasDuress.value = true
                    activityLogManager?.logEvent("Security", "Configured Duress Vault")
                    onSuccess()
                }
                is com.kryptx.app.core.model.KryptxResult.Error -> {
                    onError(if (result.message.isNotBlank()) result.message else "Failed to configure Duress Vault")
                }
            }
        }
    }

    fun setupDuressPassword(duressPin: String, onSuccess: () -> Unit, onError: (String) -> Unit) {
        val chars = duressPin.toCharArray()
        try {
            setupDuressPassword(chars, onSuccess, onError)
        } finally {
            SecureMemory.wipe(chars)
        }
    }

    fun removeDuressPassword(onComplete: () -> Unit) {
        removeDuressPassword(onComplete = onComplete, onError = null)
    }

    fun removeDuressPassword(onComplete: () -> Unit, onError: ((String) -> Unit)?) {
        viewModelScope.launch {
            when (val result = vaultRepository.removeDuressPassword()) {
                is com.kryptx.app.core.model.KryptxResult.Success -> {
                    _hasDuress.value = false
                    activityLogManager?.logEvent("Security", "Removed Duress Vault")
                    onComplete()
                }
                is com.kryptx.app.core.model.KryptxResult.Error -> {
                    com.kryptx.app.core.security.SecurityLogger.warn(
                        "SettingsViewModel",
                        "Failed to remove duress password: ${result.message}"
                    )
                    onError?.invoke(if (result.message.isNotBlank()) result.message else "Failed to remove Duress Vault")
                }
            }
        }
    }

    fun setupPanicPassword(panicPin: CharArray, onSuccess: () -> Unit, onError: (String) -> Unit) {
        if (panicPin.size < 4) {
            onError("Panic PIN/Password must be at least 4 characters")
            return
        }
        val chars = panicPin.copyOf()
        viewModelScope.launch {
            val result = try {
                vaultRepository.setupPanicPassword(chars)
            } finally {
                SecureMemory.wipe(chars)
            }
            when (result) {
                is com.kryptx.app.core.model.KryptxResult.Success -> {
                    _hasPanic.value = true
                    onSuccess()
                }
                is com.kryptx.app.core.model.KryptxResult.Error -> {
                    onError(if (result.message.isNotBlank()) result.message else "Failed to configure Panic Vault")
                }
            }
        }
    }

    fun setupPanicPassword(panicPin: String, onSuccess: () -> Unit, onError: (String) -> Unit) {
        val chars = panicPin.toCharArray()
        try {
            setupPanicPassword(chars, onSuccess, onError)
        } finally {
            SecureMemory.wipe(chars)
        }
    }

    fun removePanicPassword(onComplete: () -> Unit) {
        removePanicPassword(onComplete = onComplete, onError = null)
    }

    fun removePanicPassword(onComplete: () -> Unit, onError: ((String) -> Unit)?) {
        viewModelScope.launch {
            when (val result = vaultRepository.removePanicPassword()) {
                is com.kryptx.app.core.model.KryptxResult.Success -> {
                    _hasPanic.value = false
                    activityLogManager?.logEvent("Security", "Removed Panic Vault")
                    onComplete()
                }
                is com.kryptx.app.core.model.KryptxResult.Error -> {
                    com.kryptx.app.core.security.SecurityLogger.warn(
                        "SettingsViewModel",
                        "Failed to remove panic password: ${result.message}"
                    )
                    onError?.invoke(if (result.message.isNotBlank()) result.message else "Failed to remove Panic Vault")
                }
            }
        }
    }

    fun changeMasterPassword(
        currentPass: CharArray,
        newPass: CharArray,
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        if (newPass.size < 8) {
            onError("New master password must be at least 8 characters")
            return
        }

        val currChars = currentPass.copyOf()
        val newChars = newPass.copyOf()

        viewModelScope.launch {
            val result = try {
                vaultRepository.changeMasterPassword(currChars, newChars)
            } finally {
                SecureMemory.wipe(currChars)
                SecureMemory.wipe(newChars)
            }

            when (result) {
                is com.kryptx.app.core.model.KryptxResult.Success -> onSuccess()
                is com.kryptx.app.core.model.KryptxResult.Error -> {
                    val message = when (result.type) {
                        com.kryptx.app.core.model.KryptxErrorType.WRONG_PASSWORD -> "Incorrect current master password"
                        com.kryptx.app.core.model.KryptxErrorType.VAULT_LOCKED -> "Vault is locked — please unlock first"
                        else -> "Failed to change master password"
                    }
                    onError(message)
                }
            }
        }
    }

    fun changeMasterPassword(
        currentPass: String,
        newPass: String,
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        val currChars = currentPass.toCharArray()
        val newChars = newPass.toCharArray()
        try {
            changeMasterPassword(currChars, newChars, onSuccess, onError)
        } finally {
            SecureMemory.wipe(currChars)
            SecureMemory.wipe(newChars)
        }
    }

    suspend fun exportEncryptedBackup(password: CharArray): ByteArray? {
        if (password.none { !it.isWhitespace() }) return null
        val chars = password.copyOf()
        return try {
            val result = vaultRepository.exportEncryptedBackup(chars)
            result.getOrNull()?.let { payload ->
                withContext(Dispatchers.Default) {
                    json.encodeToString(EncryptedBackupPayload.serializer(), payload).toByteArray(Charsets.UTF_8)
                }
            }
        } finally {
            SecureMemory.wipe(chars)
        }
    }

    suspend fun exportEncryptedBackup(password: String): ByteArray? {
        val chars = password.toCharArray()
        return try {
            exportEncryptedBackup(chars)
        } finally {
            SecureMemory.wipe(chars)
        }
    }

    suspend fun exportPlaintextCsv(): ByteArray? {
        return try {
            if (!sessionManager.isUnlocked.value) return null
            val items = vaultRepository.getItems().first()
            withContext(Dispatchers.Default) {
                VaultExporter.exportToCsv(items).toByteArray(Charsets.UTF_8)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    suspend fun exportOfflineWebVault(password: CharArray): ByteArray? {
        if (password.none { !it.isWhitespace() }) return null
        val chars = password.copyOf()
        return try {
            if (!sessionManager.isUnlocked.value) return null
            val items = vaultRepository.getItems().first()
            withContext(Dispatchers.Default) {
                com.kryptx.app.core.migration.OfflineWebVaultGenerator.generateOfflineHtml(items, chars)
                    .toByteArray(Charsets.UTF_8)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } finally {
            SecureMemory.wipe(chars)
        }
    }

    suspend fun exportOfflineWebVault(password: String): ByteArray? {
        val chars = password.toCharArray()
        return try {
            exportOfflineWebVault(chars)
        } finally {
            SecureMemory.wipe(chars)
        }
    }

    suspend fun exportSignedPostQuantumArchive(): ByteArray? {
        return try {
            val result = vaultRepository.exportSignedPostQuantumArchive()
            result.getOrNull()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun importText(content: String, password: CharArray?): Int {
        val clean = VaultImporter.cleanContent(content)
        val items = if (clean.startsWith("{")) {
            val root = json.parseToJsonElement(clean) as? JsonObject ?: return 0
            // A malformed or locked encrypted archive must never fall back to a plaintext import.
            if ("ciphertextBase64" in root || "header" in root) {
                if (password == null || password.isEmpty()) return 0
                val payload = json.decodeFromJsonElement<EncryptedBackupPayload>(root)
                return vaultRepository.importEncryptedBackup(payload, password).getOrDefault(0)
            }
            VaultImporter.importJson(root)
        } else {
            VaultImporter.importAutoDetect(content)
        }
        if (items.isEmpty()) return 0
        return vaultRepository.importItems(items).getOrDefault(0)
    }

    private fun runImport(
        password: CharArray?,
        onResult: (Int) -> Unit,
        input: ByteArray? = null,
        operation: suspend (CharArray?) -> Int
    ) {
        val pass = password?.copyOf()
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            var started = false
            val count = try {
                withContext(Dispatchers.Default) {
                    started = true
                    operation(pass)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                0
            } finally {
                if (!started) SecureMemory.wipe(input)
                SecureMemory.wipe(pass)
            }
            if (count > 0) activityLogManager?.logEvent("Backup", "Imported $count items into vault")
            onResult(count)
        }
    }

    fun importContent(content: String, password: CharArray?, onResult: (count: Int) -> Unit) {
        runImport(password, onResult) { pass -> importText(content, pass) }
    }

    fun importContent(content: String, password: String?, onResult: (count: Int) -> Unit) {
        val chars = password?.toCharArray()
        try {
            importContent(content, chars, onResult)
        } finally {
            chars?.let { SecureMemory.wipe(it) }
        }
    }

    /** Takes ownership of the selected file buffer and clears it after decoding. */
    fun importFromBytes(bytes: ByteArray, password: CharArray?, onResult: (count: Int) -> Unit) {
        runImport(password, onResult, bytes) { pass ->
            if (bytes.size >= 4 && bytes[0] == 'K'.code.toByte() && bytes[1] == 'P'.code.toByte() &&
                bytes[2] == 'Q'.code.toByte() && bytes[3] == 'C'.code.toByte()) {
                try {
                    vaultRepository.importSignedPostQuantumArchive(bytes).getOrDefault(0)
                } finally {
                    SecureMemory.wipe(bytes)
                }
            } else {
                val text = try {
                    bytes.decodeToString(throwOnInvalidSequence = true)
                } finally {
                    SecureMemory.wipe(bytes)
                }
                importText(text, pass)
            }
        }
    }

    fun importFromBytes(bytes: ByteArray, password: String?, onResult: (count: Int) -> Unit) {
        val chars = password?.toCharArray()
        try {
            importFromBytes(bytes, chars, onResult)
        } finally {
            chars?.let { SecureMemory.wipe(it) }
        }
    }

    @Deprecated(
        message = "Use two-argument resetVault(onResetComplete, onResetError) to ensure reset failures are handled by callers",
        replaceWith = ReplaceWith("resetVault(onResetComplete, null)")
    )
    fun resetVault(onResetComplete: () -> Unit) {
        resetVault(onResetComplete) { error ->
            com.kryptx.app.core.security.SecurityLogger.warn(
                "SettingsViewModel",
                "Unhandled reset failure in single-argument caller: $error"
            )
        }
    }

    fun resetVault(
        onResetComplete: () -> Unit,
        onResetError: ((String) -> Unit)?
    ) {
        viewModelScope.launch {
            when (val result = vaultRepository.resetVault()) {
                is com.kryptx.app.core.model.KryptxResult.Success -> {
                    preferencesRepository.setOnboardingCompleted(false)
                    onResetComplete()
                }
                is com.kryptx.app.core.model.KryptxResult.Error -> {
                    com.kryptx.app.core.security.SecurityLogger.warn(
                        "SettingsViewModel",
                        "Vault reset encountered cleanup issues: ${result.message}"
                    )
                    onResetError?.invoke(result.message)
                }
            }
        }
    }

    fun getStorageDiagnostics(onResult: (com.kryptx.app.core.database.KryptxDatabaseHelper.DatabaseDiagnostics) -> Unit) {
        viewModelScope.launch {
            val diagnostics = withContext(kotlinx.coroutines.Dispatchers.IO) {
                vaultRepository.getDatabaseDiagnostics()
            }
            onResult(diagnostics)
        }
    }

    fun vacuumVault(onComplete: (Boolean) -> Unit) {
        viewModelScope.launch {
            val result = vaultRepository.vacuumDatabase()
            onComplete(result.isSuccess)
        }
    }
}
