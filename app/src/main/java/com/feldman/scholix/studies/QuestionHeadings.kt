package com.feldman.scholix.studies

/** One run of text as the PDF places it, in fractions of its page (top/bottom from the page's top); [size] in points, 0 if unknown. */
internal data class PdfWord(val page: Int, val top: Float, val bottom: Float, val left: Float, val right: Float, val text: String,
    val size: Float = 0f)

/** Where a printed question starts. [section] is the heading of the part it is printed under, such as bonus exercises. */
internal data class QuestionHeading(val number: String, val page: Int, val top: Float, val section: String? = null)

/** Where a part such as "תרגילי בונוס" starts; it ends the question before it. */
internal data class SectionHeading(val title: String, val page: Int, val top: Float)

internal data class PrintedQuestions(val questions: List<QuestionHeading>, val sections: List<SectionHeading>)

/**
 * Finds the printed question headings of a homework sheet: "שאלה 3:", "תרגיל .2", "* שאלה 4:", "Question 1".
 * PDF text extraction often hands Hebrew over one word at a time, so words are first put back into lines
 * by their position, in reading order, and only the start of a line can be a heading. References inside
 * sentences ("בשאלה 3", "ראו שאלה 2") and titles ("תרגיל בית 5") are not headings.
 */
internal object QuestionHeadings {
    private val hebrewWords = setOf("שאלה", "תרגיל")
    private val latinWords = setOf("question", "exercise", "problem")
    private val numberToken = Regex("^[.():\\-]*(\\d{1,3})(\\*?)[.():\\-]*(\\*?)$")
    // A number glued to the next word by extraction: "5.(לכל".
    private val numberThenWord = Regex("^[.():\\-]*(\\d{1,3})(\\*?)[.():\\-]+(\\*?).*$")
    private val glued = Regex("^(?:(\\d{1,3})(שאלה|תרגיל)|(שאלה|תרגיל)(\\d{1,3}))[.:]?$")
    // Not \b: Java's word boundary doesn't treat Hebrew letters as word characters.
    private val section = Regex("^(?:(?:תרגילי|שאלות)\\s+(?:בונוס|רשות|אתגר)|bonus(?:\\s+(?:questions|exercises|problems))?)[:.]?(?:\\s.*)?$",
        RegexOption.IGNORE_CASE)
    private val hebrew = Regex("[\\u0590-\\u05FF]")

    fun find(words: List<PdfWord>): PrintedQuestions {
        val questions = mutableListOf<QuestionHeading>()
        val sections = mutableListOf<SectionHeading>()
        for (line in lines(words)) {
            val tokens = line.flatMap { it.text.trim().split(Regex("\\s+")) }.filter { it.isNotEmpty() }
            if (tokens.isEmpty()) continue
            val top = line.minOf { it.top }
            val page = line.first().page
            val text = tokens.joinToString(" ")
            if (section.matches(text) && text.length <= 60) {
                sections += SectionHeading(text.trimEnd(':', '.', ' '), page, top)
                continue
            }
            val expected = (questions.lastOrNull()?.number?.trimEnd('*')?.toIntOrNull() ?: 0) + 1
            heading(tokens, expected)?.let { number ->
                if (questions.none { it.number.trimEnd('*') == number.trimEnd('*') })
                    questions += QuestionHeading(number, page, top, sections.lastOrNull()?.title)
            }
        }
        return PrintedQuestions(questions, sections)
    }

    /** The question number when [tokens] (one line, in reading order) start with a heading. */
    private fun heading(tokens: List<String>, expected: Int): String? {
        var index = 0
        var starred = false
        while (index < tokens.size && tokens[index].all { it == '*' || it == '•' || it == '(' || it == ')' }) {
            starred = starred || '*' in tokens[index]; index++
        }
        val first = tokens.getOrNull(index) ?: return null
        glued.matchEntire(first)?.let { match ->
            val number = match.groupValues[1].ifEmpty { match.groupValues[4] }
            return number + if (starred) "*" else ""
        }
        if (!isHeadingWord(first)) return null
        val next = tokens.getOrNull(index + 1)
        // "תרגיל בית 5" is the sheet's title, not a question.
        if (next == null || next == "בית" || next == "ביתי") return null
        (numberToken.matchEntire(next) ?: numberThenWord.matchEntire(next))?.let { match ->
            val star = starred || match.groupValues[2].isNotEmpty() || match.groupValues[3].isNotEmpty() ||
                tokens.getOrNull(index + 2)?.startsWith("*") == true
            return match.groupValues[1] + if (star) "*" else ""
        }
        // The number can be laid out away from the word ("תרגיל מצאו את ... .1"): accept only the one expected next.
        val elsewhere = tokens.drop(index + 1).mapNotNull { numberToken.matchEntire(it)?.groupValues?.get(1) }
        return if (isHebrewWord(first) && expected.toString() in elsewhere) expected.toString() + if (starred) "*" else "" else null
    }

