package com.feldman.scholix.moments

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    // The words Webtop really uses, with invented names.
    private val messageNote = WebtopNote("m", "דני, נושא: Tomorrow's lesson", "הודעה חדשה מאת כהן רונית", 0)
    private val gradeNote = WebtopNote("g", "דני, נרשם לך ציון במבחן 2: תנועה (*מבחן בכתב) בפיזיקה B1 בתאריך 24/12/2026",
        "נרשם לך ציון במבחן 2: תנועה (*מבחן בכתב) בפיזיקה B1 בתאריך 24/12/2026", 0)
    private fun message(id: String, subject: String = "Subject $id", sender: String = "כהן רונית", read: Boolean = false) = MessageRow(id, sender, subject, "19:40", read, false)
    private fun inbox(vararg rows: MessageRow) = fetched().copy(messages = Result.success(rows.toList()))

    @Test fun aNotificationIsMatchedToItsMessageAndGrade() {
        assertTrue(messageNote.isAbout(message("1", "Tomorrow's lesson")))
        assertTrue(!messageNote.isAbout(message("1", "Another subject")))
        assertTrue(!messageNote.isAbout(message("1", "Tomorrow's lesson", "לוי דן")))
        assertTrue(!messageNote.isAbout(message("1", "", "")))
        assertTrue(gradeNote.isAbout(GradeRow("פיזיקה B1", "מבחן 2: תנועה (*מבחן בכתב)", "24/12/2026", "92")))
        assertTrue(!gradeNote.isAbout(GradeRow("פיזיקה B1", "מבחן 2: תנועה (*מבחן בכתב)", "24/11/2026", "92")))
        assertTrue(!gradeNote.isAbout(GradeRow("פיזיקה B1", "מבחן 3", "24/12/2026", "92")))
        assertTrue(!gradeNote.isAbout(message("1", "מבחן 2")))
    }

    @Test fun onlyMessagesAboveTheSeenOnesAreNew() {
        val seen = Snapshot(emptyList(), emptyMap(), emptyList(), listOf("3", "2"))
        assertTrue(MomentDiff.update(Snapshot(), inbox(message("3")), today).moments.isEmpty())
        val update = MomentDiff.update(seen, inbox(message("5", read = true), message("4"), message("3"), message("1")), today)
        assertEquals(listOf("4"), (update.moments.single() as Moment.Messages).messages.map { it.id })
        assertEquals(listOf("5", "4", "3", "1", "2"), update.snapshot.messages)
        assertTrue(MomentDiff.update(update.snapshot, inbox(message("4"), message("3")), today).moments.isEmpty())
        assertEquals(seen.messages, MomentDiff.update(seen, fetched(), today).snapshot.messages)
        assertEquals(update.snapshot, Snapshot.fromJson(JSONObject(update.snapshot.toJson().toString())))
    }

    @Test fun whatWebtopNamesIsNewsEvenOnTheFirstLook() {
        val grade = GradeRow("פיזיקה B1", "מבחן 2: תנועה (*מבחן בכתב)", "24/12/2026", "92")
        val update = MomentDiff.update(Snapshot(), fetched(grades = Result.success(listOf(grade, GradeRow("Math", "Test", "", "80"))))
            .copy(messages = Result.success(listOf(message("1", "Tomorrow's lesson"), message("2")))), today, listOf(messageNote, gradeNote))
        assertEquals(listOf(grade), (update.moments[0] as Moment.Grades).changes.map { it.row })
        assertEquals(listOf("1"), (update.moments[1] as Moment.Messages).messages.map { it.id })
        val cards = MomentCards.build("p", update.moments, 0, ZoneId.of("Asia/Jerusalem"), LocalDate.parse(today))
        assertEquals("Tomorrow's lesson", cards[1].title)
        assertEquals("New message", cards[1].publicTitle)
        assertEquals("1", cards[1].item)
        assertEquals(cards[1], CardSpec.fromJson(cards[1].toJson()))
    }

    @Test fun aNotificationAboutAReadMessageHasNothingLeftToSay() {
        val seen = Snapshot(emptyList(), emptyMap(), emptyList(), listOf("1"))
        fun look(vararg rows: MessageRow) = MomentDiff.update(seen, inbox(*rows), today, listOf(messageNote, gradeNote))
        look(message("1", "Tomorrow's lesson", read = true)).let {
            assertTrue(it.moments.isEmpty())
            assertEquals(listOf(messageNote), it.read)
        }
        // Not in the inbox yet, or not read: it stays.
        assertTrue(look(message("2", read = true)).read.isEmpty())
        assertTrue(look(message("2", "Tomorrow's lesson"), message("1", "Tomorrow's lesson", read = true)).read.isEmpty())
        assertTrue(MomentDiff.update(seen, fetched(), today, listOf(messageNote)).read.isEmpty())
    }

    @Test fun aStudentConnectedTwiceGetsOneCard() {
        fun cards(provider: String, vararg messages: MessageRow) =
            MomentCards.build(provider, listOf(Moment.Messages(messages.toList())), 0, ZoneId.of("Asia/Jerusalem"), LocalDate.parse(today))
        val first = cards("a", message("1"))
        assertEquals(first.single(), MomentCards.once(cards("b", message("1")).single(), first))
        assertEquals("b", MomentCards.once(cards("b", message("2")).single(), first).providerId)
    }

    @Test fun webtopServerDatesMatchItsNotifications() {
        val name = "מבחן 2: תנועה (*מבחן בכתב)"
        assertEquals("24/12/2026", MomentCards.day("2026-12-24T00:00:00"))
        assertNull(MomentCards.day("soon"))
        assertTrue(gradeNote.isAbout(GradeRow("פיזיקה B1", name, "2026-12-24T00:00:00", "92")))
        assertTrue(!gradeNote.isAbout(GradeRow("פיזיקה B1", name, "2026-11-24T00:00:00", "92")))
    }

    @Test fun messageTimesAreHoursAndMinutes() {
        fun time(date: String) = MomentParse.messages(listOf(JSONObject().put("messageId", "1").put("sendingDate", date))).single().time
        assertEquals("19:40", time("2026-12-30T19:40:00"))
        assertEquals("19:40", time("30/12/2026 19:40"))
        assertEquals("", time("2026-12-30"))
    }

    @Test fun aLongDayKeepsItsLateChanges() {
        val before = (1..9).map { Lesson(it, "${it + 7}:00 - ${it + 7}:45", "S$it", "T", "", false, "") }
        val now = before.dropLast(1) + before.last().copy(subject = "New")
        val rows = requireNotNull(MomentDiff.day(before, now))
        val sent = fitting(MomentCards.lessons(rows))
        assertEquals(8, sent.size)
        assertEquals("New", sent.last().text)
        assertEquals("S9", sent.last().was)
        assertEquals("16:00–16:45", sent.last().lead)
    }

    @Test fun doubleLessonsAreOneUnlessOnlyOneChanged() {
        val day = listOf(1 to "Physics", 2 to "Physics", 3 to "English", 4 to "Physics").map { (h, s) ->
            Lesson(h, "${h + 7}:00 - ${h + 7}:45", s, "T", "Lab", false, "") }
        val same = MomentCards.lessons(day.map { LessonRow(it, null, null) })
        assertEquals(listOf("8:00–9:45", "10:00–10:45", "11:00–11:45"), same.map { it.lead })
        assertEquals(same[0].color, same[2].color)
        assertTrue(same[0].color.matches(Regex("#[0-9A-F]{6}")))
        assertEquals("orbit", same[0].icon)
        assertEquals(4, MomentCards.lessons(day.mapIndexed { i, l -> LessonRow(l, if (i == 1) Mark.NEW else null, null) }).size)
    }

    @Test fun scheduleNotificationsMatchTheirDay() {
        fun note(text: String) = WebtopNote("k", "עופר", text, 0)
        assertTrue(note("שינוי במערכת השעות ליום חמישי 31/12/2026").isAboutSchedule("2026-12-31"))
        assertFalse(note("שינוי במערכת השעות ליום חמישי 31/12/2026").isAboutSchedule("2026-12-30"))
        assertTrue(note("עודכנה מערכת השעות").isAboutSchedule("2026-12-31"))
        assertFalse(note("הודעה חדשה מאת דנה").isAboutSchedule("2026-12-31"))
        assertTrue(note("נרשם לך איחור בפיזיקה").isAboutAttendance())
    }

    @Test fun aSenderMatchesWhicheverNameComesFirst() {
        val note = WebtopNote("k", "עופר, נושא: מועד ב - חדרים", "הודעה חדשה מאת כהן דנה", 0)
        fun row(sender: String) = MessageRow("1", sender, "מועד ב - חדרים", "21:16", false, false)
        assertTrue(note.isAbout(row("דנה כהן")))
        assertTrue(note.isAbout(row("כהן דנה")))
        assertFalse(note.isAbout(row("דנה לוי")))
        assertFalse(note.isAbout(row("")))
    }

    @Test fun realAttendanceNotificationMatchesEventAndCardNotSchedule() {
        val note = WebtopNote("a",
            "עופר, נרשם לך *חיסור בפיזיקה B1 ב-31/12/2026 בשיעור 2       9:30 - 8:45",
            "נרשם לך אירוע שיעור חדש: *חיסור", 0)
        val event = AttendanceEvent("*חיסור", "31/12/2026", "פיזיקה B1", "סוכרי-פליישמן רוני", "")
        assertTrue(note.isAboutAttendance())
        assertTrue(note.isAbout(event))
        assertFalse("another day must not match", note.isAbout(event.copy(date = "30/12/2026")))
        assertFalse("another subject must not match", note.isAbout(event.copy(subject = "מתמטיקה")))
        assertFalse("lesson-event alert is attendance, not a schedule change", note.isAboutSchedule("2026-12-31"))

        // Even when Scholix already saved the event in its snapshot before Webtop's FCM arrived,
        // the notification must still match so it gets cleared.
        val saved = Snapshot(attendance = listOf(event))
        val update = MomentDiff.update(saved, fetched(attendance = Result.success(listOf(event))), "2026-12-31", listOf(note))
        assertEquals(listOf(event), (update.moments.single() as Moment.Attendance).events)

        val card = MomentCards.build("p", update.moments, 0, ZoneId.of("Asia/Jerusalem"), LocalDate.parse("2026-12-31")).single()
        assertTrue(note.isAbout(card))
        assertFalse(note.isAbout(card.copy(subtitle = "פיזיקה B1 · 30/12/2026")))
    }

    @Test fun nonAbsenceLessonEventIsRecognizedAsAttendance() {
        val note = WebtopNote("e", "עופר, נרשם לך אי הכנת שיעורי בית במתמטיקה ב-31/12/2026 בשיעור 4",
            "נרשם לך אירוע שיעור חדש: אי הכנת שיעורי בית", 0)
        assertTrue(note.isAboutAttendance())
        assertTrue(note.isAbout(AttendanceEvent("אי הכנת שיעורי בית", "2026-12-31", "מתמטיקה", "T", "")))
        assertFalse(note.isAboutSchedule("2026-12-31"))
    }

    @Test fun realHomeworkNotificationMatchesHomeworkCardAndNotAttendanceOrSchedule() {
        val note = WebtopNote("hw",
            "עופר, שיעורי בית חדשים באנגלית 5 יח``ל: High Five book:    Page 50 exercise B1 & 2.    Page 58 exerc… · להגשה שני 04/01",
            "שיעורי בית חדשים", 0)
        val raw = JSONObject().put("items", JSONArray()
            .put(JSONObject().put("id", 9207701L).put("subjectName", "אנגלית 5 יח``ל").put("teacherName", "מיציקוב ניקול")
                .put("text", "High Five book:\r\n\r\nPage 50 exercise B1 & 2.\r\n\r\nPage 58 exercise B.")
                .put("due", "2027-01-04T14:00:00").put("lessonDate", "2026-12-31T00:00:00").put("isDone", false))
            .put(JSONObject().put("id", 8737298L).put("subjectName", "אנגלית 5 יח``ל").put("teacherName", "מיציקוב ניקול")
                .put("text", "Vocabulary in Focus page 34 exercises 1&2 for Monday!")
                .put("due", "2026-12-28T14:00:00").put("lessonDate", "2026-12-24T00:00:00").put("isDone", false)))
        val parsed = MomentParse.homework(raw)
        assertEquals("אנגלית 5 יח\"ל", parsed[0].subject)
        assertTrue(note.isAboutHomework())
        assertTrue(note.isAbout(parsed[0]))
        assertFalse("older assignment in same subject must not match", note.isAbout(parsed[1]))
        assertFalse(note.isAboutAttendance())
        assertFalse(note.isAboutSchedule("2026-12-31"))

        // Even on first look (no previous homework snapshot), Webtop's notification names it so a card is emitted.
        val firstLook = MomentDiff.update(Snapshot(), fetched().copy(homework = Result.success(parsed)), "2026-12-31", listOf(note))
        assertEquals(listOf(9207701L), (firstLook.moments.single() as Moment.Homework).items.map { it.id })
        val card = MomentCards.build("p", firstLook.moments, 0, ZoneId.of("Asia/Jerusalem"), LocalDate.parse("2026-12-31")).single()
        assertEquals(CardPage.HOMEWORK, card.page)
        assertEquals("אנגלית 5 יח\"ל", card.title)
        assertEquals("9207701", card.item)
        assertTrue(note.isAbout(card))

        // Once marked done on Webtop, the notification is cleared without creating a new card.
        val doneList = listOf(parsed[0].copy(isDone = true), parsed[1])
        val afterDone = MomentDiff.update(firstLook.snapshot, fetched().copy(homework = Result.success(doneList)), "2026-12-31", listOf(note))
        assertTrue(afterDone.moments.isEmpty())
        assertEquals(listOf(note), afterDone.read)
    }

    @Test fun webtopHomeworkGroupingAndDoneToggle() {
        val today = LocalDate.parse("2026-12-31")
        val weekEnd = LocalDate.parse("2027-01-02")
        val overdue = com.feldman.scholix.webtop.WebtopHomeworkItem(1, 1605, "אנגלית", "T", false, "Old", "", "2026-12-22T00:00:00", 1, "2026-12-28T14:00:00", 6, true, 0, false, "", "", false, false)
        val dueToday = overdue.copy(id = 2, due = "2026-12-31T11:00:00")
        val upcoming = overdue.copy(id = 3, due = "2027-01-04T14:00:00")
        val done = overdue.copy(id = 4, isDone = true)
        val groups = com.feldman.scholix.webtop.WebtopHomeworkGrouping.groupByDue(listOf(upcoming, done, overdue, dueToday), today, weekEnd)
        assertEquals(listOf(
            com.feldman.scholix.webtop.HomeworkDueBucket.OVERDUE,
            com.feldman.scholix.webtop.HomeworkDueBucket.TODAY,
            com.feldman.scholix.webtop.HomeworkDueBucket.UPCOMING,
            com.feldman.scholix.webtop.HomeworkDueBucket.DONE,
        ), groups.map { it.first })

        val snap = com.feldman.scholix.webtop.WebtopHomeworkSnapshot(
            weekStart = "2026-12-27T00:00:00+02:00", weekEnd = "2027-01-02T00:00:00+02:00",
            today = "2026-12-31T00:00:00+02:00", weekDone = 0, weekTotal = 2,
            items = listOf(overdue, dueToday),
            subjects = listOf(com.feldman.scholix.webtop.WebtopHomeworkSubject(1605, "אנגלית", 2)),
        )
        val toggled = com.feldman.scholix.webtop.WebtopHomeworkGrouping.applyDoneLocally(snap, 2L, true)
        assertEquals(1, toggled.weekDone)
        assertEquals(1, toggled.subjects.single().openCount)
        assertTrue(toggled.items.first { it.id == 2L }.isDone)
    }
}
