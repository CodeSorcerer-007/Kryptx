package com.kryptx.app.feature.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.kryptx.app.core.security.VaultSessionManager
import com.kryptx.app.fake.FakePreferencesRepository
import com.kryptx.app.fake.FakeVaultRepository
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BackupExportScreenTest {
    @get:Rule val compose = createComposeRule()

    @Before
    fun showBackupScreen() {
        val model = SettingsViewModel(FakePreferencesRepository(), FakeVaultRepository(), VaultSessionManager())
        compose.setContent { BackupExportScreen(viewModel = model, onNavigateBack = {}) }
    }

    @Test
    fun encryptedExportRequiresInputAndClearsItOnDismissal() {
        val open = compose.onNodeWithText("Export Encrypted Vault")
        open.performScrollTo().performClick()
        compose.onNodeWithText("Export").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextInput("   ")
        compose.onNodeWithText("Export").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextInput("sample passphrase")
        compose.onNodeWithText("Export").assertIsEnabled()
        compose.onNodeWithText("Cancel").performClick()
        open.performScrollTo().performClick()
        compose.onNodeWithText("Export").assertIsNotEnabled()
    }

    @Test
    fun plaintextExportWarnsBeforeOpeningTheDocumentPicker() {
        compose.onNode(hasText("Export Plaintext CSV") and hasClickAction()).performScrollTo().performClick()
        compose.onNodeWithText("Anyone with the file can read them", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("I Understand, Export CSV").assertDoesNotExist()
    }
}
