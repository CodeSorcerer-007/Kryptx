package com.kryptx.app.core.database

import com.kryptx.app.core.model.ItemType
import com.kryptx.app.core.model.VaultItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EncryptedSearchIndexTest {

    @Test
    fun testIndexBuildAndQuery() {
        val index = EncryptedSearchIndex()
        val item1 = VaultItem(
            id = "item-1",
            title = "GitHub Personal Token",
            username = "octocat",
            website = "https://github.com",
            type = ItemType.LOGIN,
            tags = listOf("dev", "git")
        )
        val item2 = VaultItem(
            id = "item-2",
            title = "ProtonMail Secure",
            username = "alice@proton.me",
            website = "https://proton.me",
            type = ItemType.LOGIN,
            tags = listOf("email", "privacy")
        )

        index.rebuild(listOf(item1, item2))
        assertEquals(2, index.size)

        val gitResults = index.search("tag:dev")
        assertEquals(1, gitResults.size)
        assertEquals("GitHub Personal Token", gitResults[0].title)

        val emailResults = index.search("alice")
        assertEquals(1, emailResults.size)
        assertEquals("ProtonMail Secure", emailResults[0].title)

        index.removeItem("item-1")
        assertEquals(1, index.size)

        index.clear()
        assertEquals(0, index.size)
        assertTrue(index.search("anything").isEmpty())
    }

    @Test
    fun replacementRemovesOldPrefixesWithoutRemovingOtherItems() {
        val index = EncryptedSearchIndex()
        val original = VaultItem(id = "a", title = "Personal account")
        val other = original.copy(id = "b")
        val updated = original.copy(title = "Business account")
        index.rebuild(listOf(original, other, updated, updated))

        assertEquals(2, index.size)
        assertEquals(listOf(other), index.search("pers"))
        assertEquals(listOf(updated), index.search("bus"))
        assertEquals(2, index.search("account").size)
    }

    @Test
    fun deletedItemsStayOutOfPrefixAndStructuredResults() {
        val index = EncryptedSearchIndex()
        val item = VaultItem(id = "a", title = "Email", isFavorite = true)
        val deleted = item.copy(deletedAt = 10L)
        index.indexItem(item)
        index.indexItem(deleted)
        assertTrue(index.search("ema").isEmpty())
        assertTrue(index.search("is:fav").isEmpty())
        index.rebuild(listOf(deleted))
        assertEquals(0, index.size)
        index.indexItem(item)
        assertEquals(listOf(item), index.search("ema"))
    }
}
