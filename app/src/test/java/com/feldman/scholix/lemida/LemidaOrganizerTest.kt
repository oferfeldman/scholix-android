package com.feldman.scholix.lemida

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class LemidaOrganizerTest {
    private fun day(year: Int, month: Int, day: Int = 1) = LocalDate.of(year, month, day).atStartOfDay(LemidaDue.zone).toEpochSecond()
    private fun course(id: Int, start: Long = 0, name: String = "Course $id") = LemidaCourse(id, name, start = start)
    private fun item(course: Int, number: Int, section: Int = 0, type: String = "resource") =
        LemidaMaterial("$course:$type:$number", course, "Course $course", "Section $section", section, "Item $number", type, "${LemidaParser.BASE}/mod/$type/view.php?id=$number")
    private val now = day(2026, 12, 22) * 1000

    @Test fun thisSemesterLeadsAndFinishedOnesFold() {
        val courses = listOf(course(1, day(2026, 7)), course(2, day(2026, 10)), course(3, day(2026, 10)), course(4, day(2026, 10), "לומדה"), course(5, day(2026, 7)))
        val materials = courses.flatMap { c -> (1..3).map { item(c.id, c.id * 10 + it) } }
        val groups = LemidaOrganizer.groups(courses, setOf(5), materials, emptyList(), now)
        assertEquals(listOf("Favourites", "Semester A · 2026–27", "Summer semester · 2025–26", "Little or nothing posted"), groups.map { it.title })
        assertEquals(listOf(listOf(5), listOf(3, 2), listOf(1), listOf(4)), groups.map { g -> g.courses.map { it.id } })
        assertEquals(listOf(false, false, true, true), groups.map { it.folded })
        assertEquals(courses.map { it.id }.toSet(), groups.flatMap { g -> g.courses.map { it.id } }.toSet())
    }

    @Test fun coursesSavedBeforeDatesWereReadShareOneOpenHeading() {
        val group = LemidaOrganizer.groups(listOf(course(1), course(2)), emptySet(), listOf(item(1, 1), item(1, 2), item(2, 3), item(2, 4)), emptyList(), now).single()
        assertEquals("Your courses", group.title)
        assertEquals(listOf(2, 1), group.courses.map { it.id })
        // Nothing read yet: nothing is called empty.
        assertEquals("Your courses", LemidaOrganizer.groups(listOf(course(1)), emptySet(), emptyList(), emptyList(), now).single().title)
    }

    @Test fun sectionsKeepLemidasOrderAndTheLatestIsCurrent() {
        val materials = listOf(item(1, 5, 0), item(1, 90, 1), item(1, 95, 1), item(1, 99, 2, "label"), item(1, 7, 2))
        val sections = LemidaOrganizer.sections(materials)
        assertEquals(listOf(0, 1, 2), sections.map { it.index })
        assertEquals(1, LemidaOrganizer.current(sections)?.index)
        assertEquals(listOf(95L, 90L), LemidaOrganizer.newest(materials, 2).map { LemidaOrganizer.number(it.id) })
    }

    @Test fun semestersFollowTheIsraeliYear() {
        assertEquals("Semester B · 2026–27", LemidaOrganizer.term(day(2027, 3))?.name)
        assertEquals("Semester A · 2026–27", LemidaOrganizer.term(day(2027, 1))?.name)
        assertNull(LemidaOrganizer.term(0))
    }

    @Test fun courseDetailsSurviveSavingAndOldSavesStillRead() {
        val course = LemidaCourse.fromMoodle(JSONObject("""{"id":4,"fullname":"A &amp; B","shortname":"AB-1","coursecategory":"Physics","startdate":100,"enddate":200}"""))
        assertEquals(LemidaCourse(4, "A & B", "AB-1", "Physics", 100, 200), course)
        assertEquals(listOf(course), LemidaCourse.decode(LemidaCourse.encode(listOf(course))))
        assertEquals(listOf(LemidaCourse(1, "Old")), LemidaCourse.decode("""[{"id":1,"name":"Old"}]"""))
    }

    private val folder = LemidaMaterial("1:folder:9", 1, "Course", "Aids", 3, "My lectures", "folder", "${LemidaParser.BASE}/mod/folder/view.php?id=9")
    private fun page(body: String) = "<body><a href='${LemidaParser.BASE}/login/logout.php?x=1'>out</a><main id='region-main'>$body</main></body>"

    @Test fun aFoldersFilesKeepTheirOrderPathAndIdentity() {
        val base = "${LemidaParser.BASE}/pluginfile.php/55/mod_folder/content"
        val files = LemidaFolder.files(page("""
            <a href="$base/3/Lesson%201%20-%20Vectors.pdf?forcedownload=1"><span class="fp-filename">Lesson 1 - Vectors.pdf</span></a>
            <a href="$base/3/Lesson%201%20-%20Vectors.pdf?forcedownload=1">again</a>
            <a href="$base/3/Extra/code.zip?forcedownload=1">code.zip</a>
            <a href="https://evil.example/pluginfile.php/55/mod_folder/content/3/x.pdf">x</a>
            <a href="${LemidaParser.BASE}/mod/folder/download_folder.php?id=9">all</a>"""), folder)
        assertEquals(listOf("1:folder:9/Lesson 1 - Vectors.pdf", "1:folder:9/Extra/code.zip"), files.map { it.id })
        assertEquals(listOf("Lesson 1 - Vectors", "code.zip"), files.map { it.title })
        assertEquals(listOf("My lectures", "Extra"), files.map { it.section })
        assertEquals(listOf(true, false), files.map(LemidaFolder::isPdf))
        assertTrue(files.all { LemidaPdf.allowedUrl(it.url) })
        assertEquals(files, LemidaMaterial.decode(LemidaMaterial.encode(files)))
        assertEquals(9L, LemidaOrganizer.number(files.first().id))
    }

    @Test fun aSignedOutFolderPageIsNotAnEmptyFolder() {
        assertThrows(LemidaSessionExpired::class.java) { LemidaFolder.files("<body class='notloggedin'></body>", folder) }
        assertTrue(LemidaFolder.files(page("<p>Nothing</p>"), folder).isEmpty())
    }
}
