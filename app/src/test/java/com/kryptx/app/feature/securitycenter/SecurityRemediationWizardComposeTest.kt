package com.kryptx.app.feature.securitycenter

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import com.kryptx.app.core.model.ItemType
import com.kryptx.app.core.model.VaultItem
import com.kryptx.app.fake.FakeClipboardSecurityManager
import com.kryptx.app.fake.FakePreferencesRepository
import com.kryptx.app.fake.FakeVaultRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SecurityRemediationWizardComposeTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun wizardShowsAllSecureWhenNoWeakItems() {
        val repo = FakeVaultRepository()
        runBlocking {
            repo.saveItem(
                VaultItem(
                    id = "strong-1",
                    title = "Strong Site",
                    type = ItemType.LOGIN,
                    username = "user@example.com",
                    password = "X!9kL#2mP$7qR@4vZ&8n"
                )
            )
        }
        val vm = SecurityCenterViewModel(repo, FakeClipboardSecurityManager(), null, FakePreferencesRepository())
        var dismissed = false

        compose.setContent {
            SecurityRemediationWizard(viewModel = vm, onDismiss = { dismissed = true })
        }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("All Passwords Secure!").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Done").performSemanticsAction(SemanticsActions.OnClick)
        assertTrue(dismissed)
    }

    @Test
    fun wizardCopiesRegeneratesCommitsAndSkipsWeakItems() {
        val clipboard = FakeClipboardSecurityManager()
        val baseRepo = FakeVaultRepository()
        val weak1 = VaultItem(
            id = "weak-1",
            title = "Old Forum",
            type = ItemType.LOGIN,
            username = "alice",
            password = "password",
            website = "https://example.com"
        )
        val weak2 = VaultItem(
            id = "weak-2",
            title = "Legacy Mail",
            type = ItemType.LOGIN,
            username = "bob",
            password = "123456"
        )
        runBlocking {
            baseRepo.saveItem(weak1)
            baseRepo.saveItem(weak2)
        }
        val repo = object : com.kryptx.app.core.database.VaultRepository by baseRepo {
            override suspend fun computeSecurityAudit() = com.kryptx.app.core.model.SecurityAuditReport(
                overallScore = 40,
                healthGrade = "D",
                compromisedCount = 0,
                weakCount = 2,
                reusedCount = 0,
                oldPasswordCount = 0,
                missing2faCount = 0,
                issues = listOf(
                    com.kryptx.app.core.model.SecurityIssue(
                        id = "i-1",
                        itemId = weak1.id,
                        itemTitle = weak1.title,
                        itemSubtitle = weak1.username,
                        severity = com.kryptx.app.core.model.IssueSeverity.CRITICAL,
                        type = com.kryptx.app.core.model.IssueType.WEAK_PASSWORD,
                        title = "Weak password",
                        description = "Password is too easy to guess",
                        recommendation = "Replace with a strong password"
                    ),
                    com.kryptx.app.core.model.SecurityIssue(
                        id = "i-2",
                        itemId = weak2.id,
                        itemTitle = weak2.title,
                        itemSubtitle = weak2.username,
                        severity = com.kryptx.app.core.model.IssueSeverity.CRITICAL,
                        type = com.kryptx.app.core.model.IssueType.WEAK_PASSWORD,
                        title = "Weak password",
                        description = "Password is too short",
                        recommendation = "Replace with a strong password"
                    )
                )
            )
        }
        val vm = SecurityCenterViewModel(repo, clipboard, null, FakePreferencesRepository())
        var dismissed = false

        compose.setContent {
            SecurityRemediationWizard(viewModel = vm, onDismiss = { dismissed = true })
        }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Security Assistant").fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithText("I've Updated My Password on Website").fetchSemanticsNodes().isNotEmpty()
        }

        // Regenerate and copy candidate
        compose.onNodeWithContentDescription("Regenerate").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithContentDescription("Copy Password").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(3_000) {
            compose.onAllNodesWithText("Password copied", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(!clipboard.lastCopiedText.isNullOrBlank())

        // Commit first weak item upgrade
        compose.onNodeWithText("I've Updated My Password on Website").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Legacy Mail").fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodesWithText("Old Forum").fetchSemanticsNodes().isNotEmpty()
        }

        // Skip remaining item
        compose.onNodeWithText("Skip this account").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Remediation Complete!").fetchSemanticsNodes().isNotEmpty()
        }
        assertNotEquals("password", runBlocking { repo.getItemById("weak-1")?.password })
        compose.onNodeWithText("Done").performSemanticsAction(SemanticsActions.OnClick)
        assertTrue(dismissed)
    }
}
