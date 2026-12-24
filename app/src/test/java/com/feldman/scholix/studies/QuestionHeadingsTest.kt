package com.feldman.scholix.studies

import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class QuestionHeadingsTest {
    /** Words of one line laid out right to left from the right margin, the way a Hebrew PDF places them. */
    private fun rtl(page: Int, top: Float, vararg words: String): List<PdfWord> {
        var right = .95f
        return words.map { text ->
            val width = .012f * text.length + .01f
            PdfWord(page, top, top + .015f, right - width, right, text).also { right -= width + .01f }
        }.shuffled(java.util.Random(top.toBits().toLong()))
    }

    @Test fun wordByWordHebrewSheetFindsExercisesBonusPartAndIgnoresTitleAndSubItems() {
        val words = rtl(0, .13f, "תרגיל", "בית", "5", "באינפי", "1") +
            rtl(0, .28f, "תרגיל", "מצאו", "את", "הגבולות") +
            // The number beside a tall bracket: same top as its line, lower bottom.
            listOf(PdfWord(0, .28f, .31f, .30f, .32f, ".)1")) +
            rtl(0, .31f, ".1", "an", "=") +
            rtl(0, .43f, "תרגיל", ".2", "תהי", "סדרה") +
            rtl(0, .46f, ".1", "הוכיחו", "כי") +
            rtl(0, .53f, "תרגיל", ".3", "הוכיחו") +
            rtl(0, .60f, "תרגיל", ".4") +
            rtl(1, .08f, "תרגילי", "בונוס") +
            // Formula glyphs glued on by extraction.
            rtl(1, .11f, "nתרגיל", "5.(לכל", "א)חת", "מהסדרות") +
            rtl(1, .14f, "תרגיל", ".6", "מטרת", "התרגיל")
        val found = QuestionHeadings.find(words)
        assertEquals(listOf("1", "2", "3", "4", "5", "6"), found.questions.map { it.number })
        assertEquals(listOf(null, null, null, null, "תרגילי בונוס", "תרגילי בונוס"), found.questions.map { it.section })
        assertEquals(listOf(1 to .08f), found.sections.map { it.page to it.top })
    }

    @Test fun wholeLineHeadingsKeepTheirStarAndSkipReferencesInSentences() {
        fun line(page: Int, top: Float, text: String) = PdfWord(page, top, top + .015f, .5f, .88f, text)
        val words = listOf(line(0, .12f, "תרגיל בית 3  – תנועה יחסית"), line(0, .2f, "שאלה 1 :"),
            line(0, .3f, "ענו על השאלה בעזרת שאלה 2 מהתרגול"), line(0, .64f, "שאלה 2 :"),
            line(1, .38f, "* שאלה 4:"), line(1, .1f, "שאלה 3* :"), line(1, .8f, "בשאלה 5 נעזרים בתוצאה"),
            line(2, .2f, "Question 5"), line(2, .5f, "הלאש 6:"))
        assertEquals(listOf("1", "2", "3*", "4*", "5", "6"), QuestionHeadings.find(words).questions.map { it.number })
    }

    @Test fun summarySaysHowManyQuestionsAndWhereBeforeSending() {
        val study = org.json.JSONObject("""{"sources":[{"title":"Ex6.pdf"}],"folders":[{"id":"b","title":"תרגילי בונוס"}],
            "questions":[{"number":"1"},{"number":"2"},{"number":"3","folderId":"b"}]}""")
        assertEquals("3 questions from Ex6.pdf (1 in תרגילי בונוס)", StudyBundleSummary.describe(study))
        val pages = org.json.JSONObject("""{"sources":[{"title":"scan.pdf"}],"questions":[{"number":"Page 1"},{"number":"Page 2"}]}""")
        assertEquals("No question headings were found in scan.pdf, so each of its 2 pages is a question", StudyBundleSummary.describe(pages))
    }

    @Test fun repeatedNumbersAreOneQuestion() {
        val words = rtl(0, .2f, "שאלה", "1") + rtl(0, .5f, "שאלה", "2") + rtl(1, .2f, "שאלה", "2", "(המשך)")
        assertEquals(listOf("1", "2"), QuestionHeadings.find(words).questions.map { it.number })
    }

    @Test fun aQuestionThatRunsOntoTheNextPageSkipsThatPagesHeaderAndFooter() {
        fun line(page: Int, top: Float, text: String, bottom: Float = top + .015f) = PdfWord(page, top, bottom, .2f, .88f, text)
        // The same university and course banner on every page, a page number at the foot of each.
        // The logo is an image that reaches below the banner's text.
        val banner = (0..2).flatMap { page -> listOf(line(page, .05f, "אוניברסיטה | המחלקה לפיזיקה | מכניקה – 86115", .07f),
            PdfWord(page, .007f, .088f, .06f, .16f, "$IMAGE_MARK 0.10×0.08"), line(page, .95f, "${page + 1}")) }
        val words = banner + listOf(line(0, .12f, "תרגיל בית 6"),
            line(0, .2f, "שאלה 1 :"), line(0, .7f, "שאלה 2 :"), line(0, .85f, "נתון גוף"),
            // Question 2 continues at the top of page 2; question 3 sits right under the banner on page 2 and
            // question 4 starts right under the banner on page 3, so 3 ends exactly at the foot of page 2.
            line(1, .11f, "המשך הנתונים"), line(1, .5f, "שאלה 3 :"), line(1, .6f, "חשבו"),
            line(2, .1081f, "שאלה 4 :"), line(2, .3f, "הוכיחו"))
        val printed = QuestionHeadings.find(words)
        assertEquals(listOf("1", "2", "3", "4"), printed.questions.map { it.number })
        val crops = QuestionCrops.of(printed, words, 3)
        assertEquals(listOf(PageBand(0, .19f, .695f)), crops[0])
        // Ends above page 1's number, continues below page 2's banner.
        assertEquals(listOf(PageBand(0, .69f, .945f), PageBand(1, .096f, .495f)), crops[1].map { it.rounded() })
        assertEquals("No strip of the next page's banner", listOf(PageBand(1, .49f, .945f)), crops[2].map { it.rounded() })
        assertEquals(listOf(PageBand(2, .0981f, .945f)), crops[3].map { it.rounded() })
    }

    @Test fun headingsAtTheTopOfSeveralPagesAreNotTakenForAHeader() {
        fun line(page: Int, top: Float, text: String) = PdfWord(page, top, top + .015f, .5f, .88f, text)
        // Figures of different sizes at the top of two pages are not a repeated logo either.
        val words = listOf(line(0, .05f, "שאלה 1 :"), line(0, .5f, "נתון"), line(1, .05f, "שאלה 2 :"),
            line(1, .5f, "נתון"), line(2, .05f, "שאלה 3 :"),
            PdfWord(1, 0f, .03f, .2f, .5f, "$IMAGE_MARK 0.30×0.03"), PdfWord(2, 0f, .03f, .2f, .6f, "$IMAGE_MARK 0.40×0.03"))
        val printed = QuestionHeadings.find(words)
        val crops = QuestionCrops.of(printed, words, 3)
        assertEquals(listOf(PageBand(0, .04f, 1f), PageBand(1, 0f, .045f)), crops[0].map { it.rounded() })
    }

    @Test fun aPartTitleEndsTheQuestionBeforeItEvenAtTheFootOfAnEarlierPage() {
        fun line(page: Int, top: Float, text: String, size: Float = 12f) = PdfWord(page, top, top + .015f, .2f, .88f, text, size)
        val words = (0..2).map { line(it, .05f, "Physics | 2027") } + listOf(
            line(0, .10f, "Scattering", 16f), line(0, .13f, "Question 1:", 14f), line(0, .17f, "A ball."),
            // The next page starts with a part title: nothing of it belongs to question 1.
            line(1, .10f, "Centre of mass", 16f), line(1, .13f, "Question 2:", 14f), line(1, .17f, "Two balls."),
            line(1, .33f, "Question 3:", 14f), line(1, .37f, "A rocket."), line(1, .88f, "Angular momentum", 16f),
            line(2, .10f, "Question 4:", 14f), line(2, .14f, "A pendulum."))
        val crops = QuestionCrops.of(QuestionHeadings.find(words), words, 3).map { bands -> bands.map { it.rounded() } }
        assertEquals(listOf(PageBand(0, .12f, 1f)), crops[0])
        assertEquals(listOf(PageBand(1, .12f, .325f)), crops[1])
        assertEquals(listOf(PageBand(1, .32f, .875f)), crops[2])
        assertEquals(listOf(PageBand(2, .09f, 1f)), crops[3])
        // Text of the question's own size, or of an unknown one, stays with the question it follows.
        val plain = words.map { it.copy(size = 0f) }
        assertEquals(PageBand(1, .32f, 1f), QuestionCrops.of(QuestionHeadings.find(plain), plain, 3)[2].first().rounded())
    }

    @Test fun aFigureBesideTheTextIsKeptWholeAndAPageNumberIsNotContent() {
        fun line(top: Float, text: String, size: Float = 12f) = PdfWord(0, top, top + .015f, .5f, .88f, text, size)
        val words = listOf(line(.10f, "Question 1:", 14f), line(.14f, "A pendulum."), line(.18f, "Find its period."),
            // As large as the headings, and larger than the text: still a title.
            line(.26f, "Pulleys", 14f), line(.29f, "Question 2:", 14f), line(.33f, "Two masses."), line(.36f, "Find the tension."),
            line(.95f, "- 1 -"))
        val figure = PdfWord(0, .11f, .285f, .1f, .3f, "$IMAGE_MARK 0.20×0.18")
        fun crops(all: List<PdfWord>) = QuestionCrops.of(QuestionHeadings.find(words), all, 1).map { it.single().rounded() }
        assertEquals(listOf(PageBand(0, .09f, .255f), PageBand(0, .28f, .945f)), crops(words))
        assertEquals(PageBand(0, .09f, .289f), crops(words + figure)[0])
        // A figure that is mostly the next question's does not stretch this one.
        assertEquals(PageBand(0, .09f, .255f), crops(words + figure.copy(top = .25f, bottom = .4f))[0])
    }

    @Test fun blankPaperIsCutFromBelowAQuestionButNothingDrawnIs() {
        val rows = BooleanArray(1000) { it in 340..450 || it in 600..640 }
        val band = PageBand(0, .33f, 1f)
        // The figure at 600..640 is the last thing drawn.
        assertEquals(listOf(PageBand(0, .33f, .653f)), QuestionCrops.trimmed(listOf(band)) { rows }.map { it.rounded() })
        assertEquals(listOf(PageBand(0, .33f, .463f)), QuestionCrops.trimmed(listOf(band.copy(bottom = .5f))) { rows }.map { it.rounded() })
        assertEquals(listOf(band), QuestionCrops.trimmed(listOf(band)) { null })
        // Ink up to the edge: the band stays as it was.
        assertEquals(listOf(band), QuestionCrops.trimmed(listOf(band)) { BooleanArray(1000) { true } })
        // A continuation loses the space above it too, and goes when it is blank.
        assertEquals(listOf(PageBand(0, .33f, .653f), PageBand(1, .328f, .653f)),
            QuestionCrops.trimmed(listOf(band, PageBand(1, .1f, 1f), PageBand(2, .1f, 1f))) { if (it == 2) BooleanArray(1000) else rows }.map { it.rounded() })
        assertEquals(listOf(band), QuestionCrops.trimmed(listOf(band)) { BooleanArray(1000) })
    }

    private fun PageBand.rounded() = PageBand(page, Math.round(top * 10000) / 10000f, Math.round(bottom * 10000) / 10000f)

    /**
     * Optional check against real homework PDFs, which stay outside source control: point
     * SCHOLIX_PDF_WORDS at a folder of word dumps (page, top, bottom, left, right, text per line, tab separated).
     */
    @Test fun privateWordDumpsPrintTheQuestionsFound() {
        val directory = System.getenv("SCHOLIX_PDF_WORDS")?.let(::File)
        assumeTrue(directory?.isDirectory == true)
        directory!!.listFiles { file -> file.extension == "tsv" }!!.sorted().forEach { file ->
            val words = file.readLines(Charsets.UTF_8).mapNotNull { row ->
                val cells = row.split('\t')
                if (cells.size < 6) null else PdfWord(cells[0].toInt(), cells[1].toFloat(), cells[2].toFloat(),
                    cells[3].toFloat(), cells[4].toFloat(), cells.drop(5).joinToString("\t"))
            }
            val found = QuestionHeadings.find(words.filterNot { it.text.startsWith(IMAGE_MARK) })
            val crops = QuestionCrops.of(found, words, words.maxOf { it.page } + 1)
            File(directory, file.nameWithoutExtension + ".found.txt").writeText(
                found.questions.zip(crops).joinToString("\n") { (it, bands) ->
                    "${it.number}\tpage ${it.page + 1}\t${"%.3f".format(it.top)}\t${it.section.orEmpty()}\t" +
                        bands.joinToString(" ") { band -> "p${band.page + 1}:${"%.3f".format(band.top)}-${"%.3f".format(band.bottom)}" }
                },
                Charsets.UTF_8)
        }
    }
}
