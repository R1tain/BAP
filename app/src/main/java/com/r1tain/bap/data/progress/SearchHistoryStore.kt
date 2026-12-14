package com.r1tain.bap.data.progress

import org.json.JSONArray
import org.json.JSONException

internal class SearchHistoryStore(
    private val read: () -> String?,
    private val write: (String) -> Unit,
) {
    fun loadSearchHistory(): List<String> {
        val raw = read() ?: return emptyList()
        val array = try {
            JSONArray(raw)
        } catch (_: JSONException) {
            return emptyList()
        }
        return (0 until array.length()).asSequence()
            .mapNotNull { array.opt(it) as? String }
            .map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(LIMIT).toList()
    }

    fun recordSearch(query: String): List<String> {
        val term = query.trim()
        val previous = loadSearchHistory()
        if (term.isEmpty()) return previous
        return save((listOf(term) + (previous - term)).take(LIMIT))
    }

    fun removeSearchHistory(query: String) = save(loadSearchHistory() - query.trim())

    fun clearSearchHistory() = save(emptyList())

    private fun save(entries: List<String>): List<String> {
        write(JSONArray(entries).toString())
        return entries
    }

    private companion object {
        const val LIMIT = 20
    }
}
