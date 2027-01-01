package com.kryptx.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kryptx.app.core.database.KryptxDatabaseHelper
import com.kryptx.app.core.database.KryptxDbSchema
import com.kryptx.app.core.model.ItemType
import com.kryptx.app.core.model.VaultItem
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.security.SecureRandom
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class DatabaseMigrationInstrumentedTest {

    private lateinit var dbHelper: KryptxDatabaseHelper
    private val testDbName = "kryptx_test_migration_${UUID.randomUUID()}.db"
    private val dbKey = ByteArray(32).apply { SecureRandom().nextBytes(this) }

    @Before
    fun setup() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(testDbName)
        dbHelper = KryptxDatabaseHelper(context, testDbName)
        dbHelper.setDatabaseKey(dbKey.copyOf())
    }

    @After
    fun tearDown() {
        dbHelper.close()
        dbKey.fill(0)
        InstrumentationRegistry.getInstrumentation().targetContext.deleteDatabase(testDbName)
    }

    @Test
    fun testDatabaseSchemaTablesAndIndicesCreated() = assertCurrentSchema()

    private fun assertCurrentSchema() {
        val names = mutableSetOf<String>()
        dbHelper.readableDatabase.rawQuery(
            "SELECT name FROM sqlite_master WHERE type IN ('table', 'index')", null
        ).use { cursor ->
            while (cursor.moveToNext()) names.add(cursor.getString(0))
        }
        for (name in listOf("vault_items", "vault_metadata", "security_history", "activity_log",
            "vault_search_tokens", "idx_activity_log_ts", "idx_search_tokens_hmac")) {
            assertTrue("Missing schema object: $name", name in names)
        }
    }

    @Test
    fun testMigrationExecutionAcrossVersionsDoesNotLoseData() = runBlocking {
        // Insert sample record
        val item = VaultItem(
            id = UUID.randomUUID().toString(),
            title = "Migration Test Record",
            username = "security_lead",
            type = ItemType.LOGIN,
            createdAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis()
        )
        assertTrue(dbHelper.saveItem(item, dbKey))

        // Verify insertion
        val countBefore = dbHelper.loadAllItems(dbKey).size
        assertEquals(1, countBefore)

        val db = dbHelper.writableDatabase
        // Simulate the pre-activity-log schema in this isolated test database.
        db.execSQL("DROP TABLE activity_log")
        db.execSQL("DROP TABLE vault_search_tokens")
        db.version = 2
        dbHelper.close()
        dbHelper.setDatabaseKey(dbKey.copyOf())
        assertEquals(KryptxDbSchema.DATABASE_VERSION, dbHelper.readableDatabase.version)
        assertCurrentSchema()

        // Verify data intact
        val retrieved = dbHelper.loadItemById(item.id, dbKey)
        assertNotNull("Record must still exist after migration execution", retrieved)
        assertEquals("Title must be preserved across migrations", item.title, retrieved!!.title)

        assertEquals(item.username, retrieved.username)
    }

    @Test
    fun batchFailureRollsBackEarlierRows() = runBlocking {
        val db = dbHelper.writableDatabase
        db.execSQL("""
            CREATE TRIGGER reject_second BEFORE INSERT ON vault_items
            WHEN NEW.id = 'second' BEGIN SELECT RAISE(IGNORE); END
        """.trimIndent())
        val result = runCatching {
            dbHelper.saveItemsBatch(listOf(
                VaultItem(id = "first", title = "First"),
                VaultItem(id = "second", title = "Second")
            ), dbKey)
        }
        assertTrue("A partially written batch must fail", result.isFailure)
        assertTrue(dbHelper.loadAllItems(dbKey).isEmpty())
    }

    @Test
    fun multiWordSearchMatchesPrefixesAndRemovesTrashedItems() = runBlocking {
        val first = VaultItem(id = "one", title = "Personal mail")
        val second = VaultItem(id = "two", title = "Personal banking")
        assertEquals(2, dbHelper.saveItemsBatch(listOf(first, second), dbKey))
        assertEquals(setOf(first.id), dbHelper.queryByBlindIndex("personal mai"))
        assertEquals(1, dbHelper.saveItemsBatch(listOf(first.copy(deletedAt = 10L)), dbKey))
        assertEquals(emptySet<String>(), dbHelper.queryByBlindIndex("personal mai"))
        assertEquals(setOf(second.id), dbHelper.queryByBlindIndex("personal"))
    }
}
