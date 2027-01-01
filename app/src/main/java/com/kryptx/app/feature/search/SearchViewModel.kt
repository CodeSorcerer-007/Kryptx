package com.kryptx.app.feature.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kryptx.app.core.crypto.EntropyCalculator
import com.kryptx.app.core.database.IPreferencesRepository
import com.kryptx.app.core.database.VaultRepository
import com.kryptx.app.core.model.ItemType
import com.kryptx.app.core.model.SearchQueryParser
import com.kryptx.app.core.model.VaultItem
import com.kryptx.app.core.security.IClipboardSecurityManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SearchViewModel(
    private val vaultRepository: VaultRepository,
    private val clipboardSecurityManager: IClipboardSecurityManager,
    private val preferencesRepository: IPreferencesRepository? = null
) : ViewModel() {

    val clipboardTimeout: StateFlow<Int> = preferencesRepository?.clipboardTimeout
        ?: MutableStateFlow(30).asStateFlow()

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _selectedFilter = MutableStateFlow<String?>(null)
    val selectedFilter: StateFlow<String?> = _selectedFilter.asStateFlow()

    private val _isSearching = MutableStateFlow(false)
    val isSearching: StateFlow<Boolean> = _isSearching.asStateFlow()

    @OptIn(kotlinx.coroutines.FlowPreview::class)
    val searchResults: StateFlow<List<VaultItem>> = combine(
        vaultRepository.getItems(),
        _query.debounce(300),
        _selectedFilter
    ) { items, queryText, filter ->
        if (items.isEmpty()) return@combine emptyList()
        if (queryText.isBlank() && filter == null) return@combine items

        val parsed = queryText.takeIf { it.isNotBlank() }?.let(SearchQueryParser::parse)
        val candidateIds = parsed?.textTokens?.takeIf { it.isNotEmpty() }?.let {
            vaultRepository.queryByBlindIndex(it.joinToString(" "))
        }
        val type = ItemType.entries.firstOrNull { it.name == filter }
        items.filter { item ->
            // Check cheap conditions before matching text or estimating password strength.
            if (candidateIds != null && item.id !in candidateIds) return@filter false
            if (type != null && item.type != type) return@filter false
            if (filter == "FAVORITES" && !item.isFavorite) return@filter false
            if (parsed != null && !SearchQueryParser.matches(item, parsed)) return@filter false
            if (filter != "WEAK") return@filter true
            if (item.type != ItemType.LOGIN || item.password.isBlank()) return@filter false
            val strength = EntropyCalculator.analyze(item.password).strength
            strength == EntropyCalculator.StrengthScore.VERY_WEAK ||
                strength == EntropyCalculator.StrengthScore.WEAK
        }
    }
    .onEach { _isSearching.value = false }
    .flowOn(kotlinx.coroutines.Dispatchers.Default)
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), emptyList())

    fun onQueryChanged(newQuery: String) {
        if (_query.value != newQuery) {
            _isSearching.value = true
        }
        _query.value = newQuery
    }

    fun selectFilter(filter: String?) {
        _isSearching.value = true
        _selectedFilter.value = if (_selectedFilter.value == filter) null else filter
    }

    fun copySecret(label: String, secret: String, timeoutSeconds: Int = clipboardTimeout.value) {
        clipboardSecurityManager.copySensitiveText(label, secret, timeoutSeconds)
    }

    fun toggleFavorite(itemId: String) {
        viewModelScope.launch {
            vaultRepository.toggleFavorite(itemId)
        }
    }
}
