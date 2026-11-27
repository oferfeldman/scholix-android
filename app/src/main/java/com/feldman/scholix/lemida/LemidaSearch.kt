package com.feldman.scholix.lemida

/**
 * Forgiving search for Lemida's mixed Hebrew/English titles. Every word of the query must
 * appear somewhere in the item (title, section, course or kind), in any order, so
 * "מכניקה תרגול 3" finds "תרגול 3 - קינמטיקה" in the Mechanics course. Vowel marks, final
 * letters, quote marks (ש"ב, ש״ב) and punctuation are ignored, and a number written next to a
 * word ("ex3", "תרגיל3") matches the same number written apart.
 */
internal object LemidaSearch {
    private val marks = Regex("[\\u0591-\\u05C7]")
    private val quotes = Regex("[\"'`\\u05F3\\u05F4\\u2018\\u2019\\u201C\\u201D]")
    private val separators = Regex("[^\\p{L}\\p{N}]+")
    private val letterDigit = Regex("(?<=\\p{L})(?=\\p{N})|(?<=\\p{N})(?=\\p{L})")
    private val finals = mapOf('ך' to 'כ', 'ם' to 'מ', 'ן' to 'נ', 'ף' to 'פ', 'ץ' to 'צ')

    fun normalize(text: String): String = text.lowercase()
        .replace(marks, "").replace(quotes, "")
        .map { finals[it] ?: it }.joinToString("")
        .replace(letterDigit, " ")
        .replace(separators, " ").trim()

    fun words(query: String): List<String> = normalize(query).split(' ').filter { it.isNotEmpty() }

    /** Whether every word of every query appears in at least one of [fields]. */
    fun matches(queries: List<String>, vararg fields: String): Boolean {
        val wanted = queries.flatMap(::words)
        if (wanted.isEmpty()) return true
        val haystack = " " + fields.joinToString(" ") { normalize(it) } + " "
        return wanted.all { word ->
            // Numbers match whole numbers only, so "1" doesn't find "12"; words match inside
            // words, so Hebrew prefixes (ב, ל, ה) and plurals still count.
            if (word.all(Char::isDigit)) Regex("(?<![0-9])$word(?![0-9])").containsMatchIn(haystack)
            else haystack.contains(word)
        }
    }
}
