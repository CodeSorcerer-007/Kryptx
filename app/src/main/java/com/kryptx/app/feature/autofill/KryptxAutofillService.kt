package com.kryptx.app.feature.autofill

import android.app.PendingIntent
import android.app.assist.AssistStructure
import android.content.Intent
import android.os.Build
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.Dataset
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.SaveCallback
import android.service.autofill.SaveInfo
import android.service.autofill.SaveRequest
import android.text.InputType
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import com.kryptx.app.KryptxApplication
import com.kryptx.app.core.model.ItemType
import com.kryptx.app.core.model.VaultItem
import com.kryptx.app.core.security.DomainMatcher
import com.kryptx.app.core.security.SecurityLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal enum class LoginField { USERNAME, PASSWORD }

// Android reuses variation bits across input classes. Always check both masks.
internal fun loginField(inputType: Int, hints: Array<String>?, id: String?, label: CharSequence?): LoginField? {
    val variation = inputType and InputType.TYPE_MASK_VARIATION
    when (inputType and InputType.TYPE_MASK_CLASS) {
        InputType.TYPE_CLASS_NUMBER -> if (variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD) return LoginField.PASSWORD
        InputType.TYPE_CLASS_TEXT -> when (variation) {
            InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD -> return LoginField.PASSWORD
            InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS -> return LoginField.USERNAME
        }
    }
    val names = hints.orEmpty().asSequence() + sequenceOf(id.orEmpty(), label?.toString().orEmpty())
    val normalized = names.map { it.lowercase() }
    return when {
        normalized.any { "password" in it || "passwd" in it || pinWord.containsMatchIn(it) } -> LoginField.PASSWORD
        normalized.any { "username" in it || "email" in it || "login" in it } -> LoginField.USERNAME
        else -> null
    }
}

private val pinWord = Regex("(^|[^a-z])pin($|[^a-z])")

// Suggestions can be broader than automatic updates. Never guess which account to replace.
internal fun loginToUpdate(items: List<VaultItem>, domain: String?, username: String): VaultItem? {
    if (username.isBlank() || domain.isNullOrBlank()) return null
    return items.singleOrNull { item ->
        item.type == ItemType.LOGIN && !item.isDeleted && item.username == username &&
            DomainMatcher.isDomainMatch(domain, item.website, strictSubdomain = true)
    }
}

/**
 * Intelligent sovereign autofill service.
 *
 * When the vault is unlocked in RAM, parses web domains and app package names to present
 * direct 1-tap autofill datasets for matched credentials. When locked, provides an
 * authenticated prompt to unlock with biometrics and fill.
 */
class KryptxAutofillService : AutofillService() {

