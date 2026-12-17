package com.feldman.scholix.lemida

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LemidaLectureNotesTest {
    private fun material(title: String = "הרצאה 5 - תנע זוויתי", id: String = "900:resource:42") =
        LemidaMaterial(id, 900, "Synthetic Mechanics 77-100-01", "הרצאות", 2, title, "resource", "https://lemida.biu.ac.il/mod/resource/view.php?id=42")

    @Test fun theSameFileComesBackToTheSameNoteWhateverItsTitleBecomes() {
        val key = LemidaLectureNotes.key("1001", material())
        assertEquals(key, LemidaLectureNotes.key("1001", material(title = "הרצאה 5 (מעודכן)")))
        assertNotEquals(key, LemidaLectureNotes.key("1002", material()))
        assertNotEquals(key, LemidaLectureNotes.key("1001", material(id = "900:resource:43")))
        assertEquals(64, key.length)
    }

    @Test fun theRequestCarriesTheFilesIdentityTitleAndCourse() {
        val request = JSONObject(LemidaLectureNotes.request("1001", material()))
        assertEquals(1, request.getInt("version"))
        assertEquals(LemidaLectureNotes.key("1001", material()), request.getString("key"))
        assertEquals("הרצאה 5 - תנע זוויתי", request.getString("title"))
        assertEquals("Synthetic Mechanics 77-100-01", request.getString("course"))
        assertEquals("הרצאות", request.getString("section"))
    }

    @Test fun onlyAWellFormedReceiptNamesANote() {
        val receipt = JSONObject().put("version", 1).put("noteId", "8c0a2a8e-55b1-4a0e-9f0e-0d1c2b3a4f5e")
        assertEquals("8c0a2a8e-55b1-4a0e-9f0e-0d1c2b3a4f5e", LemidaLectureNotes.noteId(receipt.toString()))
        assertNull(LemidaLectureNotes.noteId(receipt.put("noteId", "../x").toString()))
        assertNull(LemidaLectureNotes.noteId(receipt.put("version", 2).put("noteId", "abc").toString()))
        assertNull(LemidaLectureNotes.noteId(null))
    }
}
