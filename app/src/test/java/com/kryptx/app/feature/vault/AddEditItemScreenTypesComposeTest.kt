package com.kryptx.app.feature.vault

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.kryptx.app.core.model.ItemType
import com.kryptx.app.core.model.VaultItem
import com.kryptx.app.core.security.ActivityLogManager
import com.kryptx.app.core.security.VaultSessionManager
import com.kryptx.app.fake.FakeAttachmentManager
import com.kryptx.app.fake.FakeClipboardSecurityManager
import com.kryptx.app.fake.FakePreferencesRepository
import com.kryptx.app.fake.FakeVaultRepository
import com.kryptx.app.feature.vault.editor.AddEditViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AddEditItemScreenTypesComposeTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun switchingAllItemTypesAddingCustomFieldAndSavingWorks() {
        val repo = FakeVaultRepository()
        val session = VaultSessionManager().apply { unlock(ByteArray(32) { 1 }) }
        val vaultVm = VaultViewModel(repo, session, FakeClipboardSecurityManager(), FakeAttachmentManager(), FakePreferencesRepository())
        val editVm = AddEditViewModel(repo, session, FakeAttachmentManager(), mock(ActivityLogManager::class.java))
        var navigatedBack = false

        compose.setContent {
            AddEditItemScreen(
                itemId = null,
                viewModel = vaultVm,
                onNavigateBack = { navigatedBack = true },
                customAddEditViewModel = editVm
            )
        }
        compose.waitForIdle()

        // Cycle through all item types to cover every form branch and ItemEditorState subtype
        ItemType.entries.forEach { type ->
            compose.onNodeWithContentDescription("Select type: ${type.displayName}")
                .performScrollTo()
                .performSemanticsAction(SemanticsActions.OnClick)
            compose.waitForIdle()
            if (type == ItemType.SECURE_NOTE) {
                compose.onNodeWithText("Checklist").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
                compose.waitForIdle()
            }
        }

        // Switch back to Login, fill title/username/password, add custom field, set expiration, save
        compose.onNodeWithContentDescription("Select type: Login")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("GitLab Prod")
        compose.onNodeWithText("Add Field").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("90 Days").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Save to Vault").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(5_000) { navigatedBack }

        val items = runBlocking { repo.getItems().first() }
        assertTrue(items.any { it.title == "GitLab Prod" && it.rotationIntervalDays == 90 })
    }

    @Test
    fun editMissingItemShowsNotFoundState() {
        val repo = FakeVaultRepository()
        runBlocking { repo.saveItem(VaultItem(id = "e-1", title = "Existing", type = ItemType.LOGIN)) }
        val session = VaultSessionManager().apply { unlock(ByteArray(32) { 1 }) }
        val vaultVm = VaultViewModel(repo, session, FakeClipboardSecurityManager(), FakeAttachmentManager(), FakePreferencesRepository())
        val editVm = AddEditViewModel(repo, session, FakeAttachmentManager(), mock(ActivityLogManager::class.java))
        var backed = false

        compose.setContent {
            AddEditItemScreen(
                itemId = "does-not-exist",
                viewModel = vaultVm,
                onNavigateBack = { backed = true },
                customAddEditViewModel = editVm
            )
        }
        compose.waitForIdle()
        compose.onNodeWithText("Item not found").assertExists()
        compose.onNodeWithText("Go Back").performSemanticsAction(SemanticsActions.OnClick)
        assertTrue(backed)
    }

    @Test
    fun editExistingItemLoadsAndPreservesType() {
        val repo = FakeVaultRepository()
        runBlocking {
            repo.saveItem(
                VaultItem(
                    id = "card-edit",
                    title = "Corp Card",
                    type = ItemType.CREDIT_CARD,
                    cardholderName = "Ada",
                    cardNumber = "4111222233334444",
                    cardExpiry = "12/30",
                    cardCvv = "123"
                )
            )
        }
        val session = VaultSessionManager().apply { unlock(ByteArray(32) { 1 }) }
        val vaultVm = VaultViewModel(repo, session, FakeClipboardSecurityManager(), FakeAttachmentManager(), FakePreferencesRepository())
        val editVm = AddEditViewModel(repo, session, FakeAttachmentManager(), mock(ActivityLogManager::class.java))

        compose.setContent {
            AddEditItemScreen(
                itemId = "card-edit",
                viewModel = vaultVm,
                onNavigateBack = {},
                customAddEditViewModel = editVm
            )
        }
        compose.waitForIdle()
        compose.onNodeWithText("Edit Item").assertExists()
        assertEquals(ItemType.CREDIT_CARD, editVm.editorState.value?.itemType)
        assertTrue(compose.onAllNodesWithText("Corp Card").fetchSemanticsNodes().isNotEmpty())
    }
}