    // Service-scoped coroutine scope; cancelled in onDestroy to avoid leaks.
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }

    data class ParsedForm(
        var webDomain: String? = null,
        var packageName: String? = null,
        var usernameFieldId: AutofillId? = null,
        var passwordFieldId: AutofillId? = null,
        var multipleDomains: Boolean = false,
        val allAutofillIds: MutableList<AutofillId> = mutableListOf()
    )

    @Suppress("DEPRECATION")
    override fun onFillRequest(
        request: FillRequest,
        cancellationSignal: CancellationSignal,
        callback: FillCallback
    ) {
        if (cancellationSignal.isCanceled) return

        val context = request.fillContexts.lastOrNull() ?: run {
            callback.onSuccess(null)
            return
        }

        val structure = context.structure
        val parsedForm = ParsedForm()
        parsedForm.packageName = structure.activityComponent?.packageName

        for (i in 0 until structure.windowNodeCount) {
            if (cancellationSignal.isCanceled) return
            val windowNode = structure.getWindowNodeAt(i)
            val root = windowNode?.rootViewNode
            if (root != null) {
                traverseNode(root, parsedForm)
            }
        }

        if (parsedForm.multipleDomains || parsedForm.allAutofillIds.isEmpty() || cancellationSignal.isCanceled) {
            callback.onSuccess(null)
            return
        }

        val app = applicationContext as? KryptxApplication ?: run {
            callback.onSuccess(null)
            return
        }
        val isUnlocked = app.sessionManager.isUnlocked.value

        val responseBuilder = FillResponse.Builder()

        // 1. If vault is unlocked, search for matching credentials off the binder thread
        if (isUnlocked) {
            val fillJob = serviceScope.launch {
                try {
                    val matchedItems = findMatchingItems(app, parsedForm)
                    if (cancellationSignal.isCanceled) return@launch
                    if (!app.sessionManager.isUnlocked.value) {
                        callback.onSuccess(buildAuthFillResponse(parsedForm, false))
                        return@launch
                    }
                    if (matchedItems.isNotEmpty()) {
                        var addedDatasets = 0
                        matchedItems.take(5).forEach { item ->
                            val presentation = createItemPresentation(item)
                            val datasetBuilder = Dataset.Builder()
                            var fieldAssigned = false

                            parsedForm.usernameFieldId?.let { uId ->
                                if (item.username.isNotBlank()) {
                                    datasetBuilder.setValue(uId, AutofillValue.forText(item.username), presentation)
                                    fieldAssigned = true
                                }
                            }

                            parsedForm.passwordFieldId?.let { pId ->
                                if (item.password.isNotBlank()) {
                                    datasetBuilder.setValue(pId, AutofillValue.forText(item.password), presentation)
                                    fieldAssigned = true
                                }
                            }

                            if (fieldAssigned) {
                                try {
                                    responseBuilder.addDataset(datasetBuilder.build())
                                    addedDatasets++
                                } catch (e: Exception) {
                                    SecurityLogger.warn("KryptxAutofillService", "Failed to add dataset to response", e)
                                }
                            }
                        }

                        if (addedDatasets > 0) {
                            // Add SaveInfo to prompt user to save new/updated credentials
                            parsedForm.passwordFieldId?.let { passId ->
                                val saveInfoBuilder = SaveInfo.Builder(
                                    SaveInfo.SAVE_DATA_TYPE_PASSWORD,
                                    arrayOf(passId)
                                )
                                parsedForm.usernameFieldId?.let { uId ->
                                    saveInfoBuilder.setOptionalIds(arrayOf(uId))
                                }
                                responseBuilder.setSaveInfo(saveInfoBuilder.build())
                            }

                            if (cancellationSignal.isCanceled) return@launch
                            if (app.sessionManager.isUnlocked.value) {
                                callback.onSuccess(responseBuilder.build())
                            } else {
                                callback.onSuccess(buildAuthFillResponse(parsedForm, false))
                            }
                            return@launch
                        }
                    }
                    // No match found or no fields populated — fall through to auth route
                    callback.onSuccess(buildAuthFillResponse(parsedForm, isUnlocked))
                } catch (_: CancellationException) {
                    // Scope cancelled — framework timeout handles it gracefully
                } catch (e: Exception) {
                    com.kryptx.app.core.security.SecurityLogger.error("KryptxAutofillService", "Autofill request failed", e)
                    callback.onFailure("Autofill service unavailable")
                }
            }
            cancellationSignal.setOnCancelListener {
                fillJob.cancel()
            }
            return
        }

        callback.onSuccess(buildAuthFillResponse(parsedForm, isUnlocked))
    }

    private fun buildAuthFillResponse(parsedForm: ParsedForm, isUnlocked: Boolean): FillResponse {
        val intent = Intent(this, AutofillAuthActivity::class.java).apply {
            setPackage(packageName)
            // Intent extras do not distinguish PendingIntents for two open forms.
            action = java.util.UUID.randomUUID().toString()
            putExtra(AutofillAuthActivity.EXTRA_AUTH_TOKEN, AutofillAuthTokenManager.generateToken())
            parsedForm.webDomain?.let { putExtra(AutofillAuthActivity.EXTRA_WEB_DOMAIN, it) }
            parsedForm.packageName?.let { putExtra(AutofillAuthActivity.EXTRA_PACKAGE_NAME, it) }
            parsedForm.usernameFieldId?.let { putExtra(AutofillAuthActivity.EXTRA_USERNAME_ID, it) }
            parsedForm.passwordFieldId?.let { putExtra(AutofillAuthActivity.EXTRA_PASSWORD_ID, it) }
        }

        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_ONE_SHOT
        } else {
            PendingIntent.FLAG_ONE_SHOT
        }

        val pendingIntent = PendingIntent.getActivity(this, 1001, intent, flags)

        val authPresentation = RemoteViews(packageName, android.R.layout.simple_list_item_2).apply {
            setTextViewText(android.R.id.text1, "🔒 Kryptx Sovereign Autofill")
            setTextViewText(android.R.id.text2, if (isUnlocked) "Search vault for matching credentials" else "Tap to unlock vault & autofill")
        }

        val authResponseBuilder = FillResponse.Builder()
            .setAuthentication(
                parsedForm.allAutofillIds.toTypedArray(),
                pendingIntent.intentSender,
                authPresentation
            )

        parsedForm.passwordFieldId?.let { passId ->
            val saveInfoBuilder = SaveInfo.Builder(
                SaveInfo.SAVE_DATA_TYPE_PASSWORD or SaveInfo.SAVE_DATA_TYPE_USERNAME,
                arrayOf(passId)
            )
            parsedForm.usernameFieldId?.let { uId ->
                saveInfoBuilder.setOptionalIds(arrayOf(uId))
            }
            authResponseBuilder.setSaveInfo(saveInfoBuilder.build())
        }

        return authResponseBuilder.build()
    }

    private suspend fun findMatchingItems(app: KryptxApplication, parsedForm: ParsedForm): List<VaultItem> {
        return try {
            val allItems = app.vaultRepository.getItems().first()

            val targetDomain = parsedForm.webDomain
            val targetPackage = parsedForm.packageName

            allItems.filter { item ->
                if (item.isDeleted || (item.type != ItemType.LOGIN && item.type != ItemType.PASSKEY)) return@filter false

                when {
                    // Strict host and subdomain boundary matching for web domains
                    !targetDomain.isNullOrBlank() -> DomainMatcher.isDomainMatch(targetDomain, item.website)
                    // Package matching for native Android applications
                    !targetPackage.isNullOrBlank() -> DomainMatcher.isPackageMatch(targetPackage, item.website, item.title)
                    else -> false
                }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun createItemPresentation(item: VaultItem): RemoteViews {
        return RemoteViews(packageName, android.R.layout.simple_list_item_2).apply {
            setTextViewText(android.R.id.text1, item.title)
            setTextViewText(android.R.id.text2, item.username.ifBlank { "Password autofill" })
        }
    }

    private fun traverseNode(root: AssistStructure.ViewNode, parsed: ParsedForm) {
        val stack = ArrayDeque<Pair<AssistStructure.ViewNode, Int>>()
        stack.addLast(root to 0)
        while (stack.isNotEmpty()) {
            val (node, depth) = stack.removeLast()
            if (depth > 60) continue
            processNode(node, parsed)
            for (i in 0 until node.childCount) {
                node.getChildAt(i)?.let { stack.addLast(it to depth + 1) }
            }
        }
    }

    private fun processNode(node: AssistStructure.ViewNode, parsed: ParsedForm) {
        node.webDomain?.takeIf { it.isNotBlank() }?.let { domain ->
            if (parsed.webDomain == null) parsed.webDomain = domain
            else if (!parsed.webDomain.equals(domain, ignoreCase = true)) parsed.multipleDomains = true
        }
        val id = node.autofillId ?: return
        // Never treat a generic editable field as a password destination.
        when (loginField(node.inputType, node.autofillHints, node.idEntry, node.hint)) {
            LoginField.PASSWORD -> if (parsed.passwordFieldId == null) parsed.passwordFieldId = id else return
            LoginField.USERNAME -> if (parsed.usernameFieldId == null) parsed.usernameFieldId = id else return
            null -> return
        }
        if (id !in parsed.allAutofillIds) parsed.allAutofillIds.add(id)
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        val contexts = request.fillContexts
        if (contexts.isEmpty()) {
            callback.onSuccess()
            return
        }

        val lastStructure = contexts.last().structure
        var extractedUsername = ""
        var extractedPassword = ""
        var extractedDomain: String? = null
        var ambiguous = false

        fun extractFromNode(node: AssistStructure.ViewNode?, depth: Int = 0) {
            if (node == null || depth > 60 || ambiguous) return

            node.webDomain?.let { domain ->
                if (domain.isNotBlank()) {
                    if (extractedDomain == null) extractedDomain = domain
                    else if (!extractedDomain.equals(domain, ignoreCase = true)) ambiguous = true
                }
            }

            val text = node.autofillValue?.takeIf { it.isText }?.textValue ?: node.text
            if (!text.isNullOrEmpty()) {
                when (loginField(node.inputType, node.autofillHints, node.idEntry, node.hint)) {
                    LoginField.PASSWORD -> {
                        if (extractedPassword.isEmpty()) extractedPassword = text.toString()
                        else if (extractedPassword != text.toString()) ambiguous = true
                    }
                    LoginField.USERNAME -> {
                        val name = text.toString().trim()
                        if (extractedUsername.isBlank()) extractedUsername = name
                        else if (name.isNotBlank() && extractedUsername != name) ambiguous = true
                    }
                    null -> Unit
                }
            }

            for (i in 0 until node.childCount) {
                extractFromNode(node.getChildAt(i), depth + 1)
            }
        }

        for (i in 0 until lastStructure.windowNodeCount) {
            val root = lastStructure.getWindowNodeAt(i)?.rootViewNode
            if (root != null) {
                extractFromNode(root)
            }
        }

        val appPackage = lastStructure.activityComponent?.packageName

        if (ambiguous) {
            callback.onFailure("Multiple accounts or sites detected. Save this login in Kryptx.")
            return
        }
        if (extractedPassword.isNotBlank()) {
            val app = applicationContext as? KryptxApplication
            if (app != null) {
                val rawTarget = extractedDomain?.removePrefix("www.")
                    ?: appPackage?.substringAfterLast('.')?.replaceFirstChar { it.uppercase() }
                    ?: "Saved Login"

                val domainSafe = extractedDomain?.takeIf { it.isNotBlank() }
                val formattedTitle = if (domainSafe != null) {
                    domainSafe.removePrefix("www.").substringBefore('.').replaceFirstChar { it.uppercase() }
                } else {
                    rawTarget
                }
                val websiteUrl = if (domainSafe != null) "https://${domainSafe.removePrefix("www.")}" else ""

                if (app.sessionManager.isUnlocked.value) {
                    serviceScope.launch {
                        try {
                            val existingItems = app.vaultRepository.getItems().first()

                            val match = loginToUpdate(existingItems, extractedDomain, extractedUsername)
                            val now = System.currentTimeMillis()
                            val item = match?.copy(
                                password = extractedPassword,
                                updatedAt = now,
                                lastUsedAt = now
                            ) ?: VaultItem(
                                title = formattedTitle,
                                type = ItemType.LOGIN,
                                username = extractedUsername,
                                password = extractedPassword,
                                website = websiteUrl,
                                createdAt = now,
                                updatedAt = now,
                                lastUsedAt = now
                            )
                            if (app.vaultRepository.saveItem(item).isError) {
                                callback.onFailure("Failed to save credential")
                                return@launch
                            }
                            app.activityLogManager.logEvent("Autofill", if (match == null) "Saved login" else "Updated login")
                            callback.onSuccess()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            com.kryptx.app.core.security.SecurityLogger.error("KryptxAutofillService", "Failed to save autofill credential", e)
                            callback.onFailure("Failed to save credential")
                        }
                    }
                    return
                } else {
                    // Vault locked: Stage credential safely with encrypted sensitive fields in memory
                    // so it is saved automatically upon unlock without exposing plaintext secrets on the heap
                    com.kryptx.app.core.security.SecurityLogger.info(
                        "KryptxAutofillService",
                        "Vault is locked during save request; staging encrypted pending credential"
                    )
                    app.stagePendingAutofill(
                        VaultItem(
                            title = formattedTitle,
                            type = ItemType.LOGIN,
                            username = extractedUsername,
                            password = extractedPassword,
                            website = websiteUrl,
                            notes = "Saved via Sovereign Autofill",
                            createdAt = System.currentTimeMillis(),
                            updatedAt = System.currentTimeMillis(),
                            lastUsedAt = System.currentTimeMillis()
                        )
                    )
                    callback.onSuccess()
                    return
                }
            }
        }

        callback.onSuccess()
    }
}
