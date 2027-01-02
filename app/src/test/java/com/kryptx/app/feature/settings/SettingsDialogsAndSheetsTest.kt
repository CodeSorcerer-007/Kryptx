package com.kryptx.app.feature.settings

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import com.kryptx.app.core.designsystem.theme.KryptxTheme
import com.kryptx.app.core.database.AppThemeMode
import com.kryptx.app.core.model.ActivityEvent
import com.kryptx.app.core.model.ItemType
import com.kryptx.app.core.model.VaultItem
import com.kryptx.app.core.security.VaultSessionManager
import com.kryptx.app.fake.FakePreferencesRepository
import com.kryptx.app.fake.FakeVaultRepository
import com.kryptx.app.feature.settings.dialogs.AutoLockTimeoutDialog
import com.kryptx.app.feature.settings.dialogs.ChangeMasterPasswordDialog
import com.kryptx.app.feature.settings.dialogs.ClipboardTimeoutDialog
import com.kryptx.app.feature.settings.dialogs.DuressPinSetupDialog
import com.kryptx.app.feature.settings.dialogs.PanicPinSetupDialog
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
class SettingsDialogsAndSheetsTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun autoLockAndClipboardDialogsSelectAndDismiss() {
        var selectedAutoLock: Long? = null
        var dismissed = false
        val showClipboard = androidx.compose.runtime.mutableStateOf(false)
        var selectedClipboard: Int? = null

        compose.setContent {
            if (!showClipboard.value) {
                AutoLockTimeoutDialog(
                    currentTimeoutSeconds = 300L,
                    onSelectTimeout = { selectedAutoLock = it },
                    onDismiss = { dismissed = true }
                )
            } else {
                ClipboardTimeoutDialog(
                    currentTimeoutSeconds = 30,
                    onSelectTimeout = { selectedClipboard = it },
                    onDismiss = { dismissed = true }
                )
            }
        }
        compose.onNodeWithText("Auto-Lock Timeout").assertIsDisplayed()
        compose.onNodeWithText("1 Minute").performClick()
        assertEquals(60L, selectedAutoLock)
        assertTrue(dismissed)

