package com.kryptx.app.feature.vault

import com.kryptx.app.core.model.ItemType
import com.kryptx.app.core.model.VaultItem
import com.kryptx.app.core.security.VaultSessionManager
import com.kryptx.app.fake.FakeClipboardSecurityManager
import com.kryptx.app.fake.FakeVaultRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VaultViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val testScope = TestScope(testDispatcher)

    private lateinit var fakeVaultRepository: FakeVaultRepository
    private lateinit var sessionManager: VaultSessionManager
    private lateinit var fakeClipboard: FakeClipboardSecurityManager
    private lateinit var viewModel: VaultViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fakeVaultRepository = FakeVaultRepository()
        sessionManager = VaultSessionManager(testScope)
        fakeClipboard = FakeClipboardSecurityManager()
        viewModel = VaultViewModel(fakeVaultRepository, sessionManager, fakeClipboard)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun testSaveAndFilterItems() = runTest(testDispatcher) {
        val item1 = VaultItem(
            id = "1",
            title = "GitHub",
            type = ItemType.LOGIN,
            username = "octocat",
            password = "securePassword123!",
            isFavorite = true
        )
        val item2 = VaultItem(
            id = "2",
            title = "Chase Bank",
            type = ItemType.API_KEY,
            apiKey = "key_123456789"
        )

        viewModel.saveItem(item1) {}
        viewModel.saveItem(item2) {}
        testScheduler.runCurrent()

        // Verify raw items count
        assertEquals(2, viewModel.rawItems.value.size)

        // Filter by category
        viewModel.selectCategory(ItemType.LOGIN)
        testScheduler.runCurrent()
        assertEquals(1, viewModel.filteredItems.value.size)
        assertEquals("GitHub", viewModel.filteredItems.value.first().title)

        // Search query filter
        viewModel.selectCategory(null)
        viewModel.updateSearchQuery("Chase")
        testScheduler.runCurrent()
        assertEquals(1, viewModel.filteredItems.value.size)
        assertEquals("Chase Bank", viewModel.filteredItems.value.first().title)

        // Favorites filter
        assertEquals(1, viewModel.favoriteItems.value.size)
        assertEquals("GitHub", viewModel.favoriteItems.value.first().title)
    }

    @Test
    fun testToggleFavorite() = runTest(testDispatcher) {
        val item = VaultItem(id = "fav_1", title = "Netflix", isFavorite = false)
        viewModel.saveItem(item) {}
        testScheduler.runCurrent()

        viewModel.toggleFavorite("fav_1")
        testScheduler.runCurrent()

        assertTrue(fakeVaultRepository.getItemById("fav_1")?.isFavorite == true)
    }

    @Test
    fun testCopySecretDelegatesToClipboardManager() {
        viewModel.copySecret("Password", "SuperSecretCode99", 30)
        assertEquals("Password", fakeClipboard.lastCopiedLabel)
        assertEquals("SuperSecretCode99", fakeClipboard.lastCopiedText)
        assertEquals(30, fakeClipboard.lastTimeoutSeconds)
    }

    @Test
    fun testDeleteItem() = runTest(testDispatcher) {
        val item = VaultItem(id = "del_1", title = "Obsolete Account")
        viewModel.saveItem(item) {}
        testScheduler.runCurrent()

        var deleted = false
        viewModel.deleteItem("del_1") { deleted = true }
        testScheduler.runCurrent()

        assertTrue(deleted)
        assertEquals(0, viewModel.rawItems.value.size)
    }

    @Test
    fun testDeleteItemWithUndoAndRestore() = runTest(testDispatcher) {
        val item = VaultItem(id = "undo_1", title = "Proton Mail", username = "user@pm.me")
        viewModel.saveItem(item) {}
        testScheduler.runCurrent()
        assertEquals(1, viewModel.rawItems.value.size)

        var deletedItemTitle: String? = null
        viewModel.deleteItemWithUndo("undo_1") { deleted ->
            deletedItemTitle = deleted?.title
        }
        testScheduler.runCurrent()

        assertEquals("Proton Mail", deletedItemTitle)
        assertEquals(0, viewModel.rawItems.value.size)

        var restoredTitle: String? = null
        viewModel.undoLastDelete { restored ->
            restoredTitle = restored.title
        }
        testScheduler.runCurrent()

        assertEquals("Proton Mail", restoredTitle)
        assertEquals(1, viewModel.rawItems.value.size)
        assertEquals("undo_1", viewModel.rawItems.value.first().id)
    }

    @Test
    fun testLockVault() {
        sessionManager.unlock(ByteArray(32) { 1 })
        assertTrue(sessionManager.isUnlocked.value)

        viewModel.lockVault()
        assertFalse(sessionManager.isUnlocked.value)
        assertTrue(fakeClipboard.isCleared)
    }

    @Test
    fun testDashboardCategoryAndTotpCounting() = runTest(testDispatcher) {
        val login1 = VaultItem(id = "1", title = "Google", type = ItemType.LOGIN, totpSecret = "JBSWY3DPEHPK3PXP")
        val login2 = VaultItem(id = "2", title = "GitHub", type = ItemType.LOGIN, totpSecret = "")
        val card = VaultItem(id = "3", title = "Visa", type = ItemType.CREDIT_CARD, cardNumber = "4111222233334444")
        val note = VaultItem(id = "4", title = "Recovery Keys", type = ItemType.SECURE_NOTE, notes = "Secret note text")
        val wifi = VaultItem(id = "5", title = "Home Wi-Fi", type = ItemType.WIFI, wifiSsid = "HomeNet")

        viewModel.saveItem(login1) {}
        viewModel.saveItem(login2) {}
        viewModel.saveItem(card) {}
        viewModel.saveItem(note) {}
        viewModel.saveItem(wifi) {}
        testScheduler.runCurrent()

        val all = viewModel.rawItems.value
        assertEquals(5, all.size)

        val loginsCount = all.count { it.type == ItemType.LOGIN }
        val cardsCount = all.count { it.type == ItemType.CREDIT_CARD }
        val notesCount = all.count { it.type == ItemType.SECURE_NOTE }
        val totpCount = all.count { it.totpSecret.isNotBlank() }

        assertEquals(2, loginsCount)
        assertEquals(1, cardsCount)
        assertEquals(1, notesCount)
        assertEquals(1, totpCount)
    }

    @Test
    fun testSearchFilteringMatchesMultipleFields() = runTest(testDispatcher) {
        val item1 = VaultItem(
            id = "s1",
            title = "Personal Email",
            type = ItemType.LOGIN,
            username = "alice@example.com",
            website = "https://mail.example.com",
            tags = listOf("work", "important")
        )
        val item2 = VaultItem(
            id = "s2",
            title = "Crypto Wallet",
            type = ItemType.CUSTOM,
            notes = "Stored in cold storage vault"
        )

        viewModel.saveItem(item1) {}
        viewModel.saveItem(item2) {}
        testScheduler.runCurrent()

        // Match by username
        viewModel.updateSearchQuery("alice")
        testScheduler.runCurrent()
        assertEquals(1, viewModel.filteredItems.value.size)
        assertEquals("Personal Email", viewModel.filteredItems.value.first().title)

        // Match by tag
        viewModel.updateSearchQuery("important")
        testScheduler.runCurrent()
        assertEquals(1, viewModel.filteredItems.value.size)

        // Match by note content
        viewModel.updateSearchQuery("cold storage")
        testScheduler.runCurrent()
        assertEquals(1, viewModel.filteredItems.value.size)
        assertEquals("Crypto Wallet", viewModel.filteredItems.value.first().title)

        // Clear query
        viewModel.updateSearchQuery("")
        testScheduler.runCurrent()
        assertEquals(2, viewModel.filteredItems.value.size)
    }

    @Test
    fun testStorageRatioMath() {
        val emptyTotal = 0
        val emptyRatio = if (emptyTotal <= 0) 0.05f else (0f / emptyTotal).coerceIn(0.1f, 1f)
        assertEquals(0.05f, emptyRatio, 0.001f)

        val total = 10
        val itemsCount = 3
        val ratio = (itemsCount.toFloat() / total.toFloat()).coerceIn(0.1f, 1f)
        assertEquals(0.3f, ratio, 0.001f)

        val fullCount = 10
        val fullRatio = (fullCount.toFloat() / total.toFloat()).coerceIn(0.1f, 1f)
        assertEquals(1.0f, fullRatio, 0.001f)
    }

    @Test
    fun testExpirationCalculationsOnVaultItem() {
        val now = System.currentTimeMillis()
        val dayMs = 24L * 60L * 60L * 1000L

        val nonExpiredItem = VaultItem(
            title = "Active Pass",
            expiresAt = now + (30L * dayMs)
        )
        assertFalse(nonExpiredItem.isExpired)
        assertTrue((nonExpiredItem.daysUntilExpiration ?: 0) >= 29)

        val expiredItem = VaultItem(
            title = "Old Pass",
            expiresAt = now - (5L * dayMs)
        )
        assertTrue(expiredItem.isExpired)
        assertTrue((expiredItem.daysUntilExpiration ?: 0) <= 0)
    }

    @Test
    fun testVisibleCategoriesAndMinimalistMode() = runTest(testDispatcher) {
        val fakePrefs = com.kryptx.app.fake.FakePreferencesRepository()
        val customVm = VaultViewModel(fakeVaultRepository, sessionManager, fakeClipboard, preferencesRepository = fakePrefs)

        // Default all categories visible
        assertTrue(customVm.visibleCategories.value.contains(ItemType.LOGIN))
        assertTrue(customVm.visibleCategories.value.contains(ItemType.CREDIT_CARD))

        // Toggle minimalist mode
        assertFalse(customVm.isMinimalistMode.value)
        customVm.toggleMinimalistMode()
        testScheduler.runCurrent()
        assertTrue(customVm.isMinimalistMode.value)
    }

    @Test
    fun testMultiSelectAndBatchOperations() = runTest(testDispatcher) {
        val item1 = VaultItem(id = "batch_1", title = "Alpha", isFavorite = false)
        val item2 = VaultItem(id = "batch_2", title = "Beta", isFavorite = false)
        viewModel.saveItem(item1) {}
        viewModel.saveItem(item2) {}
        testScheduler.runCurrent()

        // Selection mode initially false
        assertFalse(viewModel.isSelectionMode.value)
        assertEquals(0, viewModel.selectedItemIds.value.size)

        // Select item 1
        viewModel.toggleSelectItem("batch_1")
        testScheduler.runCurrent()
        assertTrue(viewModel.isSelectionMode.value)
        assertEquals(1, viewModel.selectedItemIds.value.size)
        assertTrue(viewModel.selectedItemIds.value.contains("batch_1"))

        // Select all
        viewModel.selectAllFiltered()
        testScheduler.runCurrent()
        assertEquals(2, viewModel.selectedItemIds.value.size)

        // Batch toggle favorite
        viewModel.batchToggleFavorite()
        testScheduler.runCurrent()
        assertTrue(fakeVaultRepository.getItemById("batch_1")?.isFavorite == true)
        assertTrue(fakeVaultRepository.getItemById("batch_2")?.isFavorite == true)
        assertFalse(viewModel.isSelectionMode.value)

        // Select all and batch move to trash
        viewModel.selectAllFiltered()
        testScheduler.runCurrent()
        var deletedCount = 0
        viewModel.batchMoveToTrash { count -> deletedCount = count }
        testScheduler.runCurrent()
        assertEquals(2, deletedCount)
        assertFalse(viewModel.isSelectionMode.value)
    }

    @Test
    fun testSortOptions() = runTest(testDispatcher) {
        val itemA = VaultItem(id = "sort_a", title = "Amazon", password = "123", createdAt = 1000L, lastUsedAt = 500L)
        val itemZ = VaultItem(id = "sort_z", title = "Zendesk", password = "SuperLongComplexPassword!@#$999", createdAt = 2000L, lastUsedAt = 2000L)
        viewModel.saveItem(itemA) {}
        viewModel.saveItem(itemZ) {}
        testScheduler.runCurrent()

        // Test Alphabetical A-Z
        viewModel.setSortOption(VaultViewModel.SortOption.NAME_ASC)
        testScheduler.runCurrent()
        assertEquals("Amazon", viewModel.filteredItems.value.first().title)

        // Test Alphabetical Z-A
        viewModel.setSortOption(VaultViewModel.SortOption.NAME_DESC)
        testScheduler.runCurrent()
        assertEquals("Zendesk", viewModel.filteredItems.value.first().title)

        // Test Weakest First
        viewModel.setSortOption(VaultViewModel.SortOption.WEAKEST_FIRST)
        testScheduler.runCurrent()
        assertEquals("Amazon", viewModel.filteredItems.value.first().title)

        // Test Newest First
        viewModel.setSortOption(VaultViewModel.SortOption.NEWEST_FIRST)
        testScheduler.runCurrent()
        assertEquals("Zendesk", viewModel.filteredItems.value.first().title)
    }

    @Test
    fun testDefaultLastUsedAtIsZero() {
        val item = VaultItem(title = "Test")
        assertEquals(0L, item.lastUsedAt)
        val created = VaultItem.fromPayload(
            title = "Test Login",
            payload = com.kryptx.app.core.model.VaultPayload.Login("user", "pass")
        )
        assertEquals(0L, created.lastUsedAt)
    }

    @Test
    fun testRapidDeleteWithUndoStack() = runTest(testDispatcher) {
        val item1 = VaultItem(id = "del_1", title = "First")
        val item2 = VaultItem(id = "del_2", title = "Second")
        viewModel.saveItem(item1) {}
        viewModel.saveItem(item2) {}
        testScheduler.runCurrent()

        // Rapid delete item 1 then item 2
        viewModel.deleteItemWithUndo("del_1") {}
        viewModel.deleteItemWithUndo("del_2") {}
        testScheduler.runCurrent()

        assertTrue(fakeVaultRepository.getItemById("del_1")?.isDeleted == true)
        assertTrue(fakeVaultRepository.getItemById("del_2")?.isDeleted == true)

        // First undo should restore item 2 (LIFO stack)
        var restoredItem: VaultItem? = null
        viewModel.undoLastDelete { restoredItem = it }
        testScheduler.runCurrent()
        assertEquals("del_2", restoredItem?.id)
        assertFalse(fakeVaultRepository.getItemById("del_2")?.isDeleted == true)

        // Second undo should restore item 1
        restoredItem = null
        viewModel.undoLastDelete { restoredItem = it }
        testScheduler.runCurrent()
        assertEquals("del_1", restoredItem?.id)
        assertFalse(fakeVaultRepository.getItemById("del_1")?.isDeleted == true)
    }

    @Test
    fun testFavoritesFilterRespectsCategory() = runTest(testDispatcher) {
        val favLogin = VaultItem(id = "fav_log", title = "Login Fav", type = ItemType.LOGIN, isFavorite = true)
        val favCard = VaultItem(id = "fav_card", title = "Card Fav", type = ItemType.CREDIT_CARD, isFavorite = true)
        viewModel.saveItem(favLogin) {}
        viewModel.saveItem(favCard) {}
        testScheduler.runCurrent()

        // When no category selected, all favorites shown
        viewModel.selectCategory(null)
        testScheduler.runCurrent()
        assertEquals(2, viewModel.favoriteItems.value.size)

        // When LOGIN selected, only login favorite shown
        viewModel.selectCategory(ItemType.LOGIN)
        testScheduler.runCurrent()
        assertEquals(1, viewModel.favoriteItems.value.size)
        assertEquals("Login Fav", viewModel.favoriteItems.value.first().title)

        // When CREDIT_CARD selected, only card favorite shown
        viewModel.selectCategory(ItemType.CREDIT_CARD)
        testScheduler.runCurrent()
        assertEquals(1, viewModel.favoriteItems.value.size)
        assertEquals("Card Fav", viewModel.favoriteItems.value.first().title)
    }

    @Test
    fun testCategoryCountsMapping() = runTest(testDispatcher) {
        val item1 = VaultItem(id = "c1", title = "L1", type = ItemType.LOGIN)
        val item2 = VaultItem(id = "c2", title = "L2", type = ItemType.LOGIN)
        val item3 = VaultItem(id = "c3", title = "N1", type = ItemType.SECURE_NOTE)
        viewModel.saveItem(item1) {}
        viewModel.saveItem(item2) {}
        viewModel.saveItem(item3) {}
        testScheduler.runCurrent()

        assertEquals(2, viewModel.categoryCounts.value[ItemType.LOGIN])
        assertEquals(1, viewModel.categoryCounts.value[ItemType.SECURE_NOTE])
    }

    @Test
    fun testSaveItemSuccessAndErrorCallbacks() = runTest(testDispatcher) {
        val item = VaultItem(id = "save_test", title = "Test Save")
        var savedCalled = false
        var errorMsg: String? = null

        // Success case
        fakeVaultRepository.shouldFailSave = false
        viewModel.saveItem(
            item = item,
            onError = { errorMsg = it },
            onSaved = { savedCalled = true }
        )
        testScheduler.runCurrent()

        assertTrue(savedCalled)
        assertEquals(null, errorMsg)

        // Failure case
        savedCalled = false
        errorMsg = null
        fakeVaultRepository.shouldFailSave = true
        viewModel.saveItem(
            item = item,
            onError = { errorMsg = it },
            onSaved = { savedCalled = true }
        )
        testScheduler.runCurrent()

        assertFalse(savedCalled)
        assertEquals("Simulated database write failure", errorMsg)
    }

    @Test
    fun testRecordActivityThrottling() {
        val sessionMgr = VaultSessionManager()
        val key = ByteArray(32) { 1 }
        sessionMgr.unlock(key)
        assertTrue(sessionMgr.isUnlocked.value)

        // Rapidly call recordActivity 10 times in tight loop - should not throw or corrupt state
        for (i in 0 until 10) {
            sessionMgr.recordActivity()
        }
        assertTrue(sessionMgr.isUnlocked.value)
    }

    @Test
    fun testPermanentlyDeleteItemCleansUpAttachments() = runTest(testDispatcher) {
        val fakeAttManager = com.kryptx.app.fake.FakeAttachmentManager()
        val customVm = VaultViewModel(
            vaultRepository = fakeVaultRepository,
            sessionManager = sessionManager,
            clipboardSecurityManager = fakeClipboard,
            attachmentManager = fakeAttManager
        )

        val att1 = com.kryptx.app.core.model.VaultAttachment(
            id = "att_1",
            fileName = "passport.pdf",
            mimeType = "application/pdf",
            sizeBytes = 1024L,
            encryptedFileName = "att_1.enc",
            createdAt = 1000L
        )
        val item = VaultItem(
            id = "item_with_att",
            title = "Item with Attachment",
            attachments = listOf(att1)
        )
        customVm.saveItem(item) {}
        testScheduler.runCurrent()

        var deletedCalled = false
        customVm.permanentlyDeleteItem("item_with_att") {
            deletedCalled = true
        }
        testScheduler.runCurrent()

        assertTrue(deletedCalled)
        assertEquals(1, fakeAttManager.deletedAttachments.size)
        assertEquals("att_1", fakeAttManager.deletedAttachments[0].id)
    }

    @Test
    fun testEmptyTrashCleansUpAttachments() = runTest(testDispatcher) {
        val fakeAttManager = com.kryptx.app.fake.FakeAttachmentManager()
        val customVm = VaultViewModel(
            vaultRepository = fakeVaultRepository,
            sessionManager = sessionManager,
            clipboardSecurityManager = fakeClipboard,
            attachmentManager = fakeAttManager
        )

        val att = com.kryptx.app.core.model.VaultAttachment(
            id = "trash_att_1",
            fileName = "id_card.png",
            mimeType = "image/png",
            sizeBytes = 2048L,
            encryptedFileName = "trash_att_1.enc",
            createdAt = 1000L
        )
        val item = VaultItem(
            id = "trashed_item",
            title = "Trashed Item",
            attachments = listOf(att),
            deletedAt = System.currentTimeMillis()
        )
        fakeVaultRepository.saveItem(item)
        testScheduler.runCurrent()

        var emptiedCount = 0
        customVm.emptyTrash { count ->
            emptiedCount = count
        }
        testScheduler.runCurrent()

        assertEquals(1, emptiedCount)
        assertEquals(1, fakeAttManager.deletedAttachments.size)
        assertEquals("trash_att_1", fakeAttManager.deletedAttachments[0].id)
    }

    @Test
    fun testAutoLockClearsSearchQueryAndSelection() = runTest(testDispatcher) {
        viewModel.updateSearchQuery("secret key")
        viewModel.toggleSelectItem("item_1")
        testScheduler.runCurrent()

        assertEquals("secret key", viewModel.searchQuery.value)
        assertEquals(setOf("item_1"), viewModel.selectedItemIds.value)

        sessionManager.lock()
        testScheduler.runCurrent()

        assertEquals("", viewModel.searchQuery.value)
        assertEquals(emptySet<String>(), viewModel.selectedItemIds.value)
    }

    private fun mockAutofillApp(): com.kryptx.app.KryptxApplication {
        val app = org.mockito.Mockito.mock(com.kryptx.app.KryptxApplication::class.java)
        val logManager = org.mockito.Mockito.mock(com.kryptx.app.core.security.ActivityLogManager::class.java)
        org.mockito.Mockito.`when`(app.activityLogManager).thenReturn(logManager)
        org.mockito.Mockito.`when`(app.hasPendingAutofill()).thenAnswer {
            com.kryptx.app.core.security.AutofillStagingManager.hasPending()
        }
        org.mockito.Mockito.`when`(app.pollPendingAutofill()).thenAnswer {
            com.kryptx.app.core.security.AutofillStagingManager.pollNext()
        }
        org.mockito.Mockito.`when`(app.peekPendingAutofill()).thenAnswer {
            com.kryptx.app.core.security.AutofillStagingManager.peekNext()
        }
        val dummyEntry = org.mockito.Mockito.mock(com.kryptx.app.core.security.AutofillStagingManager.PendingEntry::class.java)
        org.mockito.Mockito.`when`(app.removePendingAutofill(org.mockito.ArgumentMatchers.any(com.kryptx.app.core.security.AutofillStagingManager.PendingEntry::class.java) ?: dummyEntry)).thenAnswer { inv ->
            com.kryptx.app.core.security.AutofillStagingManager.remove(inv.getArgument(0))
        }
        org.mockito.Mockito.doAnswer { inv ->
            com.kryptx.app.core.security.AutofillStagingManager.stage(inv.getArgument(0))
            null
        }.`when`(app).stagePendingAutofill(org.mockito.ArgumentMatchers.any(VaultItem::class.java) ?: VaultItem(title = ""))
        return app
    }

    @Test
    fun testPendingAutofillSurvivesFailedReadAndRetriesOnce() = kotlinx.coroutines.runBlocking {
        com.kryptx.app.core.security.AutofillStagingManager.clear()
        val alice = VaultItem(id = "alice-1", title = "Example", type = ItemType.LOGIN, username = "alice", password = "oldAlicePassword", website = "https://example.com")
        val bob = VaultItem(id = "bob-1", title = "Example", type = ItemType.LOGIN, username = "bob", password = "oldBobPassword", website = "https://example.com")
        val pending = VaultItem(id = "pending-1", title = "Example", type = ItemType.LOGIN, username = "alice", password = "newAlicePassword", website = "https://example.com")

        val baseRepo = FakeVaultRepository().apply {
            saveItem(alice)
            saveItem(bob)
        }
        var failRead = true
        val savedIds = mutableListOf<String>()
        val repo = object : com.kryptx.app.core.database.VaultRepository by baseRepo {
            override fun getItems(): kotlinx.coroutines.flow.Flow<List<VaultItem>> = kotlinx.coroutines.flow.flow {
                if (failRead) throw IllegalStateException("Simulated read failure")
                emit(baseRepo.getItems().first())
            }

            override suspend fun saveItem(item: VaultItem): com.kryptx.app.core.model.KryptxResult<Unit> {
                savedIds.add(item.id)
                return baseRepo.saveItem(item)
            }
        }
        val localSession = VaultSessionManager(testScope)
        val localVm = VaultViewModel(repo, localSession, fakeClipboard)
        val app = mockAutofillApp()

        com.kryptx.app.core.security.AutofillStagingManager.stage(pending)
        localSession.unlock(ByteArray(32) { 1 })

        localVm.checkAndSavePendingAutofill(app)
        // Wait for Dispatchers.IO work to complete
        kotlinx.coroutines.delay(250)

        assertTrue("Pending autofill must remain queued after failed read", com.kryptx.app.core.security.AutofillStagingManager.hasPending())
        assertTrue("Nothing should be saved after failed read", savedIds.isEmpty())

        // Retry with healthy read
        failRead = false
        localVm.checkAndSavePendingAutofill(app)
        val deadline = System.currentTimeMillis() + 2000L
        while (com.kryptx.app.core.security.AutofillStagingManager.hasPending() && System.currentTimeMillis() < deadline) {
            kotlinx.coroutines.delay(20)
        }

        assertFalse("Pending autofill must be drained after successful save", com.kryptx.app.core.security.AutofillStagingManager.hasPending())
        assertEquals(listOf("alice-1"), savedIds)
        assertEquals("newAlicePassword", baseRepo.getItemById("alice-1")?.password)
        assertEquals("oldBobPassword", baseRepo.getItemById("bob-1")?.password)
        com.kryptx.app.core.security.AutofillStagingManager.clear()
    }

    @Test
    fun testPendingAutofillNeverSavedInDecoySession() = kotlinx.coroutines.runBlocking {
        com.kryptx.app.core.security.AutofillStagingManager.clear()
        val pending = VaultItem(id = "pending-decoy", title = "Example", type = ItemType.LOGIN, username = "alice", password = "secretPassword", website = "https://example.com")
        val savedIds = mutableListOf<String>()
        val repo = object : com.kryptx.app.core.database.VaultRepository by fakeVaultRepository {
            override suspend fun saveItem(item: VaultItem): com.kryptx.app.core.model.KryptxResult<Unit> {
                savedIds.add(item.id)
                return fakeVaultRepository.saveItem(item)
            }
        }
        val localSession = VaultSessionManager(testScope)
        val localVm = VaultViewModel(repo, localSession, fakeClipboard)
        val app = mockAutofillApp()

        com.kryptx.app.core.security.AutofillStagingManager.stage(pending)
        localSession.unlock(ByteArray(32) { 2 }, isDecoy = true)

        localVm.checkAndSavePendingAutofill(app)
        kotlinx.coroutines.delay(200)

        assertTrue("Decoy session must leave pending autofill queued", com.kryptx.app.core.security.AutofillStagingManager.hasPending())
        assertTrue("Decoy session must never save pending login", savedIds.isEmpty())
        com.kryptx.app.core.security.AutofillStagingManager.clear()
    }

    @Test
    fun testPendingAutofillSurvivesCancelledSaveAndRetriesOnce() = runTest(testDispatcher) {
        com.kryptx.app.core.security.AutofillStagingManager.clear()
        val alice = VaultItem(id = "alice-cancel", title = "Example", type = ItemType.LOGIN, username = "alice", password = "oldAlicePassword", website = "https://example.com")
        val bob = VaultItem(id = "bob-cancel", title = "Example", type = ItemType.LOGIN, username = "bob", password = "oldBobPassword", website = "https://example.com")
        val pending = VaultItem(id = "pending-cancel", title = "Example", type = ItemType.LOGIN, username = "alice", password = "newAlicePassword", website = "https://example.com")

        val baseRepo = FakeVaultRepository().apply {
            saveItem(alice)
            saveItem(bob)
        }
        val saveStarted = kotlinx.coroutines.CompletableDeferred<Unit>()
        var blockSave = true
        val savedIds = mutableListOf<String>()
        val repo = object : com.kryptx.app.core.database.VaultRepository by baseRepo {
            override suspend fun saveItem(item: VaultItem): com.kryptx.app.core.model.KryptxResult<Unit> {
                if (blockSave) {
                    saveStarted.complete(Unit)
                    kotlinx.coroutines.awaitCancellation()
                }
                savedIds.add(item.id)
                return baseRepo.saveItem(item)
            }
        }
        val localSession = VaultSessionManager(testScope)
        val localVm = VaultViewModel(repo, localSession, fakeClipboard, ioDispatcher = testDispatcher)
        localSession.unlock(ByteArray(32) { 3 })
        com.kryptx.app.core.security.AutofillStagingManager.stage(pending)

        val saveJob = launch {
            localVm.drainPendingAutofill(
                peekNext = com.kryptx.app.core.security.AutofillStagingManager::peekNext,
                removeEntry = com.kryptx.app.core.security.AutofillStagingManager::remove
            )
        }
        saveStarted.await()
        saveJob.cancel()
        saveJob.join()

        assertTrue("Cancelled save must leave entry queued", com.kryptx.app.core.security.AutofillStagingManager.hasPending())
        assertTrue("No confirmed save should have happened before cancel", savedIds.isEmpty())

        blockSave = false
        var savedNotifications = 0
        localVm.drainPendingAutofill(
            peekNext = com.kryptx.app.core.security.AutofillStagingManager::peekNext,
            removeEntry = com.kryptx.app.core.security.AutofillStagingManager::remove,
            onSaved = { savedNotifications++ }
        )
        // Second call must be a no-op so the account is saved once.
        localVm.drainPendingAutofill(
            peekNext = com.kryptx.app.core.security.AutofillStagingManager::peekNext,
            removeEntry = com.kryptx.app.core.security.AutofillStagingManager::remove,
            onSaved = { savedNotifications++ }
        )

        assertFalse(com.kryptx.app.core.security.AutofillStagingManager.hasPending())
        assertEquals(listOf("alice-cancel"), savedIds)
        assertEquals(1, savedNotifications)
        assertEquals("newAlicePassword", baseRepo.getItemById("alice-cancel")?.password)
        assertEquals("oldBobPassword", baseRepo.getItemById("bob-cancel")?.password)
        com.kryptx.app.core.security.AutofillStagingManager.clear()
    }

    @Test
    fun testPendingAutofillSurvivesSaveErrorExceptionAndSessionSwitchToDecoy() = runTest(testDispatcher) {
        com.kryptx.app.core.security.AutofillStagingManager.clear()
        val alice = VaultItem(id = "alice-err", title = "Example", type = ItemType.LOGIN, username = "alice", password = "old", website = "https://example.com")
        val pending = VaultItem(id = "pending-err", title = "Example", type = ItemType.LOGIN, username = "alice", password = "updated", website = "https://example.com")

        val baseRepo = FakeVaultRepository().apply { saveItem(alice) }
        val localSession = VaultSessionManager(testScope)
        var mode = "error"
        val savedIds = mutableListOf<String>()
        val repo = object : com.kryptx.app.core.database.VaultRepository by baseRepo {
            override fun getItems(): kotlinx.coroutines.flow.Flow<List<VaultItem>> = kotlinx.coroutines.flow.flow {
                val items = baseRepo.getItems().first()
                if (mode == "switch_decoy") {
                    localSession.unlock(ByteArray(32) { 9 }, isDecoy = true)
                }
                emit(items)
            }

            override suspend fun saveItem(item: VaultItem): com.kryptx.app.core.model.KryptxResult<Unit> {
                return when (mode) {
                    "error" -> com.kryptx.app.core.model.KryptxResult.Error(
                        com.kryptx.app.core.model.KryptxErrorType.DATABASE_ERROR,
                        "write failed"
                    )
                    "throw" -> throw IllegalStateException("disk error")
                    else -> {
                        savedIds.add(item.id)
                        baseRepo.saveItem(item)
                    }
                }
            }
        }
        val localVm = VaultViewModel(repo, localSession, fakeClipboard, ioDispatcher = testDispatcher)
        localSession.unlock(ByteArray(32) { 4 })
        com.kryptx.app.core.security.AutofillStagingManager.stage(pending)

        // Returned error
        localVm.drainPendingAutofill(
            com.kryptx.app.core.security.AutofillStagingManager::peekNext,
            com.kryptx.app.core.security.AutofillStagingManager::remove
        )
        assertTrue(com.kryptx.app.core.security.AutofillStagingManager.hasPending())

        // Thrown exception
        mode = "throw"
        localVm.drainPendingAutofill(
            com.kryptx.app.core.security.AutofillStagingManager::peekNext,
            com.kryptx.app.core.security.AutofillStagingManager::remove
        )
        assertTrue(com.kryptx.app.core.security.AutofillStagingManager.hasPending())

        // Switches to decoy mid-read
        mode = "switch_decoy"
        localVm.drainPendingAutofill(
            com.kryptx.app.core.security.AutofillStagingManager::peekNext,
            com.kryptx.app.core.security.AutofillStagingManager::remove
        )
        assertTrue(com.kryptx.app.core.security.AutofillStagingManager.hasPending())
        assertTrue(savedIds.isEmpty())

        // Healthy real vault retry
        mode = "ok"
        localSession.unlock(ByteArray(32) { 4 }, isDecoy = false)
        localVm.drainPendingAutofill(
            com.kryptx.app.core.security.AutofillStagingManager::peekNext,
            com.kryptx.app.core.security.AutofillStagingManager::remove
        )
        assertFalse(com.kryptx.app.core.security.AutofillStagingManager.hasPending())
        assertEquals(listOf("alice-err"), savedIds)
        assertEquals("updated", baseRepo.getItemById("alice-err")?.password)
        com.kryptx.app.core.security.AutofillStagingManager.clear()
    }
}


