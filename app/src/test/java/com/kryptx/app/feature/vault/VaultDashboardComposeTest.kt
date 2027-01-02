package com.kryptx.app.feature.vault

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.kryptx.app.core.model.ItemType
import com.kryptx.app.core.model.VaultItem
import com.kryptx.app.core.security.VaultSessionManager
import com.kryptx.app.fake.FakeClipboardSecurityManager
import com.kryptx.app.fake.FakePreferencesRepository
import com.kryptx.app.fake.FakeVaultRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class VaultDashboardComposeTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun emptyDashboardShowsHeroAndNavigatesToAdd() {
        val repo = FakeVaultRepository()
        val vm = VaultViewModel(
            vaultRepository = repo,
            sessionManager = VaultSessionManager(),
            clipboardSecurityManager = FakeClipboardSecurityManager(),
            preferencesRepository = FakePreferencesRepository()
        )
        var added = false

        compose.setContent {
            VaultDashboardScreen(
                viewModel = vm,
                onNavigateToItemDetail = {},
                onNavigateToEditItem = {},
                onNavigateToAddItem = { added = true },
                onNavigateToSecurityCenter = {},
                onNavigateToSearch = {}
            )
        }
        compose.waitForIdle()
        compose.onNodeWithText("Add Your First Password").performClick()
        assertTrue(added)
    }

    @Test
    fun populatedDashboardDisplaysFavoritesCategoriesAndSelection() {
        val repo = FakeVaultRepository()
        val login = VaultItem(
            id = "d-1",
            title = "Proton Mail",
            type = ItemType.LOGIN,
            username = "alice@proton.me",
            password = "123",
            website = "https://proton.me",
            totpSecret = "JBSWY3DPEHPK3PXP",
            isFavorite = true
        )
        val card = VaultItem(
            id = "d-2",
            title = "Travel Card",
            type = ItemType.CREDIT_CARD,
            cardholderName = "Alice",
            cardNumber = "4111222233334444"
        )
        val note = VaultItem(
            id = "d-3",
            title = "Safe Combo",
            type = ItemType.SECURE_NOTE,
            notes = "Check ledger"
        )
        runBlocking {
            repo.saveItem(login)
            repo.saveItem(card)
            repo.saveItem(note)
        }
        val vm = VaultViewModel(
            vaultRepository = repo,
            sessionManager = VaultSessionManager(),
            clipboardSecurityManager = FakeClipboardSecurityManager(),
            preferencesRepository = FakePreferencesRepository()
        )
        var openedItem: String? = null

        compose.setContent {
            VaultDashboardScreen(
                viewModel = vm,
                onNavigateToItemDetail = { openedItem = it },
                onNavigateToEditItem = {},
                onNavigateToAddItem = {},
                onNavigateToSecurityCenter = {},
                onNavigateToSearch = {}
            )
        }
        compose.waitForIdle()
        assertTrue(compose.onAllNodes(androidx.compose.ui.test.hasText("Proton Mail")).fetchSemanticsNodes().isNotEmpty())
        assertTrue(
            compose.onAllNodes(androidx.compose.ui.test.hasText("Travel Card")).fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodes(androidx.compose.ui.test.hasText("Safe Combo")).fetchSemanticsNodes().isNotEmpty()
        )

        // Tap item to navigate to detail
        compose.onAllNodes(androidx.compose.ui.test.hasText("Proton Mail"))[0].performClick()
        assertEquals("d-1", openedItem)

        // Selection mode top bar
        compose.runOnIdle { vm.toggleSelectItem("d-1") }
        compose.waitForIdle()
        compose.onNodeWithText("1 Selected").assertIsDisplayed()
        compose.onNodeWithContentDescription("Cancel Selection").performClick()
        compose.waitForIdle()
        assertTrue(vm.selectedItemIds.value.isEmpty())
    }

    @Test
    fun inspectorPaneRendersSelectedAndEmptyStates() {
        val repo = FakeVaultRepository()
        val item = VaultItem(
            id = "insp-1",
            title = "GitHub Enterprise",
            type = ItemType.LOGIN,
            username = "dev@company.com",
            password = "Strong#Password42",
            website = "https://github.com",
            totpSecret = "JBSWY3DPEHPK3PXP"
        )
        runBlocking { repo.saveItem(item) }
        val clipboard = FakeClipboardSecurityManager()
        val vm = VaultViewModel(
            vaultRepository = repo,
            sessionManager = VaultSessionManager(),
            clipboardSecurityManager = clipboard,
            preferencesRepository = FakePreferencesRepository()
        )
        val activeItem = androidx.compose.runtime.mutableStateOf<VaultItem?>(item)
        val snackbar = androidx.compose.material3.SnackbarHostState()
        var closed = false
        var editedId: String? = null

        compose.setContent {
            VaultInspectorPane(
                selectedItem = activeItem.value,
                totalItemsCount = 1,
                favoritesCount = 0,
                totpCount = 1,
                securityReport = null,
                viewModel = vm,
                snackbarHostState = snackbar,
                onNavigateToEdit = { editedId = it },
                onNavigateToAddItem = {},
                onNavigateToSecurityCenter = {},
                onDeselectItem = { closed = true }
            )
        }
        compose.waitForIdle()
        compose.onNodeWithText("GitHub Enterprise").assertIsDisplayed()
        compose.runOnIdle { activeItem.value = null }
        compose.waitForIdle()
        // Empty telemetry pane renders shield hero without crashing
        compose.onNodeWithContentDescription("Zero-Knowledge Vault").assertExists()
    }
}
