package com.kryptx.app.core.database

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito
import java.io.File
import java.nio.file.Files

class DuressVaultIsolationTest {

    @Test
    fun `default and decoy database helpers use isolated prefs key files and attachment dirs`() {
        val mockContext = Mockito.mock(Context::class.java)
        val primary = KryptxDatabaseHelper(mockContext, KryptxDbSchema.DATABASE_NAME)
        val decoy = KryptxDatabaseHelper(mockContext, "kryptx_sys_cache.db")

        // Default DB preserves legacy names for backwards compatibility
        assertEquals("kryptx_metadata_prefs", primary.metadataPrefsName)
        assertEquals("kryptx_metadata_prefs_fallback", primary.fallbackMetadataPrefsName)
        assertEquals(".sys_meta_k", primary.fallbackKeyFileName)
        assertEquals("vault_attachments", primary.attachmentsDirName)

        // Decoy DB is strictly isolated from primary DB storage
        assertNotEquals(primary.metadataPrefsName, decoy.metadataPrefsName)
        assertNotEquals(primary.fallbackMetadataPrefsName, decoy.fallbackMetadataPrefsName)
        assertNotEquals(primary.fallbackKeyFileName, decoy.fallbackKeyFileName)
        assertNotEquals(primary.attachmentsDirName, decoy.attachmentsDirName)
    }

    @Test
    fun `clearing decoy database does not delete primary metadata prefs or attachments`() {
        val tempDir = Files.createTempDirectory("duress_isolation_test").toFile()
        try {
            val sharedPrefsDir = File(tempDir, "shared_prefs").apply { mkdirs() }
            val primaryMeta = File(sharedPrefsDir, "kryptx_metadata_prefs.xml").apply { writeText("<map/>") }
            val primaryFallback = File(sharedPrefsDir, "kryptx_metadata_prefs_fallback.xml").apply { writeText("<map/>") }
            val primaryKeyFile = File(tempDir, ".sys_meta_k").apply { writeBytes(ByteArray(32) { 7 }) }
            val primaryAttachDir = File(tempDir, "vault_attachments").apply { mkdirs() }
            val primaryAttachFile = File(primaryAttachDir, "real_secret.enc").apply { writeBytes(byteArrayOf(1, 2, 3)) }

            val decoyAttachDir = File(tempDir, "vault_attachments_kryptx_sys_cache_db").apply { mkdirs() }
            val decoyAttachFile = File(decoyAttachDir, "decoy_item.enc").apply { writeBytes(byteArrayOf(9, 8, 7)) }
            val decoyMeta = File(sharedPrefsDir, "kryptx_metadata_prefs_kryptx_sys_cache_db.xml").apply { writeText("<map/>") }
            val decoyKeyFile = File(tempDir, ".sys_meta_k_kryptx_sys_cache_db").apply { writeBytes(ByteArray(32) { 5 }) }

            val mockContext = Mockito.mock(Context::class.java)
            val appInfo = ApplicationInfo().apply { dataDir = tempDir.absolutePath }
            Mockito.`when`(mockContext.applicationInfo).thenReturn(appInfo)
            Mockito.`when`(mockContext.filesDir).thenReturn(tempDir)
            Mockito.`when`(mockContext.getDatabasePath("kryptx_sys_cache.db")).thenReturn(File(tempDir, "kryptx_sys_cache.db"))
            Mockito.`when`(mockContext.deleteDatabase("kryptx_sys_cache.db")).thenReturn(true)

            val mockEditor = Mockito.mock(SharedPreferences.Editor::class.java)
            Mockito.`when`(mockEditor.clear()).thenReturn(mockEditor)
            Mockito.`when`(mockEditor.commit()).thenReturn(true)
            val mockPrefs = Mockito.mock(SharedPreferences::class.java)
            Mockito.`when`(mockPrefs.edit()).thenReturn(mockEditor)
            Mockito.`when`(mockContext.getSharedPreferences(Mockito.anyString(), Mockito.anyInt())).thenReturn(mockPrefs)

            val decoy = KryptxDatabaseHelper(mockContext, "kryptx_sys_cache.db")
            assertTrue(decoy.clearAllData())

            // Decoy artifacts must be deleted
            assertFalse(decoyMeta.exists())
            assertFalse(decoyKeyFile.exists())
            assertFalse(decoyAttachFile.exists())

            // Primary real-vault artifacts must remain completely untouched
            assertTrue("Primary metadata prefs must survive decoy wipe", primaryMeta.exists())
            assertTrue("Primary fallback prefs must survive decoy wipe", primaryFallback.exists())
            assertTrue("Primary software key file must survive decoy wipe", primaryKeyFile.exists())
            assertTrue("Primary attachments must survive decoy wipe", primaryAttachFile.exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
