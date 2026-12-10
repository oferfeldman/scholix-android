package com.feldman.scholix.pages

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class UniversityExamCalendarTest {
    private fun exam(id: String, date: String, label: String = "מועד א'") = UniversityExam(
        id = id, date = LocalDate.parse(date), courseCode = "00000-01", courseName = "Synthetic course",
        kind = "exam", label = label, time = "09:00", source = "https://example.invalid/course",
    )

    @Test fun roundTripKeepsEveryField() {
        val items = listOf(exam("a", "2027-02-01"), exam("b", "2027-01-20", "בוחן"))
        assertEquals(items.toSet(), UniversityExamCalendar.parse(UniversityExamCalendar.serialize(items)).toSet())
    }

    @Test fun repeatImportReplacesSameIdAndKeepsOthers() {
        val merged = UniversityExamCalendar.merge(
            listOf(exam("a", "2027-02-01"), exam("keep", "2027-03-01")),
            listOf(exam("a", "2027-02-05"), exam("new", "2027-01-10")),
        )
        assertEquals(listOf("new", "a", "keep"), merged.map { it.id })
        assertEquals(LocalDate.parse("2027-02-05"), merged.first { it.id == "a" }.date)
    }

    @Test fun badEntriesAreSkipped() {
        val parsed = UniversityExamCalendar.parse("""[{"id":"x","date":"not-a-date","courseName":"c"},
            {"id":"y","date":"2027-01-01","courseName":"c"}]""")
        assertEquals(listOf("y"), parsed.map { it.id })
        assertTrue(UniversityExamCalendar.parse("garbage").isEmpty())
    }

    @Test fun calendarItemShowsSource() {
        val item = exam("a", "2027-02-01").toCalendarItem()
        assertTrue(item.isExam)
        assertTrue(item.details.any { it.contains("example.invalid") })
    }
}