    private fun isHeadingWord(token: String): Boolean {
        val word = token.trim(':', '.', ',', ')', '(').lowercase()
        return word in latinWords || isHebrewWord(token)
    }

    private fun isHebrewWord(token: String): Boolean {
        // Only the Hebrew letters count: extraction can glue a symbol from a formula above onto the word ("nתרגיל").
        val word = token.filter { it in 'א'..'ת' }
        // Some PDFs store Hebrew in visual order, so the word comes out reversed.
        return word in hebrewWords || word.reversed() in hebrewWords
    }

    /** Words grouped into lines by page and baseline, each in reading order (right to left when it has Hebrew). */
    fun lines(words: List<PdfWord>): List<List<PdfWord>> {
        val lines = mutableListOf<MutableList<PdfWord>>()
        for (word in words.filter { it.text.isNotBlank() }.sortedWith(compareBy({ it.page }, { it.bottom }))) {
            // Same baseline, or the same top: a number set beside a tall bracket ends lower than its line.
            val line = lines.lastOrNull { line -> line.first().page == word.page &&
                (kotlin.math.abs(line.first().bottom - word.bottom) < 0.006f || kotlin.math.abs(line.first().top - word.top) < 0.004f) }
            if (line != null) line += word else lines += mutableListOf(word)
        }
        return lines.map { line ->
            if (line.any { hebrew.containsMatchIn(it.text) }) line.sortedByDescending { it.right } else line.sortedBy { it.left }
        }
    }
}

/** Starts the placeholder word for an image drawn on the page; its text is the image's size. */
internal const val IMAGE_MARK = '\uFFFC'

/** A slice of one page; [top] and [bottom] are fractions of the page height. */
internal data class PageBand(val page: Int, val top: Float, val bottom: Float)

/**
 * Where each printed question is on the pages. A question ends where the next question or part begins. When it
 * runs onto another page it continues below that page's running header (the university and course line every
 * page repeats) and stops above the running footer, so the banner never lands in the middle of a question, and a
 * question that ends exactly at the foot of its page gets no strip of the next page's header at all. A title
 * printed over the next question ("תנע זוויתי") belongs to what follows it, wherever on the page before it stands.
 */
internal object QuestionCrops {
    private const val HEADER_BAND = .16f
    private const val FOOTER_BAND = .88f

    fun of(printed: PrintedQuestions, words: List<PdfWord>, pageCount: Int): List<List<PageBand>> {
        val headings = (printed.questions.map { it.page to it.top } + printed.sections.map { it.page to it.top }).toSet()
        // An image is a line of its own: grouped with text it could hide a heading or join the header.
        val (images, text) = words.partition { it.text.startsWith(IMAGE_MARK) }
        val lines = (QuestionHeadings.lines(text) + images.map { listOf(it) })
            .filter { (it.first().page to it.minOf { w -> w.top }) !in headings }
        val headerBottom = margins(lines.filter { it.maxOf { w -> w.bottom } <= HEADER_BAND }, fromTop = true)
        val footerTop = margins(lines.filter { it.minOf { w -> w.top } >= FOOTER_BAND }, fromTop = false)
        val ordered = printed.questions
        val titles = titles(printed, text)
        return ordered.mapIndexed { index, start ->
            val end = (ordered.drop(index + 1).map { it.page to it.top } + printed.sections.map { it.page to it.top } + titles)
                .filter { (page, top) -> page > start.page || page == start.page && top > start.top }
                .minWithOrNull(compareBy({ it.first }, { it.second }))
            (start.page..(end?.first ?: (pageCount - 1))).mapNotNull { page ->
                val top = if (page == start.page) (start.top - .01f).coerceAtLeast(0f)
                    else headerBottom[page]?.let { it + .008f } ?: 0f
                val limit = if (page == end?.first) (end.second - .005f).coerceAtMost(1f)
                    else footerTop[page]?.let { it - .005f } ?: 1f
                // A figure set beside the text may reach below where the next title starts; it is kept whole.
                val bottom = images.filter { it.page == page && it.top >= top && (it.top + it.bottom) / 2 < limit }
                    .maxOfOrNull { (it.bottom + .004f).coerceAtMost(1f) }?.coerceAtLeast(limit) ?: limit
                // The header sits above [top], so any text between is the question's own.
                val content = words.any { it.page == page && it.text.isNotBlank() && it.top >= top && it.bottom <= bottom + .002f }
                when {
                    bottom <= top -> null
                    // What is left of a continuation page above the next heading is only the header's margin.
                    page != start.page && bottom - top < .03f && !content -> null
                    else -> PageBand(page, top, bottom)
                }
            }
        }
    }

