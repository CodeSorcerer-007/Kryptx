package com.kryptx.app.feature.totp

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import com.kryptx.app.core.model.ItemType
import com.kryptx.app.core.model.VaultItem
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
@Config(sdk = [34])
class TotpListScreenComposeTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun emptyStateAndManualAndUriAddDialogsWork() {
        val repo = FakeVaultRepository()
        val clipboard = FakeClipboardSecurityManager()
        val vm = TotpViewModel(repo, clipboard, FakePreferencesRepository())

        compose.setContent {
            TotpListScreen(viewModel = vm)
        }
        compose.waitForIdle()
        compose.onNodeWithText("No 2FA Codes Configured").assertIsDisplayed()

        // Open Add dialog in manual mode and save
        compose.onNodeWithContentDescription("Add 2FA Account").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Add 2FA Account").assertIsDisplayed()
        val manualFields = compose.onAllNodes(hasSetTextAction())
        manualFields[0].performTextInput("GitHub")
        manualFields[1].performTextInput("dev@example.com")
        manualFields[2].performTextInput("JBSWY3DPEHPK3PXP")
        compose.onNodeWithText("Save").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("GitHub").fetchSemanticsNodes().isNotEmpty()
        }

        // Open Add dialog, toggle to OTP URI mode, import URI
        compose.onNodeWithContentDescription("Add 2FA Account").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Paste OTP URI").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        val uriFields = compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes()
        compose.onAllNodes(hasSetTextAction())[uriFields.lastIndex]
            .performTextInput("otpauth://totp/Acme:ops@example.com?secret=JBSWY3DPEHPK3PXP&issuer=Acme")
        compose.onNodeWithText("Save").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Acme").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun populatedListFiltersSortsCopiesOpensOptionsAndRemovesSecret() {
        val repo = FakeVaultRepository()
        val clipboard = FakeClipboardSecurityManager()
        runBlocking {
            repo.saveItem(
                VaultItem(
                    id = "totp-1",
                    title = "GitHub Work",
                    type = ItemType.LOGIN,
                    username = "work@example.com",
                    totpSecret = "JBSWY3DPEHPK3PXP",
                    tags = listOf("work"),
                    isFavorite = true
                )
            )
            repo.saveItem(
                VaultItem(
                    id = "totp-2",
                    title = "Proton Personal",
                    type = ItemType.LOGIN,
                    username = "me@example.com",
                    totpSecret = "KRSXG5CTMVRXEZLU",
                    tags = listOf("personal"),
                    isFavorite = false
                )
            )
        }
        val vm = TotpViewModel(repo, clipboard, FakePreferencesRepository())

        compose.setContent {
            TotpListScreen(viewModel = vm)
        }
        compose.waitForIdle()
        compose.onNodeWithText("2 OF 2 ACCOUNTS").assertExists()

        // Filter chips
        compose.onAllNodesWithText("Favorites")[0].performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("1 OF 2 ACCOUNTS").assertExists()
        compose.onNodeWithText("Work").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("GitHub Work").assertExists()
        compose.onNodeWithText("Personal").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Proton Personal").assertExists()
        compose.onNodeWithText("All").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()

        // Sort radio buttons
        compose.onNodeWithText("Timer").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("A-Z").performSemanticsAction(SemanticsActions.OnClick)

        // Search and clear
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("zzzzz")
        compose.waitForIdle()
        compose.onNodeWithText("No matching 2FA accounts found").assertExists()
        compose.onNodeWithContentDescription("Clear search").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()

        // Copy code via card icon button
        compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Copy 2FA Code"))[0]
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertTrue(clipboard.lastCopiedText?.length == 6)

        // Long click card -> options sheet -> copy secret
        compose.onNodeWithText("GitHub Work").performSemanticsAction(SemanticsActions.OnLongClick)
        compose.waitUntil(3_000) {
            compose.onAllNodesWithText("Copy Secret Key").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Copy Secret Key").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals("JBSWY3DPEHPK3PXP", clipboard.lastCopiedText)

        // Long click card -> remove 2FA secret -> confirm
        compose.onNodeWithText("GitHub Work").performSemanticsAction(SemanticsActions.OnLongClick)
        compose.waitUntil(3_000) {
            compose.onAllNodesWithText("Remove 2FA Secret").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Remove 2FA Secret").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(3_000) {
            compose.onAllNodesWithText("Remove 2FA Secret?").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Remove").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(5_000) {
            runBlocking { repo.getItemById("totp-1")?.totpSecret.isNullOrEmpty() }
        }
    }
}
