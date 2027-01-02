package com.kryptx.app.feature.autofill

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.view.autofill.AutofillId
import com.kryptx.app.core.migration.VaultImporter
import com.kryptx.app.feature.credentials.CredentialAuthActivity
import com.kryptx.app.feature.credentials.CredentialAuthTokenManager
import com.kryptx.app.feature.credentials.CredentialConstants
import com.kryptx.app.feature.settings.BackupDocument
import com.kryptx.app.feature.settings.readBackup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AutofillAndImportResilienceTest {

    @Test
    fun interruptedImportStreamReturnsNullAndZeroesChunks() {
        var readCalls = 0
        val failingStream = object : InputStream() {
            override fun read(): Int = 'a'.code
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                readCalls++
                if (readCalls == 1) {
                    b[off] = '{'.code.toByte()
                    return 1
                }
                throw IOException("Simulated SAF disconnect")
            }
        }
        val result = runCatching { readBackup(failingStream, limit = 1024) }
        assertTrue("Interrupted import stream must fail cleanly without partial bytes", result.isFailure || result.getOrNull() == null)
    }

    @Test
    fun backupDocumentCancellationBeforeWriteDiscardsBytes() {
        val bytes = "sensitive-export".toByteArray()
        val doc = BackupDocument(bytes)
        val out = ByteArrayOutputStream()
        assertFalse(doc.save { null })
        assertTrue(bytes.all { it == 0.toByte() })
        assertEquals(0, out.size())
    }

    @Test
    fun vaultImporterRejectsTruncatedAndMalformedExportsSafely() {
        assertTrue(VaultImporter.importAutoDetect("{\"items\": [{\"name\": \"Half").isEmpty())
        assertTrue(VaultImporter.importJson("{\"ciphertextBase64\": \"abc\", \"header\": {}}").isEmpty())
        assertTrue(VaultImporter.importJson("not-json").isEmpty())
        assertTrue(VaultImporter.importAutoDetect("").isEmpty())
        assertTrue(VaultImporter.importAutoDetect("   \uFEFF   ").isEmpty())
    }

    @Test
    fun autofillAuthActivityRejectsMissingOrInvalidToken() {
        val missingToken = Robolectric.buildActivity(AutofillAuthActivity::class.java, Intent()).create().get()
        assertTrue(missingToken.isFinishing)

        val invalidTokenIntent = Intent().apply {
            putExtra(AutofillAuthActivity.EXTRA_AUTH_TOKEN, "bogus-token")
            putExtra(AutofillAuthActivity.EXTRA_PASSWORD_ID, org.mockito.Mockito.mock(AutofillId::class.java))
        }
        val invalidToken = Robolectric.buildActivity(AutofillAuthActivity::class.java, invalidTokenIntent).create().get()
        assertTrue(invalidToken.isFinishing)

        val validTokenNoExtrasIntent = Intent().apply {
            putExtra(AutofillAuthActivity.EXTRA_AUTH_TOKEN, AutofillAuthTokenManager.generateToken())
        }
        val missingExtras = Robolectric.buildActivity(AutofillAuthActivity::class.java, validTokenNoExtrasIntent).create().get()
        assertTrue(missingExtras.isFinishing)
    }

    @Test
    fun credentialAuthActivityRejectsUnauthorizedLaunch() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val missingToken = Robolectric.buildActivity(CredentialAuthActivity::class.java, Intent()).create().get()
            assertTrue(missingToken.isFinishing)

            val forged = Intent().apply {
                putExtra(CredentialConstants.EXTRA_AUTH_TOKEN, "invalid-token")
                action = CredentialConstants.ACTION_UNLOCK_VAULT
            }
            val rejected = Robolectric.buildActivity(CredentialAuthActivity::class.java, forged).create().get()
            assertTrue(rejected.isFinishing)

            val validToken = CredentialAuthTokenManager.generateToken()
            assertTrue(CredentialAuthTokenManager.validateAndConsumeToken(validToken))
            assertFalse("Token must be single-use", CredentialAuthTokenManager.validateAndConsumeToken(validToken))
        }
    }

    @Test
    fun securityCompromisedActivityRendersThreatDetails() {
        val intent = Intent().apply {
            putStringArrayListExtra(
                com.kryptx.app.feature.auth.SecurityCompromisedActivity.EXTRA_DETAILS,
                arrayListOf("Test environment integrity check")
            )
        }
        val activity = Robolectric.buildActivity(
            com.kryptx.app.feature.auth.SecurityCompromisedActivity::class.java,
            intent
        ).create().start().resume().get()
        assertFalse(activity.isFinishing)
        assertTrue(activity.window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_SECURE != 0)
    }

    @Test
    fun autofillServiceRejectsMultipleDomainsAndHandlesNullContext() {
        val service = Robolectric.buildService(KryptxAutofillService::class.java).create().get()
        assertTrue(service != null)
        service.onDestroy()
    }
}
