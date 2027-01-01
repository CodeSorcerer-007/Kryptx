package com.kryptx.app.core.migration

import com.kryptx.app.core.model.CustomField
import com.kryptx.app.core.model.ItemType
import com.kryptx.app.core.model.VaultItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.UUID

/**
 * Robust importer capable of ingesting credential backups from:
 * 1. Bitwarden (JSON & CSV)
 * 2. 1Password (CSV)
 * 3. Google Password Manager (CSV)
 * 4. Kryptx JSON archives & CSV
 */
object VaultImporter {

    private val json = Json { ignoreUnknownKeys = true }

    fun cleanContent(content: String): String {
        return content.removePrefix("\uFEFF").trim()
    }

    private fun JsonElement?.asString(): String? {
        if (this == null || this is JsonNull) return null
        return (this as? JsonPrimitive)?.content
    }

    fun importAutoDetect(content: String): List<VaultItem> {
        val trimmed = cleanContent(content)
        return try {
            if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
                importJson(trimmed)
            } else {
                importCsv(content)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun importJson(jsonContent: String): List<VaultItem> {
        return try {
            importJson(json.parseToJsonElement(cleanContent(jsonContent)))
        } catch (_: IllegalArgumentException) {
            emptyList()
        }
    }

    internal fun importJson(rootElement: JsonElement): List<VaultItem> {
        val items = mutableListOf<VaultItem>()
        try {

            // Case 1: Plain list of VaultItem or generic list of credentials
            if (rootElement is JsonArray) {
                try {
                    return json.decodeFromJsonElement<List<VaultItem>>(rootElement)
                } catch (_: Exception) {
                    // Lenient fallback for generic JSON arrays of objects
                    for (elem in rootElement) {
                        val obj = elem as? JsonObject ?: continue
                        val title = (obj["title"] ?: obj["name"]).asString().orEmpty()
                        val username = (obj["username"] ?: obj["login"] ?: obj["email"]).asString() ?: ""
                        val password = (obj["password"] ?: obj["pass"]).asString() ?: ""
                        val notes = (obj["notes"] ?: obj["note"]).asString() ?: ""
                        val website = (obj["website"] ?: obj["url"] ?: obj["uri"]).asString() ?: ""
                        val totp = (obj["totp"] ?: obj["totpSecret"] ?: obj["2fa"]).asString() ?: ""

                        if (title.isNotBlank() || username.isNotBlank() || password.isNotBlank()) {
                            items.add(
                                VaultItem(
                                    id = UUID.randomUUID().toString(),
                                    title = title.ifBlank { website.ifBlank { "Imported Item" } },
                                    type = ItemType.LOGIN,
                                    username = username,
                                    password = password,
                                    website = website,
                                    notes = notes,
                                    totpSecret = totp
                                )
                            )
                        }
                    }
                    if (items.isNotEmpty()) return items
                }
            }

            val rootObj = rootElement as? JsonObject ?: return items
            if ("ciphertextBase64" in rootObj || "header" in rootObj) return emptyList()

            // Case 2: Bitwarden JSON export ({ "items": [...] })
            if (rootObj.containsKey("items")) {
                val itemsArray = rootObj["items"] as? JsonArray ?: return emptyList()
                for (itemElem in itemsArray) {
                    val itemObj = itemElem as? JsonObject ?: continue
                    val name = itemObj["name"].asString().orEmpty()
                    val notes = itemObj["notes"].asString() ?: ""
                    val typeInt = itemObj["type"].asString()?.toIntOrNull() ?: 1

                    val itemType = when (typeInt) {
                        1 -> ItemType.LOGIN
                        2 -> ItemType.SECURE_NOTE
                        3 -> ItemType.CREDIT_CARD
                        4 -> ItemType.IDENTITY
                        else -> ItemType.LOGIN
                    }

                    var username = ""
                    var password = ""
                    var website = ""
                    var totpSecret = ""

                    val loginObj = itemObj["login"] as? JsonObject
                    if (loginObj != null) {
                        username = loginObj["username"].asString() ?: ""
                        password = loginObj["password"].asString() ?: ""
                        totpSecret = loginObj["totp"].asString() ?: ""

                        val uris = loginObj["uris"] as? JsonArray
                        if (uris != null && uris.isNotEmpty()) {
                            val firstUriObj = uris[0] as? JsonObject
                            website = firstUriObj?.get("uri").asString() ?: ""
                        }
                    }

                    // Card fields
                    var cardholder = ""
                    var cardNumber = ""
                    var cardExpiry = ""
                    var cardCvv = ""
                    val cardObj = itemObj["card"] as? JsonObject
                    if (cardObj != null) {
                        cardholder = cardObj["cardholderName"].asString() ?: ""
                        cardNumber = cardObj["number"].asString() ?: ""
                        val expMonth = cardObj["expMonth"].asString() ?: ""
                        val expYear = cardObj["expYear"].asString() ?: ""
                        cardExpiry = if (expMonth.isNotBlank() && expYear.isNotBlank()) "$expMonth/$expYear" else ""
                        cardCvv = cardObj["code"].asString() ?: ""
                    }

                    // Identity fields
                    var identityFullName = ""
                    var identityEmail = ""
                    var identityPhone = ""
                    var identityAddress = ""
                    var identityIdNumber = ""
                    val identityObj = itemObj["identity"] as? JsonObject
                    if (identityObj != null) {
                        val first = identityObj["firstName"].asString() ?: ""
                        val middle = identityObj["middleName"].asString() ?: ""
                        val last = identityObj["lastName"].asString() ?: ""
                        identityFullName = listOf(first, middle, last).filter { it.isNotBlank() }.joinToString(" ")
                        identityEmail = identityObj["email"].asString() ?: ""
                        identityPhone = identityObj["phone"].asString() ?: ""

                        val addr1 = identityObj["address1"].asString() ?: ""
                        val addr2 = identityObj["address2"].asString() ?: ""
                        val city = identityObj["city"].asString() ?: ""
                        val state = identityObj["state"].asString() ?: ""
                        val postal = identityObj["postalCode"].asString() ?: ""
                        val country = identityObj["country"].asString() ?: ""
                        identityAddress = listOf(addr1, addr2, city, state, postal, country).filter { it.isNotBlank() }.joinToString(", ")
                        identityIdNumber = identityObj["ssn"].asString()
                            ?: identityObj["passportNumber"].asString()
                            ?: identityObj["licenseNumber"].asString()
                            ?: ""
                    }

                    val customFields = mutableListOf<CustomField>()
                    val fieldsArray = itemObj["fields"] as? JsonArray
                    if (fieldsArray != null) {
                        for (f in fieldsArray) {
                            val fObj = f as? JsonObject ?: continue
                            val fName = fObj["name"].asString() ?: ""
                            val fVal = fObj["value"].asString() ?: ""
                            val fType = fObj["type"].asString()?.toIntOrNull() ?: 0
                            if (fName.isNotBlank()) {
                                customFields.add(CustomField(UUID.randomUUID().toString(), fName, fVal, isSecured = fType == 1))
                            }
                        }
                    }

                    if (name.isBlank() && notes.isBlank() && loginObj == null && cardObj == null &&
                        identityObj == null && customFields.isEmpty()) continue
                    items.add(
                        VaultItem(
                            id = UUID.randomUUID().toString(),
                            title = name.ifBlank { "Untitled" },
                            type = itemType,
                            isFavorite = itemObj["favorite"].asString().toBoolean(),
                            username = username,
                            password = password,
                            website = website,
                            notes = notes,
                            totpSecret = totpSecret,
                            cardholderName = cardholder,
                            cardNumber = cardNumber,
                            cardExpiry = cardExpiry,
                            cardCvv = cardCvv,
                            identityFullName = identityFullName,
                            identityEmail = identityEmail,
                            identityPhone = identityPhone,
                            identityAddress = identityAddress,
                            identityIdNumber = identityIdNumber,
                            customFields = customFields
                        )
                    )
                }
            }
        } catch (_: Exception) {
            return emptyList()
        }
        return items
    }

    fun detectDelimiter(csvContent: String): Char {
        val firstLine = csvContent.removePrefix("\uFEFF").lineSequence().firstOrNull { it.isNotBlank() } ?: return ','
        var inQuotes = false
        var commaCount = 0
        var semicolonCount = 0
        var tabCount = 0
        for (c in firstLine) {
            if (c == '\"') inQuotes = !inQuotes
            else if (!inQuotes) {
                when (c) {
                    ',' -> commaCount++
                    ';' -> semicolonCount++
                    '\t' -> tabCount++
                }
            }
        }
        return when {
            semicolonCount > commaCount && semicolonCount >= tabCount -> ';'
            tabCount > commaCount && tabCount > semicolonCount -> '\t'
            else -> ','
        }
    }

    fun parseCsvRecords(csvContent: String, delimiter: Char = detectDelimiter(csvContent)): List<List<String>> {
        val records = mutableListOf<List<String>>()
        val currentRecord = mutableListOf<String>()
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        val len = csvContent.length

        while (i < len) {
            val c = csvContent[i]
            when {
                c == '\"' -> {
                    if (inQuotes && i + 1 < len && csvContent[i + 1] == '\"') {
                        // RFC 4180 standard escaped double-quote: "" -> "
                        sb.append('\"')
                        i++ // Skip second double-quote
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                c == delimiter && !inQuotes -> {
                    val token = sb.toString()
                    currentRecord.add(token)
                    sb.setLength(0)
                }
                (c == '\r' || c == '\n') && !inQuotes -> {
                    if (c == '\r' && i + 1 < len && csvContent[i + 1] == '\n') {
                        i++
                    }
                    val token = sb.toString()
                    currentRecord.add(token)
                    sb.setLength(0)
                    if (currentRecord.any { it.isNotBlank() }) {
                        records.add(ArrayList(currentRecord))
                    }
                    currentRecord.clear()
                }
                else -> {
                    sb.append(c)
                }
            }
            i++
        }
        if (inQuotes) return emptyList() // Never import a truncated quoted record.
        if (sb.isNotEmpty() || currentRecord.isNotEmpty()) {
            val token = sb.toString()
            currentRecord.add(token)
            if (currentRecord.any { it.isNotBlank() }) {
                records.add(currentRecord)
            }
        }
        return records
    }

    fun importCsv(csvContent: String): List<VaultItem> {
        val cleanCsv = csvContent.removePrefix("\uFEFF")
        val items = mutableListOf<VaultItem>()
        val records = parseCsvRecords(cleanCsv)
        if (records.isEmpty()) return emptyList()

        val headerCols = records.first().map { it.removePrefix("\uFEFF").trim().lowercase() }

        // Find column indices with precise matching priority
        val typeIdx = headerCols.indexOf("type")
        val favoriteIdx = headerCols.indexOf("favorite")
        val titleIdx = headerCols.indexOfFirst {
            it == "title" || it == "name" || it == "item_name" || it == "item name" ||
            ((it.contains("title") || it.contains("name")) && !it.contains("user") && !it.contains("login") && !it.contains("host") && !it.contains("domain"))
        }
        val usernameIdx = headerCols.indexOfFirst { it.contains("username") || it.contains("user") || it.contains("email") || it == "login" }
        val urlIdx = headerCols.indexOfFirst { it.contains("url") || it.contains("uri") || it.contains("website") }
        val passwordIdx = headerCols.indexOfFirst { it == "password" || it == "pass" || it == "login_password" }
            .takeIf { it >= 0 } ?: headerCols.indexOfFirst {
                !it.contains("otp") && !it.contains("2fa") && !it.contains("passkey") &&
                    !it.contains("passport") && (it.contains("pass") || it.contains("secret"))
            }
        val noteIdx = headerCols.indexOfFirst { it.contains("note") || it.contains("comment") }
        val totpIdx = headerCols.indexOfFirst { it.contains("totp") || it.contains("2fa") || it.contains("otp") }
        val passkeyRpIdIdx = headerCols.indexOfFirst { it.contains("passkey_rpid") || it.contains("rpid") }
        val passkeyCredIdx = headerCols.indexOfFirst { it.contains("passkey_cred") || it.contains("credential_id") }
        val fieldsIdx = headerCols.indexOfFirst { it == "fields" }

        for (i in 1 until records.size) {
            val cols = records[i]
            if (cols.isEmpty()) continue

            val typeStr = if (typeIdx >= 0 && typeIdx < cols.size) cols[typeIdx].trim().lowercase() else ""
            val title = cols.getOrNull(titleIdx).orEmpty()
            val url = if (urlIdx >= 0 && urlIdx < cols.size) cols[urlIdx] else ""
            val username = if (usernameIdx >= 0 && usernameIdx < cols.size) cols[usernameIdx] else ""
            val password = if (passwordIdx >= 0 && passwordIdx < cols.size) cols[passwordIdx] else ""
            val note = if (noteIdx >= 0 && noteIdx < cols.size) cols[noteIdx] else ""
            val totp = if (totpIdx >= 0 && totpIdx < cols.size) cols[totpIdx] else ""
            val passkeyRpId = if (passkeyRpIdIdx >= 0 && passkeyRpIdIdx < cols.size) cols[passkeyRpIdIdx] else ""
            val passkeyCred = if (passkeyCredIdx >= 0 && passkeyCredIdx < cols.size) cols[passkeyCredIdx] else ""
            val fieldsStr = if (fieldsIdx >= 0 && fieldsIdx < cols.size) cols[fieldsIdx] else ""

            val resolvedType = when {
                typeStr == "passkey" || passkeyRpId.isNotBlank() -> ItemType.PASSKEY
                typeStr == "credit_card" || typeStr == "card" -> ItemType.CREDIT_CARD
                typeStr == "secure_note" || typeStr == "note" -> ItemType.SECURE_NOTE
                typeStr == "identity" -> ItemType.IDENTITY
                typeStr == "wifi" -> ItemType.WIFI
                typeStr == "api_key" -> ItemType.API_KEY
                typeStr == "bank_account" -> ItemType.BANK_ACCOUNT
                typeStr == "crypto_wallet" -> ItemType.CRYPTO_WALLET
                typeStr == "ssh_key" -> ItemType.SSH_KEY
                typeStr == "custom" -> ItemType.CUSTOM
                else -> ItemType.LOGIN
            }

            var cardNumber = ""
            var cardExpiry = ""
            var cardCvv = ""
            var cardPin = ""
            var cardholderName = ""
            var wifiSsid = ""
            var wifiPassword = ""
            var wifiSecurity = "WPA2/WPA3 Personal"
            var apiKey = ""
            var apiSecret = ""
            var apiEndpoint = ""
            var identityFullName = ""
            var identityEmail = ""
            var identityPhone = ""
            var identityAddress = ""
            var identityDob = ""
            var identityIdNumber = ""
            val customFields = mutableListOf<com.kryptx.app.core.model.CustomField>()

            if (fieldsStr.isNotBlank()) {
                fieldsStr.split("\n", "\r\n").forEach { line ->
                    val colonPos = line.indexOf(':')
                    if (colonPos > 0) {
                        val key = line.substring(0, colonPos).trim().lowercase()
                        val value = line.substring(colonPos + 1).removePrefix(" ")
                        when (key) {
                            "card_number" -> cardNumber = value
                            "cardholder_name" -> cardholderName = value
                            "card_expiry" -> cardExpiry = value
                            "card_cvv" -> cardCvv = value
                            "card_pin" -> cardPin = value
                            "wifi_ssid" -> wifiSsid = value
                            "wifi_password" -> wifiPassword = value
                            "wifi_security" -> wifiSecurity = value
                            "api_key" -> apiKey = value
                            "api_secret" -> apiSecret = value
                            "api_endpoint" -> apiEndpoint = value
                            "full_name" -> identityFullName = value
                            "email" -> identityEmail = value
                            "phone" -> identityPhone = value
                            "address" -> identityAddress = value
                            "dob" -> identityDob = value
                            "id_number" -> identityIdNumber = value
                            else -> {
                                val rawKey = line.substring(0, colonPos).trim()
                                if (rawKey.isNotBlank()) {
                                    customFields.add(com.kryptx.app.core.model.CustomField(label = rawKey, value = value))
                                }
                            }
                        }
                    }
                }
            }

            if (title.isNotBlank() || username.isNotBlank() || password.isNotBlank() || passkeyRpId.isNotBlank() || note.isNotBlank() || cardNumber.isNotBlank() || apiKey.isNotBlank() || wifiPassword.isNotBlank() || identityFullName.isNotBlank() || identityIdNumber.isNotBlank() || customFields.isNotEmpty()) {
                items.add(
                    VaultItem(
                        id = UUID.randomUUID().toString(),
                        title = title.ifBlank { url.ifBlank { passkeyRpId.ifBlank { "Item $i" } } },
                        type = resolvedType,
                        isFavorite = cols.getOrNull(favoriteIdx)?.trim()?.let { it == "1" || it.equals("true", true) } == true,
                        username = username,
                        password = password,
                        website = url,
                        notes = note,
                        totpSecret = totp,
                        passkeyRpId = passkeyRpId.ifBlank { if (resolvedType == ItemType.PASSKEY) url else "" },
                        passkeyCredentialId = passkeyCred,
                        cardNumber = cardNumber,
                        cardholderName = cardholderName,
                        cardExpiry = cardExpiry,
                        cardCvv = cardCvv,
                        cardPin = cardPin,
                        identityFullName = identityFullName,
                        identityEmail = identityEmail,
                        identityPhone = identityPhone,
                        identityAddress = identityAddress,
                        identityDob = identityDob,
                        identityIdNumber = identityIdNumber,
                        wifiSsid = wifiSsid,
                        wifiPassword = wifiPassword,
                        wifiSecurityType = wifiSecurity,
                        apiKey = apiKey,
                        apiSecret = apiSecret,
                        apiEndpoint = apiEndpoint,
                        customFields = customFields
                    )
                )
            }
        }

        return items
    }

    fun parseCsvLine(line: String, delimiter: Char = ','): List<String> {
        val result = mutableListOf<String>()
        val sb = java.lang.StringBuilder()
        var inQuotes = false
        var wasQuoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '\"' -> {
                    wasQuoted = true
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '\"') {
                        // RFC 4180 standard escaped double-quote: "" -> "
                        sb.append('\"')
                        i++ // Skip second double-quote
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                c == delimiter && !inQuotes -> {
                    val token = sb.toString()
                    result.add(if (wasQuoted) token else token.trim())
                    sb.setLength(0)
                    wasQuoted = false
                }
                else -> {
                    sb.append(c)
                }
            }
            i++
        }
        val token = sb.toString()
        result.add(if (wasQuoted) token else token.trim())
        return result
    }
}
