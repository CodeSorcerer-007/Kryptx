package com.kryptx.app.core.database

import com.kryptx.app.core.model.SearchQueryParser
import com.kryptx.app.core.model.VaultItem

/** RAM-only prefix index. Call [clear] when the vault locks. */
class EncryptedSearchIndex {
    // A single lock keeps the two maps consistent across replacements and rebuilds.
    private val tokenIndex = mutableMapOf<String, MutableSet<String>>()
    private val itemsMap = linkedMapOf<String, VaultItem>()

    @Synchronized
    fun rebuild(items: List<VaultItem>) {
        clear()
        items.forEach(::indexItem)
    }

    @Synchronized
    fun indexItem(item: VaultItem) {
        removeItem(item.id)
        if (item.isDeleted) return
        itemsMap[item.id] = item
        for (token in tokensFor(item)) {
            tokenIndex.getOrPut(token) { linkedSetOf() }.add(item.id)
        }
    }

    @Synchronized
    fun removeItem(itemId: String) {
        val previous = itemsMap.remove(itemId) ?: return
        for (token in tokensFor(previous)) {
            val ids = tokenIndex[token] ?: continue
            ids.remove(itemId)
            if (ids.isEmpty()) tokenIndex.remove(token)
        }
    }

    @Synchronized
    fun search(query: String): List<VaultItem> {
        val clean = query.trim()
        if (clean.isEmpty()) return itemsMap.values.toList()
        tokenIndex[clean.lowercase()]?.let { ids -> return ids.mapNotNull { itemsMap[it] } }
        return SearchQueryParser.filter(itemsMap.values.toList(), clean)
    }

    @Synchronized
    fun clear() {
        tokenIndex.clear()
        itemsMap.clear()
    }

    @get:Synchronized
    val size: Int get() = itemsMap.size

    private fun tokensFor(item: VaultItem): Set<String> {
        val text = buildString {
            append(item.title).append(' ')
            append(item.username).append(' ')
            append(item.website).append(' ')
            append(item.notes).append(' ')
            for (tag in item.tags) append(tag).append(' ')
            for (field in item.customFields) append(field.label).append(' ')
        }.lowercase()
        val tokens = hashSetOf<String>()
        var start = 0
        for (end in text.indices) {
            if (text[end].isLetterOrDigit()) continue
            if (end - start >= 2) {
                tokens.add(text.substring(start, end))
                for (length in 2..minOf(end - start - 1, 12)) {
                    tokens.add(text.substring(start, start + length))
                }
            }
            start = end + 1
        }
        return tokens
    }
}
