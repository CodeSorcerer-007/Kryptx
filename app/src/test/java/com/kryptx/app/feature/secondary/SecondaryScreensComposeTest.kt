package com.kryptx.app.feature.secondary

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.kryptx.app.core.model.IssueSeverity
import com.kryptx.app.core.model.IssueType
import com.kryptx.app.core.model.ItemType
import com.kryptx.app.core.model.SecurityAuditReport
import com.kryptx.app.core.model.SecurityIssue
import com.kryptx.app.core.model.VaultAttachment
import com.kryptx.app.core.model.VaultItem
import com.kryptx.app.fake.FakeClipboardSecurityManager
import com.kryptx.app.fake.FakePreferencesRepository
import com.kryptx.app.fake.FakeVaultRepository
import com.kryptx.app.feature.securitycenter.SecurityCenterViewModel
import com.kryptx.app.feature.securitycenter.SecurityRemediationWizard
import com.kryptx.app.feature.totp.TotpListScreen
import com.kryptx.app.feature.totp.TotpViewModel
import com.kryptx.app.feature.vault.detail.SecureAttachmentViewer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class SecondaryScreensComposeTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun totpListScreenRendersPopulatedAccounts() {
        val repo = FakeVaultRepository()
        runBlocking {
            repo.saveItem(
                VaultItem(
                    id = "totp-1",
                    title = "GitHub 2FA",
                    type = ItemType.LOGIN,
                    username = "octocat",
                    totpSecret = "JBSWY3DPEHPK3PXP",
                    isFavorite = true
                )
            )
            repo.saveItem(
                VaultItem(
                    id = "totp-2",
                    title = "Cloudflare",
                    type = ItemType.LOGIN,
                    username = "admin@example.com",
                    totpSecret = "NB2HI4DTHIXS653XO4"
                )
            )
        }
        val vm = TotpViewModel(repo, FakeClipboardSecurityManager(), FakePreferencesRepository())
        compose.setContent {
            TotpListScreen(viewModel = vm)
        }
        compose.waitForIdle()
        compose.onNodeWithText("GitHub 2FA").assertIsDisplayed()
        compose.onNodeWithText("Cloudflare").assertExists()
    }

    @Test
    fun securityRemediationWizardGuidesThroughWeakAccount() {
        val weakItem = VaultItem(
            id = "weak-1",
            title = "Legacy Forum",
            type = ItemType.LOGIN,
            username = "user",
            password = "123",
            website = "https://forum.example.com"
        )
        val report = SecurityAuditReport(
            overallScore = 40,
            healthGrade = "D",
            compromisedCount = 0,
            weakCount = 1,
            reusedCount = 0,
            oldPasswordCount = 0,
            missing2faCount = 0,
            issues = listOf(
                SecurityIssue(
                    id = "issue-weak-1",
                    itemId = weakItem.id,
                    itemTitle = weakItem.title,
                    itemSubtitle = weakItem.username,
                    severity = IssueSeverity.CRITICAL,
                    type = IssueType.WEAK_PASSWORD,
                    title = "Weak password",
                    description = "Very weak password",
                    recommendation = "Generate a strong unique password"
                )
            )
        )
        val baseRepo = FakeVaultRepository()
        runBlocking { baseRepo.saveItem(weakItem) }
        val repo = object : com.kryptx.app.core.database.VaultRepository by baseRepo {
            override suspend fun computeSecurityAudit(): SecurityAuditReport = report
        }
        val vm = SecurityCenterViewModel(
            vaultRepository = repo,
            clipboardSecurityManager = FakeClipboardSecurityManager(),
            preferencesRepository = FakePreferencesRepository()
        )
        compose.setContent {
            SecurityRemediationWizard(viewModel = vm, onDismiss = {})
        }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Legacy Forum", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Legacy Forum", substring = true).assertIsDisplayed()
    }

    @Test
    fun secureAttachmentViewerRendersTextAndBinaryFallback() {
        val textAtt = VaultAttachment(
            id = "a-txt",
            fileName = "notes.txt",
            mimeType = "text/plain",
            sizeBytes = 12L,
            encryptedFileName = "a-txt.enc",
            createdAt = 1000L
        )
        val binAtt = textAtt.copy(id = "a-bin", fileName = "archive.bin", mimeType = "application/octet-stream")
        val showBin = androidx.compose.runtime.mutableStateOf(false)
        var dismissed = false

        compose.setContent {
            SecureAttachmentViewer(
                attachment = if (showBin.value) binAtt else textAtt,
                data = if (showBin.value) byteArrayOf(0, 1, 2, 3) else "Hello Kryptx".toByteArray(),
                onDismiss = { dismissed = true }
            )
        }
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("notes.txt").fetchSemanticsNodes().isNotEmpty())
        compose.runOnIdle { showBin.value = true }
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("archive.bin").fetchSemanticsNodes().isNotEmpty())
        assertTrue(!dismissed)
    }
}
