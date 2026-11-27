package com.feldman.scholix.lemida

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LemidaSearchTest {
    @Test fun wordsMatchInAnyOrderAcrossFields() {
        assertTrue(LemidaSearch.matches(listOf("3 תרגיל מכניקה"), "תרגיל 3", "מכניקה"))
        assertFalse(LemidaSearch.matches(listOf("תרגיל 4"), "תרגיל 3", "מכניקה"))
    }
    @Test fun hebrewMarksFinalLettersAndQuotesAreIgnored() {
        assertTrue(LemidaSearch.matches(listOf("שב"), "ש\"ב 2"))
        assertTrue(LemidaSearch.matches(listOf("ש״ב"), "ש\"ב 2"))
        assertTrue(LemidaSearch.matches(listOf("פתרונ"), "פתרון"))
        assertTrue(LemidaSearch.matches(listOf("שָׁלוֹם"), "שלום"))
    }
    @Test fun numbersMatchWholeNumbersEvenWhenWrittenTogether() {
        assertTrue(LemidaSearch.matches(listOf("ex 3"), "Ex3 - vectors"))
        assertTrue(LemidaSearch.matches(listOf("תרגיל3"), "תרגיל 3"))
        assertFalse(LemidaSearch.matches(listOf("1"), "Lecture 12"))
        assertTrue(LemidaSearch.matches(listOf("12"), "Lecture 12"))
    }
    @Test fun prefixesAndCaseStillMatch() {
        assertTrue(LemidaSearch.matches(listOf("תרגיל"), "לתרגיל הבית"))
        assertTrue(LemidaSearch.matches(listOf("HOMEWORK"), "homework 2"))
    }
    @Test fun emptyQueriesMatchEverything() {
        assertTrue(LemidaSearch.matches(listOf("", "  "), "anything"))
        assertEquals(emptyList<String>(), LemidaSearch.words(" - "))
    }
}
