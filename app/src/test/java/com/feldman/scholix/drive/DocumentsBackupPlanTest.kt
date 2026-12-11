package com.feldman.scholix.drive

import com.feldman.scholix.drive.DocumentsBackupPlan.Local
import com.feldman.scholix.drive.DocumentsBackupPlan.Saved
import org.junit.Assert.assertEquals
import org.junit.Test

class DocumentsBackupPlanTest {
    private val now = 10_000_000L

    @Test fun sendsOnlyNewOrChangedSettledFilesCurrentNotesFirstRecordingsLast() {
        val local = listOf(
            Local("lecture-rewind-v1/a/1.m4a", 5_000_000, now - 600_000),
            Local("notes-v1/a/history/session-1-r1.note", 300, now - 600_000),
            Local("notes-v1/a/current.note", 900, now - 600_000),
            Local("notes-v1/b/current.note", 50, now - 600_000),      // unchanged
            Local("notes-v1/c/current.note", 70, now - 600_000),      // changed size
            Local("notes-v1/d/current.note", 80, now - 5_000),        // still being written
            Local("assistant_chats/x.json", 10, now - 600_000),
        )
        val saved = mapOf(
            "notes-v1/b/current.note" to Saved(50, now - 600_000, "id-b", "m"),
            "notes-v1/c/current.note" to Saved(60, now - 900_000, "id-c", "m"),
        )
        assertEquals(listOf(
            "notes-v1/c/current.note", "notes-v1/a/current.note",
            "notes-v1/a/history/session-1-r1.note",
            "assistant_chats/x.json",
            "lecture-rewind-v1/a/1.m4a",
        ), DocumentsBackupPlan.toUpload(local, saved, now).map { it.path })
    }

    @Test fun aFileTouchedWithoutChangingSizeIsSentAgain() {
        val local = listOf(Local("studies-v1/s/current.study", 10, now - 120_000))
        val saved = mapOf("studies-v1/s/current.study" to Saved(10, now - 999_000, "id", "m"))
        assertEquals(1, DocumentsBackupPlan.toUpload(local, saved, now).size)
        assertEquals(0, DocumentsBackupPlan.toUpload(local, mapOf("studies-v1/s/current.study" to
            Saved(10, now - 120_000, "id", "m")), now).size)
    }
}
