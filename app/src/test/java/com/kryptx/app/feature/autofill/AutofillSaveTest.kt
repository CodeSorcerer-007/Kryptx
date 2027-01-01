package com.kryptx.app.feature.autofill

import android.text.InputType
import com.kryptx.app.core.model.ItemType
import com.kryptx.app.core.model.VaultItem
import com.kryptx.app.feature.credentials.requestedLogin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutofillSaveTest {
    private val alice = VaultItem(title = "Site", type = ItemType.LOGIN, username = "alice", website = "https://example.com/account")
    private val bob = alice.copy(id = "other", username = "bob")

    @Test
    fun updatesOnlyOneExactAccount() {
        assertEquals(bob, loginToUpdate(listOf(alice, bob), "example.com", "bob"))
        assertNull(loginToUpdate(listOf(alice, bob), "example.com", ""))
        assertNull(loginToUpdate(listOf(alice, alice.copy(id = "duplicate")), "example.com", "alice"))
        assertNull(loginToUpdate(listOf(alice), "login.example.com", "alice"))
        assertNull(loginToUpdate(listOf(alice), null, "alice"))
        assertNull(loginToUpdate(listOf(alice.copy(deletedAt = 1L)), "example.com", "alice"))
    }

    @Test
    fun distinguishesNumberAndTextVariations() {
        fun classify(type: Int) = loginField(type, null, null, null)
        assertEquals(LoginField.PASSWORD, classify(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD))
        assertEquals(LoginField.PASSWORD, classify(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD))
        assertEquals(LoginField.USERNAME, classify(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS))
        assertNull(classify(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI))
    }

    @Test
    fun pinIsAFieldNameNotASubstring() {
        assertNull(loginField(0, null, "shipping_address", "Shopping cart"))
        assertEquals(LoginField.PASSWORD, loginField(0, null, "account_pin", null))
        assertEquals(LoginField.USERNAME, loginField(0, arrayOf("username"), null, null))
    }

    @Test
    fun credentialManagerRequiresCompleteLoginAndPreservesPassword() {
        val origin = "https://example.com"
        val password = "  spaced password  "
        val login = requireNotNull(requestedLogin(origin, "browser", "alice", password))
        assertEquals(origin, login.website)
        assertEquals("example.com", login.title)
        assertEquals(password, login.password)
        assertEquals("alice", login.username)
        assertEquals("app.test", requestedLogin(null, "app.test", "bob", password)?.title)
        assertNull(requestedLogin(null, null, "alice", password))
        assertNull(requestedLogin(origin, null, "", password))
        assertNull(requestedLogin(origin, null, "alice", null))
    }
}
