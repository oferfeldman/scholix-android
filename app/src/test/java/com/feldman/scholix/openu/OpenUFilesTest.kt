package com.feldman.scholix.openu

import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OpenUFilesTest {
    @get:Rule val folder = TemporaryFolder()
    private var time = System.currentTimeMillis()
    private var downloads = 0
    private val course = "https://opal.openu.ac.il/pluginfile.php/1/mod_resource/content/2/unit.pdf"

    private fun files(limit: Long = 1_000) = OpenUFiles(folder.root, limit) { time }
    private fun OpenUFiles.get(url: String = course, account: String = "a", name: String = "unit.pdf", text: String = "%PDF-1") =
        runBlocking { open(account, url, name) { downloads++; it.writeText(text); "application/pdf" } }

    @Test fun openedAgainWithoutDownloading() {
        val first = files().get()
        time += 60_000
        assertEquals(first, files().get(text = "other"))
        assertEquals(1, downloads)
        assertEquals("unit.pdf", first.file.name)
        assertEquals("application/pdf", first.mimeType)
        files().get(account = "b")
        assertEquals(2, downloads)
    }

    @Test fun aDayLaterItAsksAgainAndKeepsTheOldCopyWhenThatFails() {
        val first = files().get()
        time += OpenUFiles.FRESH_MS
        val offline = runBlocking { files().open("a", course, "unit.pdf") { throw IOException("offline") } }
        assertEquals(first, offline)
        val updated = files().get(text = "%PDF-2")
        assertEquals("%PDF-2", updated.file.readText())
        assertEquals(updated, files().get())
        assertEquals(2, downloads)
        assertThrows(CancellationException::class.java) {
            time += OpenUFiles.FRESH_MS
            runBlocking { files().open("a", course, "unit.pdf") { throw CancellationException() } }
        }
    }

    @Test fun whatCanChangeUnderItsAddressIsAlwaysDownloaded() {
        listOf("https://opal.openu.ac.il/draftfile.php/5/user/draft/9/a.pdf",
            "https://opal.openu.ac.il/pluginfile.php/1/assignsubmission_file/submission_files/3/a.pdf",
            "https://opal.openu.ac.il/pluginfile.php/1/assignfeedback_file/feedback_files/3/a.pdf",
            "https://opal.openu.ac.il/mod/ouilassign/view/a.pdf",
            "https://sheilta.apps.openu.ac.il/Main/api/coursesApi/downloadScanned?id=1").forEach { url ->
            val before = downloads
            files().get(url, text = "old")
            time += 1
            assertEquals("new", files().get(url, text = "new").file.readText())
            assertEquals(url, before + 2, downloads)
            assertThrows(IOException::class.java) { runBlocking { files().open("a", url, "unit.pdf") { throw IOException("offline") } } }
        }
        assertTrue(OpenUFiles.keeps(course))
    }

    @Test fun oldCopiesAreDroppedOnceNobodyCanBeReadingThem() {
        // What earlier versions left: a new folder for every tap, never removed.
        val legacy = File(folder.root, "3f0c0b52-0000-4000-8000-000000000000").apply { mkdirs() }
        File(legacy, "unit.pdf").writeText("x".repeat(90))
        legacy.setLastModified(time - 3 * 60 * 60 * 1000L)
        val first = files(limit = 60).get(text = "y".repeat(30))
        assertFalse(legacy.exists())
        time += 60_000
        files(limit = 60).get("$course?second", text = "z".repeat(30))
        assertTrue("just opened", first.file.exists())
        time += 2 * 60 * 60 * 1000L
        files(limit = 60).get("$course?third", text = "w".repeat(30))
        assertFalse(first.file.exists())
        assertTrue(folder.root.listFiles()!!.none { it.extension == "part" })
    }

    @Test fun theNameIsFinishedOnceTheTypeIsKnown() = runBlocking {
        val opened = files().open("a", course, "Unit 1", named = { "Unit 1.pdf" }) { it.writeText("%PDF-1"); "application/pdf" }
        assertEquals("Unit 1.pdf", opened.file.name)
        assertEquals(opened, files().open("a", course, "Unit 1", named = { "Unit 1.pdf" }) { error("not downloaded again") })
    }
}
