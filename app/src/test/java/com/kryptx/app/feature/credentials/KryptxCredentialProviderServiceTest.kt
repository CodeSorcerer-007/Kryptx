package com.kryptx.app.feature.credentials

import android.credentials.ClearCredentialStateException
import android.credentials.CreateCredentialException
import android.credentials.GetCredentialException
import android.os.Bundle
import android.os.CancellationSignal
import android.os.OutcomeReceiver
import android.service.credentials.BeginCreateCredentialRequest
import android.service.credentials.BeginCreateCredentialResponse
import android.service.credentials.BeginGetCredentialOption
import android.service.credentials.BeginGetCredentialRequest
import android.service.credentials.BeginGetCredentialResponse
import android.service.credentials.CallingAppInfo
import android.service.credentials.ClearCredentialStateRequest
import com.kryptx.app.KryptxApplication
import com.kryptx.app.core.di.AppContainer
import com.kryptx.app.core.model.ItemType
import com.kryptx.app.core.model.VaultItem
import com.kryptx.app.core.security.VaultSessionManager
import com.kryptx.app.fake.FakeVaultRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class KryptxCredentialProviderServiceTest {

    private lateinit var app: KryptxApplication
    private lateinit var sessionManager: VaultSessionManager
    private lateinit var repo: FakeVaultRepository
    private lateinit var service: KryptxCredentialProviderService

    @Before
    fun setup() {
        app = RuntimeEnvironment.getApplication() as KryptxApplication
        sessionManager = VaultSessionManager()
        repo = FakeVaultRepository()
        val mockContainer = mock(AppContainer::class.java)
        `when`(mockContainer.sessionManager).thenReturn(sessionManager)
        `when`(mockContainer.vaultRepository).thenReturn(repo)
        val field = KryptxApplication::class.java.getDeclaredField("container")
        field.isAccessible = true
        field.set(app, mockContainer)
        service = Robolectric.buildService(KryptxCredentialProviderService::class.java).create().get()
    }

    @Test
    fun requestedLoginValidatesRequiredFields() {
        assertNull(requestedLogin("https://example.com", "com.example", "", "secret"))
        assertNull(requestedLogin("https://example.com", "com.example", "alice", ""))
        assertNull(requestedLogin("", "", "alice", "secret"))
        val item = requestedLogin("https://example.com", "com.example", "alice", "secret")
        assertNotNull(item)
        assertEquals("example.com", item?.title)
        assertEquals(ItemType.LOGIN, item?.type)
    }

    @Test
    fun beginGetCredentialHandlesLockedUnlockedAndNoMatch() {
        val calling = mock(CallingAppInfo::class.java)
        `when`(calling.origin).thenReturn("https://example.com")
        `when`(calling.packageName).thenReturn("com.example")
        val pwdOpt = mock(BeginGetCredentialOption::class.java)
        `when`(pwdOpt.id).thenReturn("opt-pwd")
        `when`(pwdOpt.type).thenReturn(KryptxCredentialProviderSliceHelper.TYPE_PASSWORD_CREDENTIAL)
        val pkOpt = mock(BeginGetCredentialOption::class.java)
        `when`(pkOpt.id).thenReturn("opt-pk")
        `when`(pkOpt.type).thenReturn(KryptxCredentialProviderSliceHelper.TYPE_PUBLIC_KEY_CREDENTIAL_FRAMEWORK)
        val req = mock(BeginGetCredentialRequest::class.java)
        `when`(req.callingAppInfo).thenReturn(calling)
        `when`(req.beginGetCredentialOptions).thenReturn(listOf(pwdOpt, pkOpt))

        // Locked -> action entry
        val lockedRef = AtomicReference<BeginGetCredentialResponse?>()
        service.onBeginGetCredential(req, CancellationSignal(), object : OutcomeReceiver<BeginGetCredentialResponse, GetCredentialException> {
            override fun onResult(result: BeginGetCredentialResponse) { lockedRef.set(result) }
        })
        assertEquals(1, lockedRef.get()?.actions?.size)

        // Unlocked with no match -> search action
        sessionManager.unlock(ByteArray(32) { 1 })
        val noMatchLatch = CountDownLatch(1)
        val noMatchRef = AtomicReference<BeginGetCredentialResponse?>()
        service.onBeginGetCredential(req, CancellationSignal(), object : OutcomeReceiver<BeginGetCredentialResponse, GetCredentialException> {
            override fun onResult(result: BeginGetCredentialResponse) {
                noMatchRef.set(result)
                noMatchLatch.countDown()
            }
        })
        assertTrue(noMatchLatch.await(5, TimeUnit.SECONDS))
        assertEquals(1, noMatchRef.get()?.actions?.size)

        // Unlocked with passkey + password match
        runBlocking {
            repo.saveItem(VaultItem(id = "p1", title = "Example Login", type = ItemType.LOGIN, username = "alice", password = "pw", website = "https://example.com"))
            repo.saveItem(VaultItem(id = "k1", title = "Example Passkey", type = ItemType.PASSKEY, username = "alice", passkeyRpId = "example.com"))
        }
        val matchLatch = CountDownLatch(1)
        val matchRef = AtomicReference<BeginGetCredentialResponse?>()
        service.onBeginGetCredential(req, CancellationSignal(), object : OutcomeReceiver<BeginGetCredentialResponse, GetCredentialException> {
            override fun onResult(result: BeginGetCredentialResponse) {
                matchRef.set(result)
                matchLatch.countDown()
            }
        })
        assertTrue(matchLatch.await(5, TimeUnit.SECONDS))
        assertEquals(2, matchRef.get()?.credentialEntries?.size)
    }

    @Test
    fun beginCreateAndClearCredentialStateWork() {
        val calling = mock(CallingAppInfo::class.java)
        `when`(calling.origin).thenReturn("https://example.com")
        `when`(calling.packageName).thenReturn("com.example")

        val passkeyBundle = Bundle().apply {
            putString(
                CredentialConstants.BUNDLE_KEY_REQUEST_JSON,
                """{"rp":{"id":"example.com","name":"Example"},"user":{"name":"alice@example.com"}}"""
            )
        }
        val pkReq = mock(BeginCreateCredentialRequest::class.java)
        `when`(pkReq.callingAppInfo).thenReturn(calling)
        `when`(pkReq.type).thenReturn(KryptxCredentialProviderSliceHelper.TYPE_PUBLIC_KEY_CREDENTIAL_FRAMEWORK)
        `when`(pkReq.data).thenReturn(passkeyBundle)

        val pkRef = AtomicReference<BeginCreateCredentialResponse?>()
        service.onBeginCreateCredential(pkReq, CancellationSignal(), object : OutcomeReceiver<BeginCreateCredentialResponse, CreateCredentialException> {
            override fun onResult(result: BeginCreateCredentialResponse) { pkRef.set(result) }
        })
        assertEquals(1, pkRef.get()?.createEntries?.size)

        val pwdReq = mock(BeginCreateCredentialRequest::class.java)
        `when`(pwdReq.callingAppInfo).thenReturn(calling)
        `when`(pwdReq.type).thenReturn(KryptxCredentialProviderSliceHelper.TYPE_PASSWORD_CREDENTIAL)
        `when`(pwdReq.data).thenReturn(Bundle())
        val pwdRef = AtomicReference<BeginCreateCredentialResponse?>()
        service.onBeginCreateCredential(pwdReq, CancellationSignal(), object : OutcomeReceiver<BeginCreateCredentialResponse, CreateCredentialException> {
            override fun onResult(result: BeginCreateCredentialResponse) { pwdRef.set(result) }
        })
        assertEquals(1, pwdRef.get()?.createEntries?.size)

        // onClearCredentialState locks unlocked vault
        sessionManager.unlock(ByteArray(32) { 1 })
        var cleared = false
        service.onClearCredentialState(
            mock(ClearCredentialStateRequest::class.java),
            CancellationSignal(),
            object : OutcomeReceiver<Void, ClearCredentialStateException> {
                override fun onResult(result: Void?) { cleared = true }
            }
        )
        assertTrue(cleared)
        assertFalse(sessionManager.isUnlocked.value)
    }
}
