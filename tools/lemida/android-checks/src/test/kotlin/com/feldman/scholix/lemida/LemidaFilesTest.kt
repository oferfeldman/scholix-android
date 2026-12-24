package com.feldman.scholix.lemida

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LemidaFilesTest {
    @get:Rule val folder = TemporaryFolder()
    private var time = 1_000_000_000_000L
    private fun LemidaFiles.save(url: String, size: Int) =
        keep("42", url, begin("42").apply { writeText("%PDF-" + "x".repeat(size)) })

    @Test fun leastRecentFilesGoWhenOverTheLimit() {
        val files = LemidaFiles(folder.root, limit = 250) { time }
        files.save("a", 95); time += 1_000
        files.save("b", 95); time += 1_000
        files.save("c", 95)
        assertNull(files.find("42", "a")); assertNotNull(files.find("42", "b")); assertNotNull(files.find("42", "c"))
    }

    @Test fun replacedCopyStaysReadableForAWhile() {
        val files = LemidaFiles(folder.root) { time }
        val first = files.save("a", 10); time += 1_000
        val second = files.save("a", 20)
        assertTrue(first.exists()); assertEquals(second, files.find("42", "a"))
        time += 2 * 60 * 60 * 1000
        files.save("b", 10)
        assertFalse(first.exists()); assertTrue(second.exists())
    }

    @Test fun damagedCopyIsNotOpened() {
        val files = LemidaFiles(folder.root) { time }
        files.save("a", 10).writeText("")
        assertNull(files.find("42", "a"))
    }
}
