package com.kryptx.app.feature.search

import com.kryptx.app.core.model.ItemType
import com.kryptx.app.core.model.VaultItem
import com.kryptx.app.fake.FakeClipboardSecurityManager
import com.kryptx.app.fake.FakeVaultRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {

    private lateinit var fakeVaultRepository: FakeVaultRepository
    private lateinit var fakeClipboard: FakeClipboardSecurityManager
    private lateinit var viewModel: SearchViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        fakeVaultRepository = FakeVaultRepository()
        fakeClipboard = FakeClipboardSecurityManager()
        viewModel = SearchViewModel(fakeVaultRepository, fakeClipboard)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private suspend fun <T> kotlinx.coroutines.flow.StateFlow<T>.awaitValue(timeoutMs: Long = 3000L, condition: (T) -> Boolean): T {
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < timeoutMs) {
            if (condition(value)) return value
            kotlinx.coroutines.delay(20)
        }
        return value
    }

    @Test
    fun testSearchQueryMatching() = kotlinx.coroutines.runBlocking {
        val job = launch(kotlinx.coroutines.Dispatchers.Unconfined) { viewModel.searchResults.collect { } }
        val item1 = VaultItem(id = "1", title = "ProtonMail", username = "kryptx@proton.me", website = "https://proton.me")
        val item2 = VaultItem(id = "2", title = "DigitalOcean", apiKey = "do_token_xyz")

        fakeVaultRepository.saveItem(item1)
        fakeVaultRepository.saveItem(item2)
        viewModel.searchResults.awaitValue { it.size == 2 }

        viewModel.onQueryChanged("proton")
        val protonResults = viewModel.searchResults.awaitValue { it.size == 1 && it.first().title == "ProtonMail" }
        assertEquals(1, protonResults.size)
        assertEquals("ProtonMail", protonResults.first().title)

        viewModel.onQueryChanged("ocean")
        val oceanResults = viewModel.searchResults.awaitValue { it.size == 1 && it.first().title == "DigitalOcean" }
        assertEquals(1, oceanResults.size)
        assertEquals("DigitalOcean", oceanResults.first().title)

        viewModel.onQueryChanged("")
        val allResults = viewModel.searchResults.awaitValue { it.size == 2 }
        assertEquals(2, allResults.size)
        
        job.cancel()
    }

    @Test
    fun testWeakFilterMatching() = kotlinx.coroutines.runBlocking {
        val job = launch(kotlinx.coroutines.Dispatchers.Unconfined) { viewModel.searchResults.collect { } }
        val strongItem = VaultItem(id = "1", title = "Strong", type = ItemType.LOGIN, password = "K9#xP!2QmZ8@vL4&")
        val weakItem = VaultItem(id = "2", title = "Weak", type = ItemType.LOGIN, password = "123")

        fakeVaultRepository.saveItem(strongItem)
        fakeVaultRepository.saveItem(weakItem)
        viewModel.searchResults.awaitValue { it.size == 2 }

        viewModel.selectFilter("WEAK")
        val weakResults = viewModel.searchResults.awaitValue { it.size == 1 && it.first().title == "Weak" }

        assertEquals(1, weakResults.size)
        assertEquals("Weak", weakResults.first().title)
        
        job.cancel()
    }

    @Test
    fun testCopySecret() {
        viewModel.copySecret("Email", "test@kryptx.app")
        assertEquals("Email", fakeClipboard.lastCopiedLabel)
        assertEquals("test@kryptx.app", fakeClipboard.lastCopiedText)
    }

    @Test
    fun testSelectFilterSetsIsSearching() {
        viewModel.selectFilter("FAVORITES")
        assertEquals(true, viewModel.isSearching.value)
    }

    @Test
    fun testIndexedSearchAgreesWithFullSearchAndExcludesSecrets() = kotlinx.coroutines.runBlocking {
        val job = launch(kotlinx.coroutines.Dispatchers.Unconfined) { viewModel.searchResults.collect { } }
        val longPrefix = "a".repeat(520)
        val afterLimitWord = "uniquetokenafter512"
        val digitalOcean = VaultItem(
            id = "do_1",
            title = "DigitalOcean",
            type = ItemType.LOGIN,
            username = "ops@example.com",
            password = "HiddenSecretPassword999",
            customFields = listOf(
                com.kryptx.app.core.model.CustomField(
                    label = "Recovery Code",
                    value = "TopSecretCustomValue888",
                    isSecured = true
                )
            )
        )
        val longNoteItem = VaultItem(
            id = "note_1",
            title = "Server Runbook",
            type = ItemType.SECURE_NOTE,
            notes = "$longPrefix $afterLimitWord"
        )
        fakeVaultRepository.saveItem(digitalOcean)
        fakeVaultRepository.saveItem(longNoteItem)

        // Simulate HmacSearchIndex behavior: only word prefixes and first 512 chars of notes are indexed.
        val indexedTokens = mapOf(
            "do_1" to setOf("dig", "digi", "digit", "digita", "digital", "digitalocean", "ops", "example", "com", "recovery", "code"),
            "note_1" to setOf("ser", "serv", "serve", "server", "run", "runb", "runbo", "runboo", "runbook")
        )
        val simulatedIndex: (String) -> Set<String> = { q ->
            val words = q.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length >= 3 }
            indexedTokens.filterValues { tokens -> words.all { w -> w in tokens } }.keys
        }

        val queries = listOf("ocean", afterLimitWord, "HiddenSecretPassword999", "TopSecretCustomValue888")

        // Index unavailable
        fakeVaultRepository.blindIndexProvider = null
        val fullResults = mutableMapOf<String, List<String>>()
        for (q in queries) {
            viewModel.onQueryChanged(q)
            val expected = if (q == "ocean") listOf("do_1")
            else if (q == afterLimitWord) listOf("note_1")
            else emptyList()
            val results = viewModel.searchResults.awaitValue { it.map(VaultItem::id) == expected }
            fullResults[q] = results.map(VaultItem::id)
        }
        assertEquals(listOf("do_1"), fullResults["ocean"])
        assertEquals(listOf("note_1"), fullResults[afterLimitWord])
        assertEquals(emptyList<String>(), fullResults["HiddenSecretPassword999"])
        assertEquals(emptyList<String>(), fullResults["TopSecretCustomValue888"])

        // Index enabled
        fakeVaultRepository.blindIndexProvider = simulatedIndex
        val indexedResults = mutableMapOf<String, List<String>>()
        for (q in queries) {
            viewModel.onQueryChanged(q)
            // Wait for debounce window and emission to settle.
            kotlinx.coroutines.delay(450)
            indexedResults[q] = viewModel.searchResults.value.map(VaultItem::id)
        }
        assertEquals(fullResults, indexedResults)
        job.cancel()
    }
}
