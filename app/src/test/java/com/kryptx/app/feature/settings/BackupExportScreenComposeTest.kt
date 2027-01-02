package com.kryptx.app.feature.settings

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.kryptx.app.core.security.VaultSessionManager
import com.kryptx.app.fake.FakePreferencesRepository
import com.kryptx.app.fake.FakeVaultRepository
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupExportScreenComposeTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun backupExportDialogsAndShamirCardsFlow() {
        val prefs = FakePreferencesRepository()
        val repo = FakeVaultRepository()
        val session = VaultSessionManager()
        val vm = SettingsViewModel(prefs, repo, session)
        val payload = "kryptx://recovery?vault=test&salt=abc&kdf=argon2id"
        val sharesA = vm.splitRecoveryPayloadIntoShards(payload, 2, 3)
        val sharesB = vm.splitRecoveryPayloadIntoShards(payload, 2, 3)

        compose.setContent {
            BackupExportScreen(viewModel = vm, onNavigateBack = {})
        }
        compose.waitForIdle()
        compose.onNodeWithText("Backup & Migration").assertExists()

        // Encrypted export dialog
        compose.onNodeWithText("Export Encrypted Vault").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Set Export Passphrase").assertExists()
        compose.onNodeWithText("Cancel").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()

        // Offline HTML export dialog
        compose.onNodeWithText("Export Offline Web Vault (.html)").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Offline Web Vault Companion").assertExists()
        compose.onNodeWithText("Cancel").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()

        // Plaintext CSV warning dialog
        compose.onNode(
            androidx.compose.ui.test.hasText("Export Plaintext CSV") and androidx.compose.ui.test.hasClickAction()
        ).performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("CRITICAL SECURITY WARNING").assertExists()
        compose.onNodeWithText("Cancel").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()

        // Shamir split dialog scheme selectors
        compose.onNodeWithText("Print cards").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Create recovery cards").assertExists()
        compose.onAllNodesWithText("Select")[0].performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Cancel").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()

        // Shamir restore dialog: blank, invalid, valid #1, duplicate, wrong run, valid #2, reconstruct
        compose.onNodeWithText("Read cards").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Add card").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Enter a card token").assertExists()

        val input = compose.onAllNodes(hasSetTextAction())[0]
        input.performTextInput("NOT-A-VALID-TOKEN")
        compose.onNodeWithText("Add card").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Invalid card token", substring = true).assertExists()

        // Reopen cleanly to clear field
        compose.onNodeWithText("Close").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Read cards").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()

        // Enter card 1 from run A
        compose.onAllNodes(hasSetTextAction())[0].performTextInput(sharesA[0].toEncodedString())
        compose.onNodeWithText("Add card").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()

        // Duplicate card 1 rejected
        compose.onAllNodes(hasSetTextAction())[0].performTextInput(sharesA[0].toEncodedString())
        compose.onNodeWithText("Add card").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("already added", substring = true).assertExists()

        // Clear and add card from run B (mismatched print run rejected)
        compose.onNodeWithText("Close").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Read cards").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onAllNodes(hasSetTextAction())[0].performTextInput(sharesA[0].toEncodedString())
        compose.onNodeWithText("Add card").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onAllNodes(hasSetTextAction())[0].performTextInput(sharesB[1].toEncodedString())
        compose.onNodeWithText("Add card").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Use cards from the same recovery kit.").assertExists()

        // Fresh reconstruct with 2 matching cards from run A
        compose.onNodeWithText("Close").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Read cards").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onAllNodes(hasSetTextAction())[0].performTextInput(sharesA[0].toEncodedString())
        compose.onNodeWithText("Add card").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onAllNodes(hasSetTextAction())[0].performTextInput(sharesA[1].toEncodedString())
        compose.onNodeWithText("Add card").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Reconstruct Token").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(3_000) {
            compose.onAllNodesWithText("Setup details reconstructed").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(compose.onAllNodesWithText(payload, substring = true).fetchSemanticsNodes().isNotEmpty())
        compose.onNodeWithText("Done").performSemanticsAction(SemanticsActions.OnClick)
    }
}
