package com.feldman.scholix.openu

import com.feldman.motion.MotionSymbols
import org.junit.Assert.assertEquals
import org.junit.Test

class OpenUDetailSymbolsTest {
    @Test fun detailRowsGetTheSymbolOfTheirHebrewOrEnglishLabel() {
        assertEquals(MotionSymbols.ic_grade, fieldSymbol("ציון"))
        assertEquals(MotionSymbols.ic_grade, fieldSymbol("Grade"))
        assertEquals(MotionSymbols.ic_scale, fieldSymbol("משקל המטלה"))
        assertEquals(MotionSymbols.ic_event, fieldSymbol("תאריך אחרון להגשה"))
        assertEquals(MotionSymbols.ic_event, fieldSymbol("Exam date"))
        assertEquals(MotionSymbols.ic_info, fieldSymbol("Status"))
        assertEquals(MotionSymbols.ic_person, fieldSymbol("שם הבודק"))
        assertEquals(MotionSymbols.ic_notes, fieldSymbol("משהו אחר"))
    }

    @Test fun attachmentsGetTheSymbolOfTheirFileType() {
        assertEquals(MotionSymbols.ic_picture_as_pdf, fileSymbol("מטלה 11.PDF"))
        assertEquals(MotionSymbols.ic_folder_zip, fileSymbol("solution.zip"))
        assertEquals(MotionSymbols.ic_code, fileSymbol("ex1.py"))
        assertEquals(MotionSymbols.ic_description, fileSymbol("notes.docx"))
        assertEquals(MotionSymbols.ic_description, fileSymbol("no extension"))
    }
}
