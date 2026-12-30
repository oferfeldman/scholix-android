package com.feldman.scholix.moments

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class MomentDiffTest {
    private val today = "2026-12-30"
    private fun grade(subject: String, name: String, value: Any, date: String = "01/12/2026") =
        JSONObject().put("subject", subject).put("name", name).put("date", date).put("grade", value)
    private fun grades(vararg rows: JSONObject) = MomentParse.grades(JSONArray(rows.toList()))
    private fun lesson(num: Int, subject: String, teacher: String = "T", cancelled: Boolean = false) = JSONObject().put("num", num)
        .put("subject", subject).put("teacher", teacher).put("colorClass", if (cancelled) "cancel-cell" else "blue-cell")
        .put("changes", if (cancelled) "ביטול שיעור" else "").put("exams", "")
    private fun day(vararg lessons: JSONObject) = MomentParse.lessons(JSONObject().apply { lessons.forEach { put(it.getInt("num").toString(), it) } })
    private fun fetched(
        grades: Result<List<GradeRow>> = Result.success(emptyList()),
        days: Map<String, Result<List<Lesson>>> = emptyMap(),
        attendance: Result<List<AttendanceEvent>> = Result.success(emptyList()),
    ) = Fetched(grades, days, attendance)

    @Test fun firstLookOnlySavesABaseline() {
        val update = MomentDiff.update(Snapshot(), fetched(
            grades = Result.success(grades(grade("Math", "Test", 90))),
            days = mapOf(today to Result.success(day(lesson(1, "Math")))),
            attendance = Result.success(listOf(AttendanceEvent("איחור", "2026-12-01", "Math", "T", "")))), today)
        assertTrue(update.moments.isEmpty())
        assertEquals(1, update.snapshot.grades!!.size)
        assertEquals(1, update.snapshot.days.getValue(today).size)
        assertEquals(1, update.snapshot.attendance!!.size)
    }

    @Test fun errorResultsAreFailuresNotEmptyData() {
        val error = runCatching { MomentParse.grades(JSONArray().put(JSONObject().put("error", "login_failed"))) }
        assertEquals("login_failed", (error.exceptionOrNull() as FetchError).code)
        assertTrue(runCatching { MomentParse.lessons(JSONObject().put("error", "server_unreachable")) }.isFailure)
        assertTrue(runCatching { MomentParse.attendance(JSONObject().put("error", "login_failed")) }.isFailure)

        val saved = Snapshot(grades(grade("Math", "Test", 90)), mapOf(today to day(lesson(1, "Math"))), emptyList())
        val update = MomentDiff.update(saved, fetched(
            grades = Result.failure(FetchError("login_failed")),
            days = mapOf(today to Result.failure(FetchError("server_unreachable"))),
            attendance = Result.failure(FetchError("login_failed"))), today)
        assertTrue("a failed look is never 'everything was removed'", update.moments.isEmpty())
        assertEquals(saved, update.snapshot)
    }

    @Test fun aChangedGradeKeepsItsOldValue() {
        val changes = MomentDiff.grades(grades(grade("Math", "Test", 90)), grades(grade("Math", "Test", 95)))
        assertEquals(1, changes.size)
        assertEquals("95", changes.single().row.grade)
        assertEquals("90", changes.single().previous)
    }

    @Test fun sameNamedTestsStayApart() {
        val before = grades(grade("Math", "Quiz", 100), grade("Math", "Quiz", 82))
        // Nothing changed, even in another order.
        assertTrue(MomentDiff.grades(before, grades(grade("Math", "Quiz", 82), grade("Math", "Quiz", 100))).isEmpty())
        // One of them changed: one change, from the value that disappeared.
        val changed = MomentDiff.grades(before, grades(grade("Math", "Quiz", 100), grade("Math", "Quiz", 85)))
        assertEquals(listOf("85" to "82"), changed.map { it.row.grade to it.previous })
        // A third with the same name and date is new, not a change of the others.
        val added = MomentDiff.grades(before, grades(grade("Math", "Quiz", 100), grade("Math", "Quiz", 82), grade("Math", "Quiz", 100)))
        assertEquals(1, added.size)
        assertNull(added.single().previous)
        assertEquals(2, added.single().occurrence)
    }

    @Test fun placeholderGradesAreIgnored() {
        assertTrue(grades(grade("Math", "Test", ""), grade("Math", "Test 2", 0), grade("Math", "Test 3", "null")).isEmpty())
        assertEquals("95.5", grades(grade("Math", "Test", 95.5)).single().grade)
        assertEquals("95", grades(grade("Math", "Test", 95.0)).single().grade)
    }

    @Test fun aCancelledLessonIsMarkedRemovedInTheWholeDay() {
        val rows = MomentDiff.day(day(lesson(1, "Math"), lesson(2, "History"), lesson(3, "English")),
            day(lesson(1, "Math"), lesson(2, "History", cancelled = true), lesson(3, "Physics")))!!
        assertEquals(listOf(null, Mark.REMOVED, Mark.CHANGED), rows.map { it.mark })
        assertEquals("English", rows[2].was!!.subject)
        val card = MomentCards.build("p", listOf(Moment.ScheduleDay(today, rows)), 0, ZoneId.of("Asia/Jerusalem"), LocalDate.parse(today)).single()
        assertEquals("Today's schedule changed", card.title)
        val content = JSONObject(card.content()).getJSONArray("rows")
        assertEquals(3, content.length())
        assertEquals("removed", content.getJSONObject(1).getString("mark"))
        assertEquals("English", content.getJSONObject(2).getString("was"))
        assertTrue(card.expiresAt <= MomentCards.DAY_MS)
    }

    @Test fun anUnchangedDayIsNotNews() {
        assertNull(MomentDiff.day(day(lesson(1, "Math"), lesson(2, "History", cancelled = true)),
            day(lesson(1, "Math"), lesson(2, "History", cancelled = true))))
    }

    @Test fun aLessonThatDisappearsIsRemoved() {
        val rows = MomentDiff.day(day(lesson(1, "Math"), lesson(2, "History")), day(lesson(1, "Math")))!!
        assertEquals(Mark.REMOVED, rows.last().mark)
        assertEquals("History", rows.last().lesson.subject)
    }

    @Test fun newAttendanceEventsAreFoundOnce() {
        val late = AttendanceEvent("איחור", "2026-12-30", "Math", "T", "")
        val absent = AttendanceEvent("חיסור", "2026-12-29", "History", "T", "")
        assertEquals(listOf(late), MomentDiff.attendance(listOf(absent), listOf(absent, late)))
        assertTrue(MomentDiff.attendance(listOf(absent, late), listOf(late, absent)).isEmpty())
    }

    @Test fun cardsFitTheLauncherContract() {
        val now = 1_000L
        val one = MomentCards.build("p", listOf(Moment.Grades(listOf(GradeChange(GradeRow("Math", "Trigonometry test", "01/12/2026", "92"), "88", 0)))),
            now, ZoneId.of("Asia/Jerusalem"), LocalDate.parse(today)).single()
        assertEquals("Math", one.title)
        assertTrue("the locked title never shows the grade", "92" !in one.publicTitle)
        val content = JSONObject(one.content())
        assertEquals("92", content.getString("value"))
        assertEquals("Trigonometry test", content.getString("value_label"))
        assertEquals("88", content.getJSONArray("rows").getJSONObject(0).getString("was"))
        assertEquals(now + MomentCards.DAY_MS, one.expiresAt)

        val many = MomentCards.build("p", listOf(Moment.Grades((1..12).map { GradeChange(GradeRow("S$it", "Test $it", "", "9$it"), null, 0) })),
            now, ZoneId.of("Asia/Jerusalem"), LocalDate.parse(today)).single()
        assertEquals("12 new grades", many.title)
        assertEquals(8, JSONObject(many.content()).getJSONArray("rows").length())
        assertTrue(many.content().length <= 4000)
        assertEquals(many, CardSpec.fromJson(many.toJson()))
    }

    @Test fun snapshotsSurviveSaving() {
        val snapshot = Snapshot(grades(grade("Math", "Test", 90)), mapOf(today to day(lesson(1, "Math"), lesson(2, "History", cancelled = true))),
            listOf(AttendanceEvent("איחור", "2026-12-30", "Math", "T", "late")))
        assertEquals(snapshot, Snapshot.fromJson(JSONObject(snapshot.toJson().toString())))
    }

    @Test fun pastDaysAreDropped() {
        val update = MomentDiff.update(Snapshot(emptyList(), mapOf("2026-12-29" to day(lesson(1, "Math"))), emptyList()), fetched(), today)
        assertTrue(update.snapshot.days.isEmpty())
    }

    @Test fun tomorrowOnlyWithinTheSameWebtopWeek() {
        assertEquals(listOf(LocalDate.parse("2026-12-30"), LocalDate.parse("2026-12-31")), WebtopMoments.scheduleDates(LocalDate.parse("2026-12-30")))
        assertEquals(listOf(LocalDate.parse("2027-01-01")), WebtopMoments.scheduleDates(LocalDate.parse("2027-01-01"))) // Friday
        assertTrue(WebtopMoments.scheduleDates(LocalDate.parse("2027-01-02")).isEmpty()) // Saturday
    }
}
