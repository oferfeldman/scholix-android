package com.feldman.scholix.pages

import com.feldman.scholix.lemida.Homework
import com.feldman.scholix.lemida.HomeworkDetail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class NextUpTest {
    @Test fun readsMoodleDueDatesInHebrewAndEnglish() {
        assertEquals(LocalDateTime.of(2026, 12, 14, 23, 59), NextUp.dueDate(
            "נפתח: יום חמישי, 27 נובמבר 2026, 00:00 מועד הגשה סופי: יום ראשון, 14 דצמבר 2026, 23:59"))
        assertEquals(LocalDateTime.of(2026, 12, 20, 12, 0), NextUp.dueDate(
            "Opened: Monday, 1 December 2026, 9:00 AM Due: Sunday, 20 December 2026, 12:00 PM"))
        assertEquals(LocalDateTime.of(2026, 12, 3, 21, 30), NextUp.dueDate("נסגר: יום רביעי, 3 דצמבר 2026, 21:30"))
        // The opening date alone is not a due date.
        assertNull(NextUp.dueDate("נפתח: יום חמישי, 27 נובמבר 2026, 00:00"))
        assertNull(NextUp.dueDate(""))
        assertNull(NextUp.dueDate("Due: Friday"))
        // A label without its own date does not take one from the next line.
        assertNull(NextUp.dueDate("Due: to be announced\nOpened: Monday, 1 December 2026, 9:00 AM"))
        // The last label with a date wins over a later one without.
        assertEquals(LocalDateTime.of(2026, 12, 14, 23, 59), NextUp.dueDate(
            "מועד הגשה סופי: יום ראשון, 14 דצמבר 2026, 23:59\nנסגר: טרם נקבע"))
        // No such 12-hour time.
        assertNull(NextUp.dueDate("Due: Sunday, 20 December 2026, 15:00 PM"))
    }

    @Test fun aTimedExamLeavesTheListAfterItIsOver() {
        val exam = UniversityExam("q1", LocalDate.of(2026, 12, 11), "88132", "Calculus", "quiz", "בוחן", time = "09:00")
        assertEquals(1, NextUp.items(emptyList(), listOf(exam), LocalDateTime.of(2026, 12, 11, 11, 0)).size)
        assertEquals(0, NextUp.items(emptyList(), listOf(exam), LocalDateTime.of(2026, 12, 11, 13, 0)).size)
        val untimed = exam.copy(time = "")
        assertEquals(1, NextUp.items(emptyList(), listOf(untimed), LocalDateTime.of(2026, 12, 11, 20, 0)).size)
    }

    @Test fun ordersSoonHomeworkAndExamsAndDropsPastOrFarOnes() {
        val now = LocalDateTime.of(2026, 12, 11, 10, 0)
        fun hw(id: String, dates: String, detail: String? = null) =
            Homework(id, 1, "Course $id", "HW $id", "assign", "https://example.invalid/$id", dates) to
                detail?.let { HomeworkDetail("", it, emptyList(), "") }
        val items = NextUp.items(listOf(
            hw("soon", "מועד הגשה סופי: יום ראשון, 14 דצמבר 2026, 23:59"),
            hw("detail", "", detail = "Due: Saturday, 12 December 2026, 8:00 AM"),
            hw("past", "מועד הגשה סופי: יום רביעי, 10 דצמבר 2026, 23:59"),
            hw("far", "מועד הגשה סופי: יום ראשון, 31 ינואר 2027, 23:59"),
            hw("none", ""),
        ), listOf(
            UniversityExam("q1", LocalDate.of(2026, 12, 13), "88132", "Calculus", "quiz", "בוחן אמצע", time = "09:00"),
            UniversityExam("e1", LocalDate.of(2027, 2, 20), "88132", "Calculus", "exam", "מועד א'"),
        ), now)
        assertEquals(listOf("hw:detail", "exam:q1", "hw:soon"), items.map { it.key })
        assertEquals("Tomorrow 08:00", NextUp.whenText(items[0], now))
        assertEquals("In 3 days · Mon 14 Dec 23:59", NextUp.whenText(items[2], now))
    }
}
