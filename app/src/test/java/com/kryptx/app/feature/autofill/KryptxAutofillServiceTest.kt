package com.kryptx.app.feature.autofill

import android.app.assist.AssistStructure
import android.content.ComponentName
import android.os.CancellationSignal
import android.service.autofill.FillCallback
import android.service.autofill.FillContext
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.SaveCallback
import android.service.autofill.SaveRequest
import android.text.InputType
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import com.kryptx.app.KryptxApplication
import com.kryptx.app.core.di.AppContainer
import com.kryptx.app.core.model.ItemType
import com.kryptx.app.core.model.KryptxResult
import com.kryptx.app.core.model.VaultItem
import com.kryptx.app.core.security.ActivityLogManager
import com.kryptx.app.core.security.AutofillStagingManager
import com.kryptx.app.core.security.VaultSessionManager
import com.kryptx.app.fake.FakeVaultRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = KryptxApplication::class)
class KryptxAutofillServiceTest {

    private lateinit var app: KryptxApplication
    private lateinit var sessionManager: VaultSessionManager
    private lateinit var repo: FakeVaultRepository
    private lateinit var service: KryptxAutofillService

    @Before
    fun setup() {
        AutofillStagingManager.clear()
        app = RuntimeEnvironment.getApplication() as KryptxApplication
        sessionManager = VaultSessionManager()
        repo = FakeVaultRepository()
        val mockContainer = mock(AppContainer::class.java)
        val mockLog = mock(ActivityLogManager::class.java)
        `when`(mockContainer.sessionManager).thenReturn(sessionManager)
        `when`(mockContainer.vaultRepository).thenReturn(repo)
        `when`(mockContainer.activityLogManager).thenReturn(mockLog)

        val field = KryptxApplication::class.java.getDeclaredField("container")
        field.isAccessible = true
        field.set(app, mockContainer)

        service = Robolectric.buildService(KryptxAutofillService::class.java).create().get()
    }

    private fun unlockSession() {
        sessionManager.unlock(ByteArray(32) { 1 })
    }

    private fun mockViewNode(
        domain: String? = null,
        inputType: Int = InputType.TYPE_CLASS_TEXT,
        hints: Array<String>? = null,
        idEntry: String? = null,
        hint: String? = null,
        text: CharSequence? = null,
        id: AutofillId? = null,
        children: List<AssistStructure.ViewNode> = emptyList()
    ): AssistStructure.ViewNode {
        val node = mock(AssistStructure.ViewNode::class.java)
        `when`(node.webDomain).thenReturn(domain)
        `when`(node.inputType).thenReturn(inputType)
        `when`(node.autofillHints).thenReturn(hints)
        `when`(node.idEntry).thenReturn(idEntry)
        `when`(node.hint).thenReturn(hint)
        `when`(node.text).thenReturn(text)
        `when`(node.autofillId).thenReturn(id)
        if (text != null) {
            `when`(node.autofillValue).thenReturn(AutofillValue.forText(text))
        }
        `when`(node.childCount).thenReturn(children.size)
        children.forEachIndexed { idx, child -> `when`(node.getChildAt(idx)).thenReturn(child) }
        return node
    }

    private fun mockFillRequest(vararg roots: AssistStructure.ViewNode, pkg: String = "com.example.browser"): FillRequest {
        val structure = mock(AssistStructure::class.java)
        `when`(structure.activityComponent).thenReturn(ComponentName(pkg, "$pkg.MainActivity"))
        `when`(structure.windowNodeCount).thenReturn(roots.size)
        roots.forEachIndexed { idx, root ->
            val win = mock(AssistStructure.WindowNode::class.java)
            `when`(win.rootViewNode).thenReturn(root)
            `when`(structure.getWindowNodeAt(idx)).thenReturn(win)
        }
        val ctx = mock(FillContext::class.java)
        `when`(ctx.structure).thenReturn(structure)
        val req = mock(FillRequest::class.java)
        `when`(req.fillContexts).thenReturn(listOf(ctx))
        return req
    }

    private fun mockSaveRequest(vararg roots: AssistStructure.ViewNode, pkg: String = "com.example.browser"): SaveRequest {
        val structure = mock(AssistStructure::class.java)
        `when`(structure.activityComponent).thenReturn(ComponentName(pkg, "$pkg.MainActivity"))
        `when`(structure.windowNodeCount).thenReturn(roots.size)
        roots.forEachIndexed { idx, root ->
            val win = mock(AssistStructure.WindowNode::class.java)
            `when`(win.rootViewNode).thenReturn(root)
            `when`(structure.getWindowNodeAt(idx)).thenReturn(win)
        }
        val ctx = mock(FillContext::class.java)
        `when`(ctx.structure).thenReturn(structure)
        val req = mock(SaveRequest::class.java)
        `when`(req.fillContexts).thenReturn(listOf(ctx))
        return req
    }

