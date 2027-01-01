package com.kryptx.app.core.util

import androidx.lifecycle.ViewModel

/** Only a configuration change may reuse a validated launch. Process death requires a fresh request. */
internal class AuthLaunchState : ViewModel() {
    private var authorized = false

    fun authorize(consumeToken: () -> Boolean): Boolean {
        if (!authorized) authorized = consumeToken()
        return authorized
    }
}
