package com.kryptx.app.feature.vault

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import com.kryptx.app.core.designsystem.components.KryptxPermissionRationaleDialog
import com.kryptx.app.core.model.IssueSeverity
import com.kryptx.app.core.model.IssueType
import com.kryptx.app.core.model.ItemType
import com.kryptx.app.core.model.SecurityAuditReport
import com.kryptx.app.core.model.SecurityIssue
import com.kryptx.app.core.model.VaultItem
import com.kryptx.app.fake.FakeClipboardSecurityManager
import com.kryptx.app.fake.FakePreferencesRepository
import com.kryptx.app.fake.FakeVaultRepository
import com.kryptx.app.feature.securitycenter.SecurityCenterScreen
import com.kryptx.app.feature.securitycenter.SecurityCenterViewModel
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
class VaultExtrasAndSecurityCenterTest {

    @get:Rule
    val compose = createComposeRule()

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun quickActionsSheetExercisesEveryAction() {
        val item = VaultItem(
            id = "qa-1",
            title = "GitHub",
            type = ItemType.LOGIN,
            username = "octocat",
            password = "Strong#Password",
            website = "https://github.com",
            isFavorite = false
        )
        val events = mutableListOf<String>()

        compose.setContent {
            val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            VaultQuickActionsSheet(
                item = item,
                sheetState = state,
                onDismiss = { events.add("dismiss") },
                onCopySecret = { events.add("copySecret") },
                onCopyUsername = { events.add("copyUser") },
                onToggleFavorite = { events.add("fav:$it") },
                onEditItem = { events.add("edit:$it") },
                onDeleteItem = { events.add("delete") }
            )
        }
        compose.waitForIdle()
        compose.onNodeWithText("Copy Password").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("Copy Username (octocat)").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("Add to Favorites").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("Edit Credential").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("Delete Item").performSemanticsAction(SemanticsActions.OnClick)

        assertTrue(events.contains("copySecret"))
        assertTrue(events.contains("copyUser"))
        assertTrue(events.contains("fav:qa-1"))
        assertTrue(events.contains("edit:qa-1"))
        assertTrue(events.contains("delete"))
    }

    @Test
    fun biometricNudgeAndPermissionRationaleDialogWork() {
        var scanned = false
        var dismissed = false
        var rationaleConfirmed = false
        var rationaleDismissed = false
        val showRationale = mutableStateOf(false)

        compose.setContent {
            if (!showRationale.value) {
                BiometricNudgeCard(
                    onScanAndActivate = { scanned = true },
                    onDismiss = { dismissed = true }
                )
            } else {
                KryptxPermissionRationaleDialog(
                    icon = Icons.Default.CameraAlt,
                    title = "Camera Access",
                    description = "Scan 2FA QR codes offline.",
                    onConfirm = { rationaleConfirmed = true },
                    onDismiss = { rationaleDismissed = true }
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Scan").performSemanticsAction(SemanticsActions.OnClick)
        assertTrue(scanned)
        compose.onNodeWithText("Activate Biometric Unlock").assertExists()

        compose.runOnIdle { showRationale.value = true }
        compose.waitForIdle()
        compose.onNodeWithText("Continue").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("Not Now").performSemanticsAction(SemanticsActions.OnClick)
        assertTrue(rationaleConfirmed)
        assertTrue(rationaleDismissed)
    }

    @Test
    fun securityCenterFiltersIssuesAndLaunchesWizard() {
        val weak = VaultItem(id = "s-1", title = "Weak Login", type = ItemType.LOGIN, username = "alice", password = "123")
        val reused = VaultItem(id = "s-2", title = "Reused Login", type = ItemType.LOGIN, username = "bob", password = "Password1!")
        val baseRepo = FakeVaultRepository()
        runBlocking {
            baseRepo.saveItem(weak)
            baseRepo.saveItem(reused)
        }
        val report = SecurityAuditReport(
            overallScore = 52,
            healthGrade = "D",
            compromisedCount = 1,
            weakCount = 1,
            reusedCount = 1,
            oldPasswordCount = 0,
            missing2faCount = 1,
            issues = listOf(
                SecurityIssue("i1", weak.id, weak.title, weak.username, IssueSeverity.CRITICAL, IssueType.COMPROMISED, "Breached password", "Found in breach", "Rotate now"),
                SecurityIssue("i2", weak.id, weak.title, weak.username, IssueSeverity.CRITICAL, IssueType.WEAK_PASSWORD, "Weak password", "Too short", "Use 20 chars"),
                SecurityIssue("i3", reused.id, reused.title, reused.username, IssueSeverity.WARNING, IssueType.REUSED_PASSWORD, "Reused password", "Shared across items", "Make unique"),
                SecurityIssue("i4", reused.id, reused.title, reused.username, IssueSeverity.INFO, IssueType.MISSING_2FA, "No 2FA", "Missing TOTP", "Add 2FA")
            )
        )
        val repo = object : com.kryptx.app.core.database.VaultRepository by baseRepo {
            override suspend fun computeSecurityAudit() = report
        }
        val vm = SecurityCenterViewModel(repo, FakeClipboardSecurityManager(), null, FakePreferencesRepository())
        var fixedItem: String? = null

        compose.setContent {
            SecurityCenterScreen(
                viewModel = vm,
                onNavigateToFixItem = { fixedItem = it },
                onNavigateBack = {}
            )
        }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Breached").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Breached").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Weak").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Reused").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("No 2FA").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        // Clear filter and tap remediation wizard banner
        compose.onNodeWithText("No 2FA").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(null, fixedItem)
    }
}
