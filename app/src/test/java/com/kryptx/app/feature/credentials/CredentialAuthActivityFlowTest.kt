package com.kryptx.app.feature.credentials

import android.app.Activity
import android.content.Intent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.kryptx.app.KryptxApplication
import com.kryptx.app.core.di.AppContainer
import com.kryptx.app.core.model.ItemType
import com.kryptx.app.core.model.VaultItem
import com.kryptx.app.core.security.ActivityLogManager
import com.kryptx.app.core.security.BiometricAuthManager
import com.kryptx.app.core.security.VaultSessionManager
import com.kryptx.app.fake.FakePreferencesRepository
import com.kryptx.app.fake.FakeVaultRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = KryptxApplication::class)
class CredentialAuthActivityFlowTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var app: KryptxApplication
    private lateinit var session: VaultSessionManager
    private lateinit var repo: FakeVaultRepository

    @Before
    fun setup() {
        app = RuntimeEnvironment.getApplication() as KryptxApplication
        session = VaultSessionManager()
        repo = FakeVaultRepository()
        val prefs = FakePreferencesRepository()
        runBlocking {
            repo.setupNewVault("CorrectPass123!".toCharArray())
            repo.saveItem(
                VaultItem(
                    id = "cred-1",
                    title = "Example Login",
                    type = ItemType.LOGIN,
                    username = "alice@example.com",
                    password = "Password#123",
                    website = "https://example.com"
                )
            )
            repo.saveItem(
                VaultItem(
                    id = "cred-2",
                    title = "Example Passkey",
                    type = ItemType.PASSKEY,
                    username = "alice",
                    passkeyRpId = "example.com"
                )
            )
        }
        val mockPrefs = mock(com.kryptx.app.core.database.PreferencesRepository::class.java)
        `when`(mockPrefs.themeMode).thenReturn(prefs.themeMode)
        `when`(mockPrefs.dynamicColor).thenReturn(prefs.dynamicColor)
        `when`(mockPrefs.flagSecureEnabled).thenReturn(prefs.flagSecureEnabled)
        `when`(mockPrefs.biometricEnabled).thenReturn(prefs.biometricEnabled)
        val mockContainer = mock(AppContainer::class.java)
        val mockBio = mock(BiometricAuthManager::class.java)
        `when`(mockBio.canAuthenticate()).thenReturn(false)
        `when`(mockBio.canAuthenticate(false)).thenReturn(false)
        `when`(mockContainer.sessionManager).thenReturn(session)
        `when`(mockContainer.vaultRepository).thenReturn(repo)
        `when`(mockContainer.preferencesRepository).thenReturn(mockPrefs)
        `when`(mockContainer.biometricManager).thenReturn(mockBio)
        `when`(mockContainer.activityLogManager).thenReturn(mock(ActivityLogManager::class.java))

        val field = KryptxApplication::class.java.getDeclaredField("container")
        field.isAccessible = true
        field.set(app, mockContainer)
    }

    @Test
    fun lockedScreenValidatesPasswordAndUnlocksIntoPicker() {
        val intent = Intent().apply {
            action = CredentialConstants.ACTION_SEARCH_VAULT
            putExtra(CredentialConstants.EXTRA_AUTH_TOKEN, CredentialAuthTokenManager.generateToken())
            putExtra(CredentialConstants.EXTRA_ORIGIN, "https://example.com")
        }
        val controller = Robolectric.buildActivity(CredentialAuthActivity::class.java, intent).setup()
        val activity = controller.get()
        compose.waitForIdle()
        compose.onNodeWithText("Vault Locked").assertExists()

        // Blank then wrong password
        compose.onNodeWithText("Unlock & Authorize").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Please enter your master password").assertExists()

        compose.onAllNodes(hasSetTextAction())[0].performTextInput("Nope")
        compose.onNodeWithText("Unlock & Authorize").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(3_000) {
            compose.onAllNodesWithText("Incorrect master password").fetchSemanticsNodes().isNotEmpty()
        }

        // Unlock -> displays matching credential cards
        compose.runOnIdle { session.unlock(ByteArray(32) { 1 }) }
        compose.waitUntil(3_000) {
            compose.onAllNodesWithText("Example Login").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Example Passkey").assertExists()

        // Close cancels cleanly
        compose.onNodeWithContentDescription("Close").performSemanticsAction(SemanticsActions.OnClick)
        assertTrue(activity.isFinishing)
        assertEquals(Activity.RESULT_CANCELED, shadowOf(activity).resultCode)
    }

    @Test
    fun createCredentialScreenRendersForPasswordAndPasskey() {
        session.unlock(ByteArray(32) { 1 })
        val passkeyIntent = Intent().apply {
            action = CredentialConstants.ACTION_CREATE_CREDENTIAL
            putExtra(CredentialConstants.EXTRA_AUTH_TOKEN, CredentialAuthTokenManager.generateToken())
            putExtra(CredentialConstants.EXTRA_CREDENTIAL_TYPE, KryptxCredentialProviderSliceHelper.TYPE_PUBLIC_KEY_CREDENTIAL_FRAMEWORK)
            putExtra(CredentialConstants.EXTRA_ORIGIN, "https://example.com")
        }
        Robolectric.buildActivity(CredentialAuthActivity::class.java, passkeyIntent).setup()
        compose.waitForIdle()
        compose.onNodeWithText("Create passkey").assertExists()
        compose.onNodeWithText("Save passkey in Kryptx").assertExists()

        val pwdIntent = Intent().apply {
            action = CredentialConstants.ACTION_CREATE_CREDENTIAL
            putExtra(CredentialConstants.EXTRA_AUTH_TOKEN, CredentialAuthTokenManager.generateToken())
            putExtra(CredentialConstants.EXTRA_CREDENTIAL_TYPE, KryptxCredentialProviderSliceHelper.TYPE_PASSWORD_CREDENTIAL)
            putExtra(CredentialConstants.EXTRA_ORIGIN, "https://example.com")
        }
        Robolectric.buildActivity(CredentialAuthActivity::class.java, pwdIntent).setup()
        compose.waitForIdle()
        compose.onNodeWithText("Save password").assertExists()
        compose.onNodeWithText("Save password in Kryptx").assertExists()
    }
}