    @Test
    fun loginFieldAndLoginToUpdateMatchExpectedBoundaries() {
        assertEquals(LoginField.PASSWORD, loginField(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD, null, null, null))
        assertEquals(LoginField.PASSWORD, loginField(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD, null, null, null))
        assertEquals(LoginField.USERNAME, loginField(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, null, null, null))
        assertEquals(LoginField.PASSWORD, loginField(InputType.TYPE_CLASS_TEXT, null, "user_pin", null))
        assertEquals(LoginField.USERNAME, loginField(InputType.TYPE_CLASS_TEXT, arrayOf("username"), null, null))
        assertNull(loginField(InputType.TYPE_CLASS_TEXT, null, "search", "Opinion"))

        val item = VaultItem(id = "1", title = "Example", type = ItemType.LOGIN, username = "alice", website = "https://app.example.com")
        assertEquals(item, loginToUpdate(listOf(item), "app.example.com", "alice"))
        assertNull(loginToUpdate(listOf(item), "other.example.com", "alice"))
        assertNull(loginToUpdate(listOf(item), "app.example.com", ""))
    }

    @Test
    fun onFillRequestHandlesLockedUnlockedMultipleDomainsAndNoMatch() {
        val userField = mockViewNode(
            domain = "example.com",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            id = mock(AutofillId::class.java)
        )
        val passField = mockViewNode(
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            id = mock(AutofillId::class.java)
        )
        val root = mockViewNode(children = listOf(userField, passField))

        // 1. Locked -> returns auth response
        val lockedResp = AtomicReference<FillResponse?>()
        val lockedCb = mock(FillCallback::class.java)
        org.mockito.Mockito.doAnswer { lockedResp.set(it.getArgument(0)) }.`when`(lockedCb).onSuccess(org.mockito.ArgumentMatchers.any())
        service.onFillRequest(mockFillRequest(root), CancellationSignal(), lockedCb)
        assertNotNull(lockedResp.get())

        // 2. Multiple domains -> returns null
        val otherDomain = mockViewNode(domain = "evil.com", id = mock(AutofillId::class.java), inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val multiCb = mock(FillCallback::class.java)
        val multiResp = AtomicReference<FillResponse?>(mock(FillResponse::class.java))
        org.mockito.Mockito.doAnswer { multiResp.set(it.getArgument(0)) }.`when`(multiCb).onSuccess(org.mockito.ArgumentMatchers.any())
        service.onFillRequest(mockFillRequest(mockViewNode(children = listOf(userField, passField, otherDomain))), CancellationSignal(), multiCb)
        assertNull(multiResp.get())

        // 3. Unlocked with matching credential -> returns dataset response
        runBlocking {
            repo.saveItem(
                VaultItem(id = "l1", title = "Example", type = ItemType.LOGIN, username = "alice@example.com", password = "SecretPassword1!", website = "https://example.com")
            )
        }
        unlockSession()
        val latch = CountDownLatch(1)
        val unlockedResp = AtomicReference<FillResponse?>()
        val unlockedCb = mock(FillCallback::class.java)
        org.mockito.Mockito.doAnswer {
            unlockedResp.set(it.getArgument(0))
            latch.countDown()
        }.`when`(unlockedCb).onSuccess(org.mockito.ArgumentMatchers.any())
        service.onFillRequest(mockFillRequest(root), CancellationSignal(), unlockedCb)
        assertTrue(latch.await(5, TimeUnit.SECONDS))
        assertNotNull(unlockedResp.get())

        // 4. Unlocked with no match -> falls back to auth response
        val noMatchRoot = mockViewNode(children = listOf(
            mockViewNode(domain = "nomatch.org", inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, id = mock(AutofillId::class.java))
        ))
        val nmLatch = CountDownLatch(1)
        val nmResp = AtomicReference<FillResponse?>()
        val nmCb = mock(FillCallback::class.java)
        org.mockito.Mockito.doAnswer {
            nmResp.set(it.getArgument(0))
            nmLatch.countDown()
        }.`when`(nmCb).onSuccess(org.mockito.ArgumentMatchers.any())
        service.onFillRequest(mockFillRequest(noMatchRoot), CancellationSignal(), nmCb)
        assertTrue(nmLatch.await(5, TimeUnit.SECONDS))
        assertNotNull(nmResp.get())

        // 5. Already-canceled signal returns without invoking callback
        val canceled = CancellationSignal().apply { cancel() }
        val neverCb = mock(FillCallback::class.java)
        service.onFillRequest(mockFillRequest(root), canceled, neverCb)
        org.mockito.Mockito.verifyNoInteractions(neverCb)
    }

    @Test
    fun onSaveRequestHandlesLockedStagingUnlockedCreateUpdateAmbiguousAndError() {
        val user = mockViewNode(
            domain = "example.com",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            text = "alice@example.com",
            id = mock(AutofillId::class.java)
        )
        val pass = mockViewNode(
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            text = "NewPass#2027",
            id = mock(AutofillId::class.java)
        )
        val root = mockViewNode(children = listOf(user, pass))

        // 1. Locked -> stages into AutofillStagingManager
        val lockedCb = mock(SaveCallback::class.java)
        service.onSaveRequest(mockSaveRequest(root), lockedCb)
        org.mockito.Mockito.verify(lockedCb).onSuccess()
        assertTrue(AutofillStagingManager.hasPending())
        AutofillStagingManager.clear()

        // 2. Ambiguous (two different usernames) -> fails
        val user2 = mockViewNode(
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            text = "bob@example.com",
            id = mock(AutofillId::class.java)
        )
        val ambigCb = mock(SaveCallback::class.java)
        service.onSaveRequest(mockSaveRequest(mockViewNode(children = listOf(user, user2, pass))), ambigCb)
        org.mockito.Mockito.verify(ambigCb).onFailure(org.mockito.ArgumentMatchers.anyString())

        // 3. Unlocked new save
        unlockSession()
        val createLatch = CountDownLatch(1)
        val createCb = mock(SaveCallback::class.java)
        org.mockito.Mockito.doAnswer { createLatch.countDown() }.`when`(createCb).onSuccess()
        service.onSaveRequest(mockSaveRequest(root), createCb)
        assertTrue(createLatch.await(5, TimeUnit.SECONDS))
        val saved = runBlocking { repo.getItems().first() }
        assertEquals(1, saved.size)
        assertEquals("NewPass#2027", saved[0].password)

        // 4. Unlocked update existing account
        val pass2 = mockViewNode(
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            text = "Rotated#2028",
            id = mock(AutofillId::class.java)
        )
        val updateLatch = CountDownLatch(1)
        val updateCb = mock(SaveCallback::class.java)
        org.mockito.Mockito.doAnswer { updateLatch.countDown() }.`when`(updateCb).onSuccess()
        service.onSaveRequest(mockSaveRequest(mockViewNode(children = listOf(user, pass2))), updateCb)
        assertTrue(updateLatch.await(5, TimeUnit.SECONDS))
        val updated = runBlocking { repo.getItems().first() }
        assertEquals(1, updated.size)
        assertEquals("Rotated#2028", updated[0].password)

        // 5. Unlocked repository save error -> calls onFailure
        repo.shouldFailSave = true
        val errLatch = CountDownLatch(1)
        val errCb = mock(SaveCallback::class.java)
        org.mockito.Mockito.doAnswer { errLatch.countDown() }.`when`(errCb).onFailure(org.mockito.ArgumentMatchers.anyString())
        service.onSaveRequest(mockSaveRequest(root), errCb)
        assertTrue(errLatch.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun onFillRequestDoesNotLeakCredentialsWhenVaultLocksDuringQuery() {
        val lockOnReadRepo = object : com.kryptx.app.core.database.VaultRepository by repo {
            override fun getItems(): kotlinx.coroutines.flow.Flow<List<VaultItem>> = kotlinx.coroutines.flow.flow {
                sessionManager.lock()
                emit(
                    listOf(
                        VaultItem(
                            id = "secret-1",
                            title = "Bank",
                            type = ItemType.LOGIN,
                            username = "alice",
                            password = "TopSecretBankPassword!",
                            website = "https://bank.example.com"
                        )
                    )
                )
            }
        }
        val mockContainer = mock(AppContainer::class.java)
        `when`(mockContainer.sessionManager).thenReturn(sessionManager)
        `when`(mockContainer.vaultRepository).thenReturn(lockOnReadRepo)
        val field = KryptxApplication::class.java.getDeclaredField("container")
        field.isAccessible = true
        field.set(app, mockContainer)

        val userField = mockViewNode(
            domain = "bank.example.com",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            id = mock(AutofillId::class.java)
        )
        val passField = mockViewNode(
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            id = mock(AutofillId::class.java)
        )
        unlockSession()
        val latch = CountDownLatch(1)
        val respRef = AtomicReference<FillResponse?>()
        val cb = mock(FillCallback::class.java)
        org.mockito.Mockito.doAnswer {
            respRef.set(it.getArgument(0))
            latch.countDown()
        }.`when`(cb).onSuccess(org.mockito.ArgumentMatchers.any())

        service.onFillRequest(mockFillRequest(mockViewNode(children = listOf(userField, passField))), CancellationSignal(), cb)
        assertTrue(latch.await(5, TimeUnit.SECONDS))
        assertNotNull(respRef.get())
        assertTrue("Session should be locked", !sessionManager.isUnlocked.value)
        // An auth FillResponse has no datasets containing plaintext credentials; check Parcel/toString does not contain password.
        assertTrue("Locked response must not leak password", !respRef.get().toString().contains("TopSecretBankPassword!"))
    }
}
