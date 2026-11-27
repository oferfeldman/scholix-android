package com.feldman.scholix.lemida

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Synthetic course state shaped like Moodle's core_courseformat_get_state "section" and "cm" entries. */
class LemidaMaterialsTest {
    private fun module(cm: Int, type: String, id: Int, name: String, section: Int, visible: Boolean = true) =
        """{"id":"$cm","name":"$name","sectionid":"$section","uservisible":$visible,
            "url":"https://lemida.biu.ac.il/mod/$type/view.php?id=$id"}"""

    private fun section(id: Int, title: String, vararg cms: Int) =
        """{"id":"$id","title":"$title","cmlist":[${cms.joinToString(",") { "\"$it\"" }}]}"""

    private val state = """{
        "section":[${section(1, "כללי", 10)},${section(2, "הרצאות", 21, 20)},${section(3, "תרגולים", 30, 31, 32)},${section(4, "לוח", 40)}],
        "cm":[
            ${module(10, "forum", 100, "הודעות", 1)},
            ${module(20, "resource", 200, "הרצאה 1", 2)},
            ${module(21, "resource", 201, "סילבוס", 2)},
            ${module(30, "resource", 300, "תרגול 1 - קינמטיקה", 3)},
            ${module(31, "assign", 301, "תרגיל בית 1", 3)},
            ${module(32, "folder", 302, "תרגולים נוספים", 3, visible = false)},
            ${module(40, "url", 400, "לוח מהשיעור", 4)},
            {"id":"41","name":"<p>הקלטות השיעורים בפנופטו</p>","sectionid":"4","uservisible":true,"modname":"label"},
            {"id":"42","name":"Subsection","sectionid":"4","uservisible":true,"modname":"subsection",
             "url":"https://lemida.biu.ac.il/mod/subsection/view.php?id=420"},
            ${module(43, "choice", 430, "בחירת קבוצת תרגול", 4)}
        ]}"""

    @Test fun everythingInTheCourseKeepsItsSectionInLemidaOrder() {
        val items = LemidaMaterial.fromState(state, 77, "מכניקה")
        assertEquals(listOf("הודעות", "סילבוס", "הרצאה 1", "תרגול 1 - קינמטיקה", "תרגיל בית 1", "לוח מהשיעור",
            "הקלטות השיעורים בפנופטו", "בחירת קבוצת תרגול"), items.map { it.title })
        assertEquals(listOf("כללי", "הרצאות", "הרצאות", "תרגולים", "תרגולים", "לוח", "לוח", "לוח"), items.map { it.section })
        assertEquals("77:resource:300", items[3].id)
        // Homework keeps the same identity as on the assignment list, so it opens its details.
        assertEquals("77:assign:301", items[4].id)
    }

    @Test fun textBetweenActivitiesOpensItsPlaceInTheCourse() {
        val label = LemidaMaterial.fromState(state, 77, "מכניקה").single { it.type == "label" }
        assertEquals("77:label:41", label.id)
        assertEquals("https://lemida.biu.ac.il/course/view.php?id=77#module-41", label.url)
        assertEquals("Text", LemidaContent.category(label.type))
    }

    @Test fun hiddenAndStructuralModulesAreLeftOut() {
        val ids = LemidaMaterial.fromState(state, 77, "מכניקה").map { it.id }
        assertTrue(ids.none { it.endsWith(":302") || it.contains(":subsection:") })
    }

    @Test fun eachKindHasAQuickFilter() {
        assertEquals("Files", LemidaContent.category("resource"))
        assertEquals("Forums", LemidaContent.category("forum"))
        assertEquals("Assignments", LemidaContent.category("assign"))
        assertEquals("Other", LemidaContent.category("choice"))
        assertTrue(LemidaContent.categories.containsAll(listOf("Files", "Links", "Text", "Other")))
        assertEquals("Poll", moduleName("choice"))
        // Bar-Ilan posts lecture recordings as videostream activities.
        assertEquals("Recordings", LemidaContent.category("videostream"))
        assertEquals("Recording", moduleName("videostream"))
    }

    @Test fun searchFindsContentByCourseSectionAndKind() {
        val items = LemidaMaterial.fromState(state, 77, "מכניקה")
        // "תרגיל בית 1" sits in the "תרגולים" section, so it matches too.
        assertEquals(listOf("תרגול 1 - קינמטיקה", "תרגיל בית 1"), items.filter { it.matchesSearch("מכניקה תרגול 1") }.map { it.title })
        assertTrue(items.single { it.type == "url" }.matchesSearch("link לוח"))
    }

    @Test fun recitationsAreFoundByTitleOrSection() {
        assertTrue(LemidaActivities.isRecitation("resource", "תרגול - 1", "שבוע 1"))
        assertTrue(LemidaActivities.isRecitation("resource", "מצגת תירגול 2", "כללי"))
        assertTrue(LemidaActivities.isRecitation("resource", "קובץ שאלות", "תגבור 4"))
        assertTrue(LemidaActivities.isRecitation("videostream", "הקלטת תרגול 3", "תירגולים"))
        assertTrue(LemidaActivities.isRecitation("resource", "Recitation 5 slides", "Week 5"))
        // Homework handed in through an assignment stays homework, and other files stay out.
        assertFalse(LemidaActivities.isRecitation("assign", "הגשת תרגול 4", "שבוע 4"))
        assertFalse(LemidaActivities.isRecitation("resource", "Whiteboard - Week 3", "שבוע 3"))
    }

    @Test fun textIsRecognisedByItsPluginNotItsTranslatedName() {
        val state = """{"section":[{"id":"1","title":"כללי","cmlist":["5"]}],
            "cm":[{"id":"5","name":"הקלטות בפנופטו","sectionid":"1","uservisible":true,"module":"label","modname":"אזור טקסט ומדיה"}]}"""
        assertEquals(listOf("77:label:5"), LemidaMaterial.fromState(state, 77, "מכניקה").map { it.id })
    }

    @Test fun materialsSurviveTheirStoredForm() {
        val items = LemidaMaterial.fromState(state, 77, "מכניקה")
        assertEquals(items, LemidaMaterial.decode(LemidaMaterial.encode(items)))
        assertEquals(emptyList<LemidaMaterial>(), LemidaMaterial.decode("not json"))
    }
}