    /**
     * Lines set at least as large as the question heading straight after them, and larger than the running text,
     * with nothing in between but each other.
     */
    private fun titles(printed: PrintedQuestions, text: List<PdfWord>): List<Pair<Int, Float>> {
        val lines = QuestionHeadings.lines(text).map { line -> Triple(line.first().page, line.minOf { it.top }, line.maxOf { it.size }) }
            .sortedWith(compareBy({ it.first }, { it.second }))
        val body = text.map { it.size }.sorted().let { it.getOrElse(it.size / 2) { 0f } }
        return printed.questions.flatMap { question ->
            val at = lines.indexOfFirst { it.first == question.page && it.second == question.top }
            val size = lines.getOrNull(at)?.third ?: 0f
            if (size <= 0f) return@flatMap emptyList()
            // The page number and the running header stand between a title at the foot of a page and its question on the next.
            val before = lines.take(at).filterNot { it.third < size * .98f && (it.first == question.page && it.second < HEADER_BAND ||
                it.first < question.page && it.second >= FOOTER_BAND) }
            before.takeLastWhile { it.third >= size * .98f && it.third > body * 1.05f }.map { it.first to it.second }
        }
    }

    /**
     * [bands] cut to what is printed in them. [ink] tells for each row of a page, top to bottom, whether anything is
     * drawn there (text, figures and lines alike), or null when the page could not be drawn, which leaves its band whole.
     */
    fun trimmed(bands: List<PageBand>, ink: (Int) -> BooleanArray?): List<PageBand> = bands.mapIndexedNotNull { index, band ->
        val rows = ink(band.page)?.takeIf { it.isNotEmpty() } ?: return@mapIndexedNotNull band
        val inside = (band.top * rows.size).toInt().coerceIn(rows.indices)..(band.bottom * rows.size).toInt().coerceIn(rows.indices)
        val first = inside.firstOrNull { rows[it] }
        val last = inside.lastOrNull { rows[it] }
        when {
            // A question always keeps where it starts; a blank continuation of it is nothing.
            first == null || last == null -> band.takeIf { index == 0 }
            else -> band.copy(
                top = if (index == 0) band.top else maxOf(band.top, first.toFloat() / rows.size - MARGIN),
                bottom = minOf(band.bottom, (last + 1f) / rows.size + MARGIN))
        }
    }

    private const val MARGIN = .012f

    /**
     * Per page, the edge of the lines that repeat (numbers aside, so page numbers count) on at least two pages,
     * taken from the page edge inward until the first line that is the page's own.
     */
    private fun margins(band: List<List<PdfWord>>, fromTop: Boolean): Map<Int, Float> {
        // An image is the same logo only at the same place and size; text may differ in its numbers (page 2, page 3).
        fun key(line: List<PdfWord>) = line.singleOrNull()?.takeIf { it.text.startsWith(IMAGE_MARK) }
            ?.let { "%s %.2f %.2f %.2f %.2f".format(java.util.Locale.ROOT, it.text, it.left, it.top, it.right, it.bottom) }
            ?: line.joinToString(" ") { it.text }.replace(Regex("\\d+"), "#").replace(Regex("\\s+"), " ").trim()
        val pagesByKey = band.groupBy(::key).mapValues { (_, lines) -> lines.map { it.first().page }.toSet() }
        return band.groupBy { it.first().page }.mapNotNull { (page, lines) ->
            val inward = if (fromTop) lines.sortedBy { it.minOf { w -> w.top } } else lines.sortedByDescending { it.maxOf { w -> w.bottom } }
            val running = inward.takeWhile { pagesByKey.getValue(key(it)).size >= 2 ||
                !fromTop && it.joinToString("") { word -> word.text }.trim(' ', '-', '–') == "${page + 1}" }
            if (running.isEmpty()) null
            else page to if (fromTop) running.maxOf { it.maxOf { w -> w.bottom } } else running.minOf { it.minOf { w -> w.top } }
        }.toMap()
    }
}
