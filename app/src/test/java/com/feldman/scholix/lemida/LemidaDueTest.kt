package com.feldman.scholix.lemida

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class LemidaDueTest {
    private fun at(year: Int, month: Int, day: Int, hour: Int = 0, minute: Int = 0) =
        LocalDateTime.of(year, month, day, hour, minute).atZone(LemidaDue.zone).toInstant().toEpochMilli()
    private fun work(id: Int, title: String = "Exercise", dates: String = "", type: String = "assign") =
        Homework("7:$type:$id", 7, "Course", title, type, "${LemidaParser.BASE}/mod/$type/view.php?id=$id", dates)

    @Test fun readsTheHandInTimeAndNotTheOpeningTime() {
        assertEquals(LemidaDue(at(2026, 12, 28, 23, 59)),
            LemidaDue.fromDates("נפתח: יום חמישי, 19 נובמבר 2026, 00:00 מועד הגשה סופי: יום שני, 28 דצמבר 2026, 23:59"))
        assertEquals(LemidaDue(at(2026, 12, 28, 23, 59)),
            LemidaDue.fromDates("Opened: Thursday, 19 November 2026, 12:00 AM Due: Monday, 28 December 2026, 11:59 PM"))
        assertNull(LemidaDue.fromDates("נפתח: יום חמישי, 19 נובמבר 2026, 00:00"))
        assertNull(LemidaDue.fromDates(""))
    }

    @Test fun aTitleCountsOnlyWithAFullHandInDate() {
        assertEquals(LemidaDue(at(2026, 12, 21, 23, 59), dayOnly = true), LemidaDue.fromTitle("תרגיל בית 9 (להגשה ל21.12.26)"))
        // No year is stated, and a recitation's date is when it was held.
        assertNull(LemidaDue.fromTitle("תרגיל 1 - שדות (תאריך הגשה 16.7)"))
        assertNull(LemidaDue.fromTitle("תרגול 4 1.11.26"))
        assertNull(LemidaDue.fromTitle("תרגיל (להגשה ל45.12.26)"))
    }

    @Test fun lemidasTimelineWinsAndSkipsOpeningTimes() {
        fun event(id: Int, kind: String, time: Long, type: String = "assign") = JSONObject().put("eventtype", kind).put("timesort", time)
            .put("course", JSONObject().put("id", 7)).put("url", "${LemidaParser.BASE}/mod/$type/view.php?id=$id")
        val timeline = LemidaDue.timeline(JSONObject().put("events", JSONArray()
            .put(event(1, "due", 2_000_000_000)).put(event(2, "open", 1_999_000_000, "quiz")).put(event(2, "close", 2_000_000_100, "quiz"))
            .put(JSONObject().put("eventtype", "due").put("timesort", 5))))
        assertEquals(mapOf("7:assign:1" to 2_000_000_000L, "7:quiz:2" to 2_000_000_100L), timeline)
        assertEquals(timeline, LemidaDue.decode(LemidaDue.encode(timeline)))
        assertEquals(2_000_000_000_000L, LemidaDue.of(work(1, "x (להגשה ל21.12.26)"), timeline)?.at)
        assertEquals(50, JSONArray(LemidaDue.timelineRequest(100)).getJSONObject(0).getJSONObject("args").getInt("limitnum"))
    }

    @Test fun upcomingLeavesOutPastFarAndHandedInWork() {
        val now = at(2026, 12, 22, 12)
        val soon = work(1, dates = "מועד הגשה: יום שבת, 26 דצמבר 2026, 23:59")
        val done = work(2, dates = "מועד הגשה: יום שישי, 25 דצמבר 2026, 23:59")
        val past = work(3, "(להגשה ל21.12.26)")
        val far = work(4, "(להגשה ל21.2.27)")
        val today = work(5, "(להגשה ל22.12.26)")
        val submitted = HomeworkDetail("", "", listOf(listOf(listOf("מצב ההגשה", "הוגש למתן ציון"))), "")
        val waiting = HomeworkDetail("", "", listOf(listOf(listOf("מצב ההגשה", "אין עדיין הגשות לבדיקה"))), "")
        assertTrue(LemidaDue.handedIn(submitted)); assertFalse(LemidaDue.handedIn(waiting)); assertFalse(LemidaDue.handedIn(null))
        assertEquals(listOf(today, soon), LemidaDue.upcoming(listOf(soon, done, past, far, today), null, now) { if (it == done) submitted else waiting }.map { it.first })
    }

    @Test fun labelsAreShort() {
        val now = at(2026, 12, 22, 12)
        assertEquals("Due today", LemidaDue(at(2026, 12, 22, 23, 59), dayOnly = true).label(now))
        assertEquals("Due tomorrow, 08:00", LemidaDue(at(2026, 12, 23, 8)).label(now))
        assertEquals("Due Mon 28 Dec, 23:59", LemidaDue(at(2026, 12, 28, 23, 59)).label(now))
    }
}
