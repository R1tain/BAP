package com.r1tain.bap

import com.r1tain.bap.data.progress.SearchHistoryStore
import com.r1tain.bap.player.service.searchTerm
import org.junit.Assert.*
import org.junit.Test

class SearchHistoryTest {
    private var saved: String? = null
    private fun store() = SearchHistoryStore({ saved }, { saved = it })

    @Test fun blankSubmissionDoesNotReachLinkParserOrStorage() {
        for (blank in listOf("", "  ", "\t\n", "　")) {
            assertNull(searchTerm(blank))
            assertTrue(store().recordSearch(blank).isEmpty())
            assertNull(saved)
        }
        assertEquals("av883362563", searchTerm(" av883362563 "))
    }

    @Test fun persistedJsonKeepsNewestUniqueTermsFirst() {
        val term = "音乐 \"现场版\"\nhttps://bili2233.cn/fa2ioJG"
        store().recordSearch(term)
        store().recordSearch("BV1fK4y1t7hj")
        store().recordSearch(" $term ")
        assertEquals(listOf(term, "BV1fK4y1t7hj"), store().loadSearchHistory())
    }

    @Test fun retainsTwentyThenRemovesOneOrAll() {
        (1..24).forEach { store().recordSearch(it.toString()) }
        val expected = (24 downTo 5).map { it.toString() }
        assertEquals(expected, store().loadSearchHistory())
        store().removeSearchHistory("13")
        assertEquals(expected - "13", store().loadSearchHistory())
        store().clearSearchHistory()
        assertEquals("[]", saved)
        assertTrue(store().loadSearchHistory().isEmpty())
    }

    @Test fun malformedSettingsCanBeOverwritten() {
        saved = "[broken"
        assertTrue(store().loadSearchHistory().isEmpty())
        store().recordSearch("音乐")
        assertEquals(listOf("音乐"), store().loadSearchHistory())
    }
}
