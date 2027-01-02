package com.kryptx.app.feature.vault

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import com.kryptx.app.core.model.CustomField
import com.kryptx.app.core.model.ItemType
import com.kryptx.app.core.model.PasswordHistoryEntry
import com.kryptx.app.core.model.VaultAttachment
import com.kryptx.app.core.model.VaultItem
import com.kryptx.app.core.security.VaultSessionManager
import com.kryptx.app.fake.FakeAttachmentManager
import com.kryptx.app.fake.FakeClipboardSecurityManager
import com.kryptx.app.fake.FakePreferencesRepository
import com.kryptx.app.fake.FakeVaultRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class VaultItemDetailScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private fun createViewModel(items: List<VaultItem>): Triple<VaultViewModel, FakeVaultRepository, FakeClipboardSecurityManager> {
        val repo = FakeVaultRepository()
        runBlocking { items.forEach { repo.saveItem(it) } }
        val session = VaultSessionManager()
        val clipboard = FakeClipboardSecurityManager()
        val vm = VaultViewModel(
            vaultRepository = repo,
            sessionManager = session,
            clipboardSecurityManager = clipboard,
            attachmentManager = FakeAttachmentManager(),
            preferencesRepository = FakePreferencesRepository()
        )
        return Triple(vm, repo, clipboard)
    }

    @Test
    fun loginDetailRevealsCopiesRotatesHistoryFocusAndDeletes() {
        val now = System.currentTimeMillis()
        val item = VaultItem(
            id = "login-1",
            title = "GitHub",
            type = ItemType.LOGIN,
            username = "octocat",
            password = "Strong#Password99",
            website = "https://github.com",
            totpSecret = "JBSWY3DPEHPK3PXP",
            notes = "- [ ] Rotate API key\nBackup note line",
            passwordHistory = listOf(PasswordHistoryEntry("OldPass#11", now - 86_400_000L)),
            customFields = listOf(
                CustomField(label = "Org", value = "kryptx", isSecured = false),
                CustomField(label = "Token", value = "tok_secret", isSecured = true)
            ),
            attachments = listOf(
                VaultAttachment(
                    id = "att-1",
                    fileName = "codes.txt",
                    mimeType = "text/plain",
                    sizeBytes = 64L,
                    encryptedFileName = "att-1.enc",
                    createdAt = now
                )
            ),
            expiresAt = now + 5L * 86_400_000L,
            isFavorite = false
        )
        val (vm, repo, clipboard) = createViewModel(listOf(item))
        var editedId: String? = null
        var navigatedBack = false

        compose.setContent {
            VaultItemDetailScreen(
                itemId = item.id,
                viewModel = vm,
                onNavigateBack = { navigatedBack = true },
                onNavigateToEdit = { editedId = it }
            )
        }
        compose.waitForIdle()

        compose.onAllNodes(androidx.compose.ui.test.hasText("GitHub")).fetchSemanticsNodes().isNotEmpty().let { assertTrue(it) }
        compose.onNodeWithText("octocat").assertIsDisplayed()
        compose.onNodeWithText("Expires in", substring = true).assertIsDisplayed()

        // Reveal and copy secret password
        compose.onNodeWithContentDescription("Reveal Password").performScrollTo().performClick()
        compose.onNodeWithText("Strong#Password99").assertIsDisplayed()
        compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Copy Password"))[0].performScrollTo().performClick()
        assertEquals("Strong#Password99", clipboard.lastCopiedText)

        // Bottom CTA copies primary secret
        compose.onNode(androidx.compose.ui.test.hasText("Copy Password") and androidx.compose.ui.test.hasClickAction()).performClick()
        assertEquals("Strong#Password99", clipboard.lastCopiedText)

        // Password history sheet opens, reveals, copies and restores
        compose.onNodeWithText("View Password History (1)").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Reveal").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("OldPass#11", substring = true).assertExists()
        compose.onNodeWithText("Copy").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals("OldPass#11", clipboard.lastCopiedText)
        compose.onNodeWithText("Restore").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()

        // Focus mode toggles on and off
        compose.onNodeWithContentDescription("Enter Focus Mode").performClick()
        compose.onNodeWithText("Focus Mode").assertIsDisplayed()
        compose.onNodeWithContentDescription("Exit Focus Mode").performClick()

        // Favorite toggle and edit callback
        compose.onNodeWithContentDescription("Favorite").performClick()
        compose.waitUntil(5_000) { runBlocking { repo.getItemById(item.id)?.isFavorite == true } }
        compose.onNodeWithContentDescription("Edit Item").performClick()
        assertEquals("login-1", editedId)

        // Delete dialog cancel then confirm
        compose.onNodeWithContentDescription("Delete Item").performClick()
        compose.onNodeWithText("Move to Trash?").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        assertFalse(navigatedBack)

        compose.onNodeWithContentDescription("Delete Item").performClick()
        compose.onNodeWithText("Move to Trash").performClick()
        compose.waitUntil(5_000) { navigatedBack }
        assertTrue(navigatedBack)
    }

    @Test
    fun creditCardPasskeyIdentityWifiApiKeyAndExpiredNoteRender() {
        val expiredAt = System.currentTimeMillis() - 3L * 86_400_000L
        val items = listOf(
            VaultItem(
                id = "card-1", title = "Visa Card", type = ItemType.CREDIT_CARD,
                cardholderName = "Ada Lovelace", cardNumber = "4111222233334444",
                cardExpiry = "12/29", cardCvv = "321", cardPin = "4321",
                expiresAt = expiredAt
            ),
            VaultItem(
                id = "pk-1", title = "GitHub Passkey", type = ItemType.PASSKEY,
                passkeyRpId = "github.com", username = "ada",
                passkeyCredentialId = "cred-xyz", passkeyAlgorithm = "ES256"
            ),
            VaultItem(
                id = "id-1", title = "Passport", type = ItemType.IDENTITY,
                identityFullName = "Ada Lovelace", identityEmail = "ada@example.com",
                identityPhone = "+15551234", identityAddress = "1 Analytical Way",
                identityDob = "1815-12-10", identityIdNumber = "P1234567"
            ),
            VaultItem(
                id = "wifi-1", title = "Home Wi-Fi", type = ItemType.WIFI,
                wifiSsid = "KryptxNet", wifiPassword = "wifi-pass-value",
                wifiSecurityType = "WPA3"
            ),
            VaultItem(
                id = "api-1", title = "Cloud API", type = ItemType.API_KEY,
                apiKey = "ak_12345", apiSecret = "as_67890", apiEndpoint = "https://api.example.com"
            ),
            VaultItem(
                id = "note-1", title = "Recovery Note", type = ItemType.SECURE_NOTE,
                notes = "Offline backup checklist"
            ),
            VaultItem(
                id = "note-empty", title = "Empty Note", type = ItemType.SECURE_NOTE, notes = ""
            ),
            VaultItem(
                id = "custom-1", title = "Bank Acct", type = ItemType.BANK_ACCOUNT,
                customFields = listOf(CustomField(label = "Routing", value = "021000021", isSecured = true))
            ),
            VaultItem(
                id = "custom-empty", title = "Empty Wallet", type = ItemType.CRYPTO_WALLET
            )
        )
        val (vm, _, clipboard) = createViewModel(items)
        val activeId = androidx.compose.runtime.mutableStateOf("card-1")

        compose.setContent {
            VaultItemDetailScreen(
                itemId = activeId.value,
                viewModel = vm,
                onNavigateBack = {},
                onNavigateToEdit = {}
            )
        }
        compose.waitForIdle()
        compose.onNodeWithText("EXPIRED", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Ada Lovelace").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Copy Card Number").performClick()
        assertEquals("4111222233334444", clipboard.lastCopiedText)

        compose.runOnIdle { activeId.value = "pk-1" }
        compose.waitForIdle()
        compose.onNodeWithText("github.com").assertIsDisplayed()
        compose.onNodeWithText("ES256").assertIsDisplayed()

        compose.runOnIdle { activeId.value = "id-1" }
        compose.waitForIdle()
        compose.onNodeWithText("1815-12-10").assertIsDisplayed()

        compose.runOnIdle { activeId.value = "wifi-1" }
        compose.waitForIdle()
        compose.onNodeWithText("KryptxNet").assertIsDisplayed()
        compose.onNodeWithText("Copy Wi-Fi Password").performClick()
        assertEquals("wifi-pass-value", clipboard.lastCopiedText)

        compose.runOnIdle { activeId.value = "api-1" }
        compose.waitForIdle()
        compose.onNodeWithText("https://api.example.com").assertIsDisplayed()
        compose.onNodeWithText("Copy API Key").performClick()
        assertEquals("ak_12345", clipboard.lastCopiedText)

        compose.runOnIdle { activeId.value = "note-1" }
        compose.waitForIdle()
        compose.onNodeWithText("Offline backup checklist").assertIsDisplayed()
        compose.onAllNodes(androidx.compose.ui.test.hasText("Copy Note") and androidx.compose.ui.test.hasClickAction())[0].performScrollTo().performClick()
        assertEquals("Offline backup checklist", clipboard.lastCopiedText)

        compose.runOnIdle { activeId.value = "note-empty" }
        compose.waitForIdle()
        compose.onNodeWithText("No note content yet. Tap Edit to add.").assertIsDisplayed()

        compose.runOnIdle { activeId.value = "custom-1" }
        compose.waitForIdle()
        compose.onNodeWithText("Routing").assertIsDisplayed()

        compose.runOnIdle { activeId.value = "custom-empty" }
        compose.waitForIdle()
        compose.onNodeWithText("No custom fields. Tap Edit to add.").assertIsDisplayed()
    }

    @Test
    fun missingItemNavigatesBackWhenVaultNotEmpty() {
        val (vm, _, _) = createViewModel(listOf(VaultItem(id = "existing", title = "Existing")))
        var navigatedBack = false

        compose.setContent {
            VaultItemDetailScreen(
                itemId = "missing-id",
                viewModel = vm,
                onNavigateBack = { navigatedBack = true },
                onNavigateToEdit = {}
            )
        }
        compose.waitUntil(5_000) { navigatedBack }
        assertTrue(navigatedBack)
    }
}