        dismissed = false
        compose.runOnIdle { showClipboard.value = true }
        compose.onNodeWithText("Clipboard Auto-Clear").assertIsDisplayed()
        compose.onNodeWithText("10 Seconds").performClick()
        assertEquals(10, selectedClipboard)
        assertTrue(dismissed)
    }

    @Test
    fun changeMasterPasswordValidatesLengthMismatchAndSubmits() {
        var submitted: Pair<String, String>? = null
        var dismissed = false

        compose.setContent {
            ChangeMasterPasswordDialog(
                onDismiss = { dismissed = true },
                onSubmit = { curr, next -> submitted = curr to next }
            )
        }
        compose.waitForIdle()
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextInput("OldPass123!")
        fields[1].performTextInput("short")
        fields[2].performTextInput("short")
        compose.onNodeWithText("Update Password").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("New password must be at least 8 characters").assertExists()

        fields[1].performTextInput("LongEnough#")
        compose.onNodeWithText("Update Password").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("New passwords do not match").assertExists()

        fields[2].performTextInput("LongEnough#")
        compose.onNodeWithText("Update Password").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals("OldPass123!" to "shortLongEnough#", submitted)

        compose.onNodeWithText("Cancel").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertTrue(dismissed)
    }

    @Test
    fun duressPinDialogValidatesSubmitsAndRemoves() {
        var savedPin: String? = null
        var removed = false

        compose.setContent {
            DuressPinSetupDialog(
                isCurrentlyConfigured = true,
                onDismiss = {},
                onSetDuressPin = {
                    savedPin = String(it)
                    com.kryptx.app.core.crypto.SecureMemory.wipe(it)
                },
                onRemoveDuressPin = { removed = true }
            )
        }
        compose.waitForIdle()
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextInput("12")
        fields[1].performTextInput("12")
        compose.onNodeWithText("Save Duress PIN").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Duress PIN must be at least 4 characters").assertExists()

        fields[0].performTextInput("3456")
        compose.onNodeWithText("Save Duress PIN").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Duress PINs do not match").assertExists()

        fields[1].performTextInput("3456")
        compose.onNodeWithText("Save Duress PIN").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals("123456", savedPin)

        compose.onNodeWithText("Disable Duress Vault").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertTrue(removed)
    }

    @Test
    fun panicPinDialogRequiresSafetyAckRunsDrillAndRemoves() {
        var savedPin: String? = null
        var removed = false

        compose.setContent {
            PanicPinSetupDialog(
                isCurrentlyConfigured = true,
                onDismiss = {},
                onSetPanicPin = {
                    savedPin = String(it)
                    com.kryptx.app.core.crypto.SecureMemory.wipe(it)
                },
                onRemovePanicPin = { removed = true }
            )
        }
        compose.waitForIdle()
        compose.onNodeWithText("Arm Panic Protocol").assertIsNotEnabled()
        compose.onNodeWithText("Run Panic Safety Drill (Test)").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Enter and confirm matching 4+ digit PIN first to run drill").assertExists()

        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextInput("987654")
        fields[1].performTextInput("987654")
        compose.onNodeWithText("Run Panic Safety Drill (Test)").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Safety Drill Passed", substring = true).assertExists()

        compose.onNodeWithText("I understand this permanently wipes", substring = true).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Arm Panic Protocol").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals("987654", savedPin)

        compose.onNodeWithText("Disable Panic Protocol").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertTrue(removed)
    }

    @Test
    fun trashBinSheetHandlesEmptyAndPopulatedActions() {
        val repo = FakeVaultRepository()
        val trashed = VaultItem(
            id = "t-1",
            title = "Deleted Login",
            type = ItemType.LOGIN,
            deletedAt = System.currentTimeMillis() - 86_400_000L
        )
        runBlocking { repo.saveItem(trashed) }

        compose.setContent {
            TrashBinSheet(vaultRepository = repo, onDismiss = {})
        }
        compose.waitForIdle()
        compose.onNodeWithText("Encrypted Trash Bin").assertIsDisplayed()
        compose.onNodeWithText("Deleted Login").assertIsDisplayed()

        // Confirm empty trash dialog cancel then empty
        compose.onNodeWithContentDescription("Empty Trash").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(3_000) { compose.onAllNodesWithText("Permanently Empty Trash?").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Cancel").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(3_000) { compose.onAllNodesWithText("Permanently Empty Trash?").fetchSemanticsNodes().isEmpty() }

        compose.onNodeWithContentDescription("Empty Trash").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(3_000) { compose.onAllNodesWithText("Empty Now").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Empty Now").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(3_000) { compose.onAllNodesWithText("Trash is Empty").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun activityLogSheetRendersAllEventTypesAndClears() {
        val now = System.currentTimeMillis()
        val events = listOf(
            ActivityEvent(now - 5_000L, "Unlock", "Vault unlocked"),
            ActivityEvent(now - 120_000L, "Lock", "Vault locked"),
            ActivityEvent(now - 7_200_000L, "Security", "Password changed"),
            ActivityEvent(now - 172_800_000L, "Autofill", "Saved login"),
            ActivityEvent(now - 900_000_000L, "Backup", "Exported backup"),
            ActivityEvent(now - 1_000_000_000L, "Other", "Diagnostics")
        )
        var cleared = false

        compose.setContent {
            ActivityLogSheet(
                events = events,
                onClearLog = { cleared = true },
                onDismiss = {}
            )
        }
        compose.waitForIdle()
        compose.onNodeWithText("Security Audit Log").assertIsDisplayed()
        compose.onNodeWithText("Vault unlocked").assertIsDisplayed()
        compose.onNodeWithContentDescription("Clear Log").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(3_000) { compose.onAllNodesWithText("Clear Audit Log").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Clear Audit Log").performSemanticsAction(SemanticsActions.OnClick)
        assertTrue(cleared)
    }

    @Test
    fun appearanceSettingsUpdatesThemeAndDynamicColor() {
        val prefs = FakePreferencesRepository()
        val vm = SettingsViewModel(prefs, FakeVaultRepository(), VaultSessionManager())

        compose.setContent {
            AppearanceSettingsScreen(viewModel = vm, onNavigateBack = {})
        }
        compose.waitForIdle()
        compose.onNodeWithText("Appearance & Theme").assertIsDisplayed()
        compose.onNodeWithText("Pure Black (AMOLED)").performScrollTo().performClick()
        assertEquals(AppThemeMode.AMOLED, prefs.themeMode.value)
        compose.onNodeWithText("Solar Light").performScrollTo().performClick()
        assertEquals(AppThemeMode.LIGHT, prefs.themeMode.value)
    }

    @Test
    fun securitySettingsExpandsAdvancedAndOpensDialogs() {
        val prefs = FakePreferencesRepository()
        val repo = FakeVaultRepository()
        val vm = SettingsViewModel(prefs, repo, VaultSessionManager())

        compose.setContent {
            SecuritySettingsScreen(viewModel = vm, onNavigateBack = {})
        }
        compose.waitForIdle()
        compose.onNodeWithText("Security & Vault Lock").assertIsDisplayed()

        // Open Auto-Lock dialog
        compose.onNodeWithText("Auto-Lock Timeout").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Close").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()

        // Open Clipboard dialog
        compose.onNodeWithText("Clipboard Auto-Clear").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Close").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()

        // Expand advanced threat protection
        compose.onNodeWithText("Advanced Threat Protection").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Duress Decoy Vault PIN").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Panic Self-Destruct PIN").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Emergency Auto-Destruct").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Inactivity Dead Man's Switch").performScrollTo().assertIsDisplayed()

        // Open Duress and Panic dialogs
        compose.onNodeWithText("Duress Decoy Vault PIN").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Cancel").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Panic Self-Destruct PIN").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Cancel").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()

        // Open Change Master Password dialog
        compose.onNodeWithText("Change Master Password").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Cancel").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()

        // Open Activity Log sheet
        compose.onNodeWithText("Security & Activity Audit Log").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Security Audit Log").assertExists()
    }

    @Test
    fun categoryCustomizationAndDeviceIntegrationsSheetsRender() {
        val prefs = FakePreferencesRepository()
        val vm = SettingsViewModel(prefs, FakeVaultRepository(), VaultSessionManager())
        val showDevice = androidx.compose.runtime.mutableStateOf(false)

        compose.setContent {
            if (!showDevice.value) {
                CategoryCustomizationSheet(settingsViewModel = vm, onDismiss = {})
            } else {
                DeviceIntegrationsSheet(onDismiss = {})
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Dashboard Categories & Layout").assertIsDisplayed()
        compose.onNodeWithText("Smart Minimalist View").assertIsDisplayed()

        compose.runOnIdle { showDevice.value = true }
        compose.waitForIdle()
        compose.onAllNodesWithText("Autofill", substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty().let {
            assertTrue(it)
        }
    }
}
