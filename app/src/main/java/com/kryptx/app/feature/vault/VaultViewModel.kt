package com.kryptx.app.feature.vault

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kryptx.app.core.crypto.EntropyCalculator
import com.kryptx.app.core.database.VaultRepository
import com.kryptx.app.core.model.ItemType
import com.kryptx.app.core.model.SearchQueryParser
import com.kryptx.app.core.model.SecurityAuditReport
import com.kryptx.app.core.model.VaultItem
import com.kryptx.app.core.security.ActivityLogManager
import com.kryptx.app.core.security.IClipboardSecurityManager
import com.kryptx.app.core.security.VaultSessionManager
import com.kryptx.app.feature.autofill.loginToUpdate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class VaultViewModel(
    private val vaultRepository: VaultRepository,
    private val sessionManager: VaultSessionManager,
    private val clipboardSecurityManager: IClipboardSecurityManager,
    private val attachmentManager: com.kryptx.app.core.security.IAttachmentManager? = null,
    private val preferencesRepository: com.kryptx.app.core.database.IPreferencesRepository? = null,
    private val activityLogManager: ActivityLogManager? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : ViewModel() {

    // Lazy-cached fallback for when attachmentManager is not injected (e.g. in tests).
    // Using a lazy instance prevents creating a new AttachmentManager on every single call,
    // which would break the single-instance guarantee and waste resources.
    @Volatile private var _fallbackAttachmentManager: com.kryptx.app.core.security.IAttachmentManager? = null
    private fun resolveAttachmentManager(context: android.content.Context): com.kryptx.app.core.security.IAttachmentManager {
        return attachmentManager ?: (_fallbackAttachmentManager ?: synchronized(this) {
            _fallbackAttachmentManager ?: com.kryptx.app.core.security.AttachmentManager(context, sessionManager)
                .also { _fallbackAttachmentManager = it }
        })
    }

    enum class SortOption(val label: String) {
        RECENTLY_USED("Recent"),
        NAME_ASC("A–Z"),
        NAME_DESC("Z–A"),
        WEAKEST_FIRST("Weakest"),
        NEWEST_FIRST("Newest")
    }

    private val _selectedCategory = MutableStateFlow<ItemType?>(null)
    val selectedCategory: StateFlow<ItemType?> = _selectedCategory.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _sortOption = MutableStateFlow(SortOption.RECENTLY_USED)
    val sortOption: StateFlow<SortOption> = _sortOption.asStateFlow()

    private val _selectedItemIds = MutableStateFlow<Set<String>>(emptySet())
    val selectedItemIds: StateFlow<Set<String>> = _selectedItemIds.asStateFlow()

    val isSelectionMode: StateFlow<Boolean> = _selectedItemIds
        .map { it.isNotEmpty() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _securityReport = MutableStateFlow<SecurityAuditReport?>(null)
    val securityReport: StateFlow<SecurityAuditReport?> = _securityReport.asStateFlow()

    val rawItems: StateFlow<List<VaultItem>> = vaultRepository.getItems()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    // Pre-computed entropy cache keyed by "id:password" — avoids re-running regex-heavy
    // EntropyCalculator.analyze() for every item on every recomposition when sorting by strength.
    private val _entropyCache = mutableMapOf<String, Double>()

    val trashItems: StateFlow<List<VaultItem>> = vaultRepository.getTrashItems()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val isMinimalistMode: StateFlow<Boolean> = preferencesRepository?.minimalistDashboardMode
        ?: MutableStateFlow(false).asStateFlow()

    val clipboardTimeout: StateFlow<Int> = preferencesRepository?.clipboardTimeout
        ?: MutableStateFlow(30).asStateFlow()

    val autofillNudgeDismissed: StateFlow<Boolean> = preferencesRepository?.autofillNudgeDismissed
        ?: MutableStateFlow(false).asStateFlow()

    fun dismissAutofillNudge() {
        preferencesRepository?.setAutofillNudgeDismissed(true)
    }

    private val pendingAutofillMutex = Mutex()

    fun checkAndSavePendingAutofill(app: com.kryptx.app.KryptxApplication) {
        if (!app.hasPendingAutofill()) return
        viewModelScope.launch(ioDispatcher) {
            drainPendingAutofill(
                peekNext = app::peekPendingAutofill,
                removeEntry = app::removePendingAutofill,
                onSaved = { app.activityLogManager.logEvent("Autofill", "Saved pending login") }
            )
        }
    }

    internal suspend fun drainPendingAutofill(
        peekNext: () -> com.kryptx.app.core.security.AutofillStagingManager.PendingEntry?,
        removeEntry: (com.kryptx.app.core.security.AutofillStagingManager.PendingEntry) -> Boolean,
        onSaved: () -> Unit = {}
    ) {
        pendingAutofillMutex.withLock {
            try {
                while (sessionManager.isUnlocked.value && !sessionManager.isDecoy.value) {
                    val entry = peekNext() ?: break
                    val pending = entry.item
                    val items = vaultRepository.getItems().first()
                    if (!sessionManager.isUnlocked.value || sessionManager.isDecoy.value) break
                    val match = loginToUpdate(items, pending.website, pending.username)
                    val now = System.currentTimeMillis()
                    val item = match?.copy(
                        password = pending.password,
                        updatedAt = now,
                        lastUsedAt = now
                    ) ?: pending
                    if (!sessionManager.isUnlocked.value || sessionManager.isDecoy.value) break
                    if (vaultRepository.saveItem(item).isError) break
                    removeEntry(entry)
                    onSaved()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                com.kryptx.app.core.security.SecurityLogger.error("VaultViewModel", "Failed to commit pending autofill item", e)
            }
        }
    }

    val isBiometricsEnabled: StateFlow<Boolean> = preferencesRepository?.biometricEnabled
        ?: MutableStateFlow(false).asStateFlow()

    private val _biometricNudgeDismissed = MutableStateFlow(false)
    val biometricNudgeDismissed: StateFlow<Boolean> = _biometricNudgeDismissed.asStateFlow()

    fun dismissBiometricNudge() {
        _biometricNudgeDismissed.value = true
    }

    val categoryCounts: StateFlow<Map<ItemType, Int>> = rawItems.map { items ->
        items.groupingBy { it.type }.eachCount()
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    val totpCount: StateFlow<Int> = rawItems.map { items ->
        items.count { it.totpSecret.isNotBlank() }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    val visibleCategories: StateFlow<Set<ItemType>> = if (preferencesRepository != null) {
        combine(preferencesRepository.visibleCategories, isMinimalistMode, rawItems) { names, minimalist, items ->
            val nonZeroTypes = items.map { it.type }.toSet()
            val parsed = names.mapNotNull { name ->
                try { ItemType.valueOf(name) } catch (_: Exception) { null }
            }.toSet()
            if (minimalist) {
                parsed.filter { it in nonZeroTypes || it == ItemType.LOGIN }.toSet()
            } else {
                parsed.ifEmpty { ItemType.entries.toSet() }
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, ItemType.entries.toSet())
    } else {
        MutableStateFlow(ItemType.entries.toSet()).asStateFlow()
    }

    val filteredItems: StateFlow<List<VaultItem>> = combine(
        rawItems,
        _selectedCategory,
        _searchQuery,
        _sortOption
    ) { items, category, query, sort ->
        // Compute entropy lazily only when sorting by WEAKEST_FIRST
        if (sort == SortOption.WEAKEST_FIRST) {
            synchronized(_entropyCache) {
                items.forEach { item ->
                    val cacheKey = "${item.id}_${item.password.hashCode()}"
                    if (item.password.isNotBlank() && !_entropyCache.containsKey(cacheKey)) {
                        _entropyCache[cacheKey] = EntropyCalculator.analyze(item.password).entropyBits
                    }
                }
            }
        }

        var list = items
        if (category != null) {
            list = list.filter { it.type == category }
        }
        if (query.isNotBlank()) {
            list = SearchQueryParser.filter(list, query)
        }
        when (sort) {
            SortOption.RECENTLY_USED -> list.sortedByDescending { it.lastUsedAt.takeIf { t -> t > 0 } ?: it.updatedAt }
            SortOption.NAME_ASC -> list.sortedBy { it.title.lowercase() }
            SortOption.NAME_DESC -> list.sortedByDescending { it.title.lowercase() }
            // Use pre-computed cache — O(1) lookup instead of analyze() per item per recomposition
            SortOption.WEAKEST_FIRST -> list.sortedBy { item ->
                if (item.password.isBlank()) 0.0
                else synchronized(_entropyCache) { _entropyCache["${item.id}_${item.password.hashCode()}"] ?: 0.0 }
            }
            SortOption.NEWEST_FIRST -> list.sortedByDescending { it.createdAt }
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val favoriteItems: StateFlow<List<VaultItem>> = rawItems.combine(_selectedCategory) { items, category ->
        items.filter { it.isFavorite && (category == null || it.type == category) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    init {
        refreshSecurityReport()
    }

    fun setSortOption(option: SortOption) {
        _sortOption.value = option
    }

    fun toggleSelectItem(itemId: String) {
        _selectedItemIds.value = _selectedItemIds.value.toMutableSet().apply {
            if (contains(itemId)) remove(itemId) else add(itemId)
        }
    }

    fun selectAllFiltered() {
        val allFilteredIds = filteredItems.value.map { it.id }.toSet()
        _selectedItemIds.value = allFilteredIds
    }

    fun clearSelection() {
        _selectedItemIds.value = emptySet()
    }

    fun batchMoveToTrash(onCompleted: (Int) -> Unit) {
        val idsToDelete = _selectedItemIds.value.toList()
        if (idsToDelete.isEmpty()) return

        viewModelScope.launch {
            var count = 0
            for (id in idsToDelete) {
                val item = vaultRepository.getItemById(id)
                if (vaultRepository.moveToTrash(id).isSuccess) {
                    if (item != null) {
                        synchronized(_deletedItemStack) {
                            _deletedItemStack.addFirst(item)
                        }
                    }
                    count++
                }
            }
            clearSelection()
            refreshSecurityReport()
            activityLogManager?.logEvent("Security", "Moved $count items to trash")
            onCompleted(count)
        }
    }

    fun batchToggleFavorite() {
        val ids = _selectedItemIds.value.toList()
        if (ids.isEmpty()) return

        viewModelScope.launch {
            for (id in ids) {
                vaultRepository.toggleFavorite(id)
            }
            clearSelection()
        }
    }

    fun refreshSecurityReport() {
        viewModelScope.launch {
            _securityReport.value = vaultRepository.computeSecurityAudit()
        }
    }

    fun selectCategory(category: ItemType?) {
        _selectedCategory.value = category
    }

    fun toggleMinimalistMode() {
        preferencesRepository?.setMinimalistDashboardMode(!isMinimalistMode.value)
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun toggleFavorite(itemId: String) {
        viewModelScope.launch {
            vaultRepository.toggleFavorite(itemId)
        }
    }

    fun copySecret(label: String, secret: String, timeoutSeconds: Int = clipboardTimeout.value) {
        clipboardSecurityManager.copySensitiveText(label, secret, timeoutSeconds)
    }

    fun recordUsage(itemId: String) {
        viewModelScope.launch {
            vaultRepository.recordItemUsage(itemId)
        }
    }

    companion object {
        private const val MAX_UNDO_STACK_SIZE = 30
    }

    private val _deletedItemStack = ArrayDeque<VaultItem>()

    private val lockListener = {
        synchronized(_deletedItemStack) {
            _deletedItemStack.clear()
        }
        synchronized(_entropyCache) { _entropyCache.clear() }
        _selectedItemIds.value = emptySet()
        _securityReport.value = null
        _searchQuery.value = ""
    }

    init {
        sessionManager.addLockListener(lockListener)
    }

    fun deleteItem(itemId: String, onDeleted: () -> Unit) {
        viewModelScope.launch {
            val item = vaultRepository.getItemById(itemId)
            if (vaultRepository.moveToTrash(itemId).isSuccess) {
                if (item != null) {
                    synchronized(_deletedItemStack) {
                        if (_deletedItemStack.size >= MAX_UNDO_STACK_SIZE) {
                            _deletedItemStack.removeLast()
                        }
                        _deletedItemStack.addFirst(item)
                    }
                }
                _selectedItemIds.value = _selectedItemIds.value - itemId
                activityLogManager?.logEvent("Security", "Item '${item?.title}' moved to trash")
                refreshSecurityReport()
                onDeleted()
            }
        }
    }

    fun deleteItemWithUndo(itemId: String, onDeleted: (VaultItem?) -> Unit) {
        viewModelScope.launch {
            val item = vaultRepository.getItemById(itemId)
            if (vaultRepository.moveToTrash(itemId).isSuccess) {
                if (item != null) {
                    synchronized(_deletedItemStack) {
                        if (_deletedItemStack.size >= MAX_UNDO_STACK_SIZE) {
                            _deletedItemStack.removeLast()
                        }
                        _deletedItemStack.addFirst(item)
                    }
                }
                _selectedItemIds.value = _selectedItemIds.value - itemId
                refreshSecurityReport()
                onDeleted(item)
            }
        }
    }

    fun undoLastDelete(onRestored: ((VaultItem) -> Unit)? = null) {
        val itemToRestore = synchronized(_deletedItemStack) {
            _deletedItemStack.removeFirstOrNull()
        } ?: return
        viewModelScope.launch {
            if (vaultRepository.restoreFromTrash(itemToRestore.id).isSuccess) {
                refreshSecurityReport()
                onRestored?.invoke(itemToRestore)
            }
        }
    }

    fun restoreItem(itemId: String, onRestored: (() -> Unit)? = null) {
        viewModelScope.launch {
            if (vaultRepository.restoreFromTrash(itemId).isSuccess) {
                refreshSecurityReport()
                onRestored?.invoke()
            }
        }
    }

    fun permanentlyDeleteItem(itemId: String, onDeleted: (() -> Unit)? = null) {
        viewModelScope.launch {
            val item = vaultRepository.getItemById(itemId)
            if (vaultRepository.deleteItem(itemId).isSuccess) {
                if (item != null && item.attachments.isNotEmpty() && attachmentManager != null) {
                    item.attachments.forEach { att ->
                        try {
                            attachmentManager.deleteAttachment(att)
                        } catch (_: Throwable) {}
                    }
                }
                _selectedItemIds.value = _selectedItemIds.value - itemId
                activityLogManager?.logEvent("Security", "Item permanently deleted")
                refreshSecurityReport()
                onDeleted?.invoke()
            }
        }
    }

    fun emptyTrash(onEmptied: ((Int) -> Unit)? = null) {
        viewModelScope.launch {
            val itemsInTrash = trashItems.value
            val result = vaultRepository.emptyTrash()
            if (result is com.kryptx.app.core.model.KryptxResult.Success) {
                if (attachmentManager != null && itemsInTrash.isNotEmpty()) {
                    itemsInTrash.forEach { item ->
                        item.attachments.forEach { att ->
                            try {
                                attachmentManager.deleteAttachment(att)
                            } catch (_: Throwable) {}
                        }
                    }
                }
                refreshSecurityReport()
                onEmptied?.invoke(result.data)
            }
        }
    }

    fun saveItem(
        item: VaultItem,
        onError: ((String) -> Unit)? = null,
        onSaved: () -> Unit = {}
    ) {
        viewModelScope.launch {
            val result = vaultRepository.saveItem(item)
            if (result.isSuccess) {
                activityLogManager?.logEvent("Security", "Saved item '${item.title}'")
                refreshSecurityReport()
                onSaved()
            } else {
                val errorMsg = (result as? com.kryptx.app.core.model.KryptxResult.Error)?.message
                    ?: "Failed to save item to database"
                onError?.invoke(errorMsg)
            }
        }
    }

    fun rotatePassword(item: VaultItem, onRotated: (com.kryptx.app.core.security.PasswordRotationHelper.RotationResult) -> Unit) {
        viewModelScope.launch {
            val result = com.kryptx.app.core.security.PasswordRotationHelper.rotatePassword(
                item = item,
                vaultRepository = vaultRepository,
                clipboardManager = clipboardSecurityManager
            )
            refreshSecurityReport()
            onRotated(result)
        }
    }

    suspend fun saveAttachment(
        context: android.content.Context,
        uri: android.net.Uri,
        fileName: String,
        mimeType: String
    ): com.kryptx.app.core.model.VaultAttachment? {
        return resolveAttachmentManager(context).saveAttachmentFromUri(context, uri, fileName, mimeType)
    }

    suspend fun loadDecryptedAttachment(
        context: android.content.Context,
        attachment: com.kryptx.app.core.model.VaultAttachment
    ): ByteArray? {
        return resolveAttachmentManager(context).loadDecryptedAttachment(attachment)
    }

    suspend fun deleteAttachment(
        context: android.content.Context,
        attachment: com.kryptx.app.core.model.VaultAttachment
    ): Boolean {
        return resolveAttachmentManager(context).deleteAttachment(attachment)
    }

    fun cleanupAttachments(context: android.content.Context, attachments: List<com.kryptx.app.core.model.VaultAttachment>) {
        viewModelScope.launch {
            attachments.forEach { deleteAttachment(context, it) }
        }
    }

    fun lockVault() {
        activityLogManager?.logEvent("Lock", "Vault locked")
        sessionManager.lock()
        clipboardSecurityManager.clearNow()
    }

    override fun onCleared() {
        super.onCleared()
        sessionManager.removeLockListener(lockListener)
        synchronized(_deletedItemStack) {
            _deletedItemStack.clear()
        }
        synchronized(_entropyCache) {
            _entropyCache.clear()
        }
    }
}
