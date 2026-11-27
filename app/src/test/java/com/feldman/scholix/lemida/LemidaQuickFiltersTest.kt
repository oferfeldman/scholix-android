package com.feldman.scholix.lemida

import org.junit.Assert.assertEquals
import org.junit.Test

class LemidaQuickFiltersTest {
    private val all = listOf("Favourites", "Files", "Links", "Forums")
    @Test fun noChoiceShowsEveryFilter() {
        assertEquals(all, LemidaQuickFilters.read(null, all))
        assertEquals(all, LemidaQuickFilters.read("not json", all))
    }
    @Test fun chosenFiltersKeepTheirOrderAndHiddenOnesStayHidden() {
        val saved = LemidaQuickFilters.encode(listOf("Forums", "Favourites"), all)
        assertEquals(listOf("Forums", "Favourites"), LemidaQuickFilters.read(saved, all))
    }
    @Test fun filtersAddedLaterAreOfferedAndRemovedOnesDropped() {
        val saved = LemidaQuickFilters.encode(listOf("Links", "Files"), all)
        assertEquals(listOf("Links", "Files", "Recordings"), LemidaQuickFilters.read(saved, listOf("Files", "Links", "Recordings")))
    }
}
