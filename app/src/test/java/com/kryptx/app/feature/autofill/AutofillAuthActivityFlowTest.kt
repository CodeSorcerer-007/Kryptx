package com.kryptx.app.feature.autofill

import android.app.Activity
import android.content.Intent
import android.service.autofill.Dataset
import android.view.autofill.AutofillId
import android.view.autofill.AutofillManager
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
import org.junit.Assert.assertNotNull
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
class AutofillAuthActivityFlowTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var app: KryptxApplication
    private lateinit var session: VaultSessionManager
    private lateinit var repo: FakeVaultRepository
    private lateinit var prefs: FakePreferencesRepository

    @Before
    fun setup() {
        app = RuntimeEnvironment.getApplication() as KryptxApplication
        session = VaultSessionManager()
        repo = FakeVaultRepository()
        prefs = FakePreferencesRepository()
        runBlocking {
            repo.setupNewVault("CorrectPass123!".toCharArray())
            repo.saveItem(
                VaultItem(
                    id = "af-1",
                    title = "Example Site",
                    type = ItemType.LOGIN,
                    username = "alice@example.com",
                    password = "SitePassword#1",
                    website = "https://example.com"
                )
            )
            repo.saveItem(
                VaultItem(
                    id = "af-2",
                    title = "Other Service",
                    type = ItemType.LOGIN,
                    username = "bob@other.org",
                    password = "OtherPassword#2",
                    website = "https://other.org"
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

    private fun buildValidIntent(domain: String = "example.com"): Intent = Intent().apply {
        putExtra(AutofillAuthActivity.EXTRA_AUTH_TOKEN, AutofillAuthTokenManager.generateToken())
        putExtra(AutofillAuthActivity.EXTRA_WEB_DOMAIN, domain)
        putExtra(AutofillAuthActivity.EXTRA_USERNAME_ID, mock(AutofillId::class.java))
        putExtra(AutofillAuthActivity.EXTRA_PASSWORD_ID, mock(AutofillId::class.java))
    }

    @Test
    fun lockedActivityRejectsWrongPasswordThenUnlocksAndFills() {
        val controller = Robolectric.buildActivity(AutofillAuthActivity::class.java, buildValidIntent()).setup()
        val activity = controller.get()
        compose.waitForIdle()
        compose.onNodeWithText("Vault Locked").assertExists()

        // Blank password error
        compose.onNodeWithText("Unlock & Fill").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Please enter your master password").assertExists()

        // Wrong password error
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("WrongPass")
        compose.onNodeWithText("Unlock & Fill").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(3_000) {
            compose.onAllNodesWithText("Incorrect master password").fetchSemanticsNodes().isNotEmpty()
        }

        // Valid password unlocks — note FakeVaultRepository.unlockWithPassword returns Success without unlocking sessionManager
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("CorrectPass123!")
        compose.onNodeWithText("Unlock & Fill").performSemanticsAction(SemanticsActions.OnClick)
        compose.runOnIdle { session.unlock(ByteArray(32) { 1 }) }
        compose.waitUntil(3_000) {
            compose.onAllNodesWithText("Example Site").fetchSemanticsNodes().isNotEmpty()
        }

        // Search and select matching credential
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("Example")
        compose.waitForIdle()
        compose.onNodeWithText("Example Site").performSemanticsAction(SemanticsActions.OnClick)

        assertTrue(activity.isFinishing)
        val shadow = shadowOf(activity)
        assertEquals(Activity.RESULT_OK, shadow.resultCode)
        val dataset = shadow.resultIntent?.getParcelableExtra<Dataset>(AutofillManager.EXTRA_AUTHENTICATION_RESULT)
        assertNotNull(dataset)
    }

    @Test
    fun cancelButtonFinishesCanceled() {
        val controller = Robolectric.buildActivity(AutofillAuthActivity::class.java, buildValidIntent()).setup()
        val activity = controller.get()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Close").performSemanticsAction(SemanticsActions.OnClick)
        assertTrue(activity.isFinishing)
        assertEquals(Activity.RESULT_CANCELED, shadowOf(activity).resultCode)
    }
}
