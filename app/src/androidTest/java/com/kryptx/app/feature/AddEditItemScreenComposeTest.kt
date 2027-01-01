package com.kryptx.app.feature

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kryptx.app.core.database.KryptxDatabaseHelper
import com.kryptx.app.core.model.VaultItem
import com.kryptx.app.core.security.ActivityLogManager
import com.kryptx.app.core.security.AttachmentManager
import com.kryptx.app.feature.vault.editor.AddEditViewModel
import kotlinx.coroutines.runBlocking
import com.kryptx.app.core.security.VaultSessionManager
import com.kryptx.app.fake.FakeClipboardSecurityManager
import com.kryptx.app.fake.FakePreferencesRepository
import com.kryptx.app.fake.FakeVaultRepository
import com.kryptx.app.feature.vault.AddEditItemScreen
import com.kryptx.app.feature.vault.VaultViewModel
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AddEditItemScreenComposeTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var fakeVaultRepository: FakeVaultRepository
    private lateinit var fakePreferencesRepository: FakePreferencesRepository
    private lateinit var sessionManager: VaultSessionManager
    private lateinit var clipboardManager: FakeClipboardSecurityManager
    private lateinit var viewModel: VaultViewModel
    private lateinit var editor: AddEditViewModel

    @Before
    fun setup() {
        fakeVaultRepository = FakeVaultRepository()
        fakePreferencesRepository = FakePreferencesRepository()
        sessionManager = VaultSessionManager()
        clipboardManager = FakeClipboardSecurityManager()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        editor = AddEditViewModel(
            fakeVaultRepository, sessionManager, AttachmentManager(context, sessionManager),
            ActivityLogManager(KryptxDatabaseHelper(context, "editor_test.db")).apply { cancel() }
        )
        viewModel = VaultViewModel(
            vaultRepository = fakeVaultRepository,
            sessionManager = sessionManager,
            clipboardSecurityManager = clipboardManager,
            preferencesRepository = fakePreferencesRepository
        )
    }

    @Test
    fun testAddEditScreenDisplaysFormInputs() {
        composeTestRule.setContent {
            AddEditItemScreen(
                itemId = null,
                viewModel = viewModel,
                customAddEditViewModel = editor,
                onNavigateBack = {}
            )
        }

        composeTestRule.onNodeWithTag("add_edit_item_screen").assertIsDisplayed()
        composeTestRule.onNodeWithTag("item_title_field").assertIsDisplayed()
        composeTestRule.onNodeWithTag("item_type_pill_login").assertIsDisplayed()
        composeTestRule.onNodeWithTag("item_type_pill_credit_card").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("save_vault_item_button").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun testEmptyTitleShowsValidationError() {
        composeTestRule.setContent {
            AddEditItemScreen(
                itemId = null,
                viewModel = viewModel,
                customAddEditViewModel = editor,
                onNavigateBack = {}
            )
        }

        composeTestRule.onNodeWithTag("save_vault_item_button").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("add_edit_error_message").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun testValidItemSaveTriggersNavigateBack() {
        var navigatedBack = false
        composeTestRule.setContent {
            AddEditItemScreen(
                itemId = null,
                viewModel = viewModel,
                customAddEditViewModel = editor,
                onNavigateBack = { navigatedBack = true }
            )
        }

        composeTestRule.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("item_title_field"))).performTextInput("Proton Mail Account")
        composeTestRule.onNodeWithTag("save_vault_item_button").performScrollTo().performClick()

        composeTestRule.waitUntil(5_000) { navigatedBack }
        assertTrue("Navigate back callback should be invoked on save", navigatedBack)
    }

    @Test
    fun existingItemLoadsAfterFirstComposition() {
        composeTestRule.setContent {
            AddEditItemScreen(
                itemId = "late", viewModel = viewModel,
                customAddEditViewModel = editor, onNavigateBack = {}
            )
        }
        composeTestRule.waitForIdle()
        runBlocking { fakeVaultRepository.saveItem(VaultItem(id = "late", title = "Saved title")) }
        composeTestRule.waitUntil(5_000) { editor.editorState.value?.title?.value == "Saved title" }
        composeTestRule.onNodeWithTag("item_title_field").assertIsDisplayed()
    }
}
