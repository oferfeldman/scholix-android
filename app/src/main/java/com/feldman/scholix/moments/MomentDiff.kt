package com.feldman.scholix.moments

import org.json.JSONArray
import org.json.JSONObject

/*
 * What changed on Webtop since the last look. Webtop's notifications carry no detail we may read, so a
 * notification only says "look now": Scholix fetches grades, today's and tomorrow's lessons and the
 * attendance events, and compares them with the copy it saved last time. Everything here is plain
 * Kotlin so the comparison can be unit-tested without Android.
 */

/** One grade row. Webtop rows have no id: subject, test name and date are all there is. */
data class GradeRow(val subject: String, val name: String, val date: String, val grade: String) {
    val key: String get() = listOf(subject, name, date).joinToString("\u0001")
}

/** One lesson of a day, as the updated schedule shows it. */
data class Lesson(
    val hour: Int,
    val time: String,
    val subject: String,
    val teacher: String,
    val room: String,
    val cancelled: Boolean,
    val note: String,
) {
    fun sameAs(other: Lesson) = subject == other.subject && teacher == other.teacher && room == other.room &&
        cancelled == other.cancelled && note == other.note
}

data class AttendanceEvent(val type: String, val date: String, val subject: String, val teacher: String, val remark: String) {
    val key: String get() = listOf(type, date, subject, teacher, remark).joinToString("\u0001")
}

/** One message in the inbox, as the list shows it. Its body stays unread: fetching it tells the sender it was read. */
data class MessageRow(val id: String, val sender: String, val subject: String, val time: String, val read: Boolean, val files: Boolean)

/** One homework assignment from Webtop's `assignmentsHomework/GetByDue`. */
data class HomeworkRow(
    val id: Long,
    val subject: String,
    val text: String,
    val due: String,
    val teacher: String,
    val lessonDate: String,
    val isDone: Boolean,
)

/** A fetch that came back as Webtop's error result (`login_failed`, `server_unreachable`, ...). */
class FetchError(val code: String) : Exception(code)

object MomentParse {
    private val emptyGrades = setOf("", "null", "0", "n/a", "-")

    fun grades(array: JSONArray): List<GradeRow> {
        val rows = mutableListOf<GradeRow>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            if (obj.has("error")) throw FetchError(obj.optString("error"))
            val grade = gradeText(obj.opt("grade"))
            if (grade.lowercase() in emptyGrades) continue
            rows += GradeRow(clean(obj.optString("subject")), clean(obj.optString("name")), clean(obj.optString("date")), grade)
        }
        return rows
    }

    /** The updated schedule of one day: hour key -> lesson object (WebtopPlatform.getSchedule). */
    fun lessons(day: JSONObject): List<Lesson> {
        if (day.has("error")) throw FetchError(day.optString("error"))
        val lessons = mutableListOf<Pair<String, Lesson>>()
        for (key in day.keys()) {
            val obj = day.optJSONObject(key) ?: continue
            val changes = clean(obj.optString("changes"))
            val cancelled = obj.optString("colorClass") == "cancel-cell" || "ביטול" in changes
            val note = listOf(changes.takeUnless { cancelled }, clean(obj.optString("exams"))).filterNot { it.isNullOrBlank() }
                .joinToString(" · ")
            val hour = obj.optInt("num", obj.optInt("hour", key.substringBefore('_').toIntOrNull() ?: 0))
            lessons += key to Lesson(hour, clean(obj.optString("time")), clean(obj.optString("subject")), clean(obj.optString("teacher")),
                clean(obj.optString("room")), cancelled, note)
        }
        return lessons.sortedWith(compareBy({ it.second.hour }, { it.first })).map { it.second }
    }

    fun attendance(result: JSONObject): List<AttendanceEvent> {
        if (result.has("error")) throw FetchError(result.optString("error"))
        val byType = result.optJSONObject("events") ?: throw FetchError("no_events")
        val events = mutableListOf<AttendanceEvent>()
        for (type in byType.keys()) {
            val list = byType.optJSONArray(type) ?: continue
            for (i in 0 until list.length()) {
                val e = list.optJSONObject(i) ?: continue
                events += AttendanceEvent(clean(e.optString("type", type)), clean(e.optString("date")), clean(e.optString("subject")),
                    clean(e.optString("teacher")), clean(e.optString("remark")))
            }
        }
        return events
    }

    /** Newest first, as Webtop lists them. */
    fun messages(rows: List<JSONObject>): List<MessageRow> = rows.mapNotNull { o ->
        val id = clean(o.optString("messageId")).ifEmpty { return@mapNotNull null }
        val sender = listOf(clean(o.optString("student_F_name")), clean(o.optString("student_L_name"))).filter { it.isNotEmpty() }.joinToString(" ")
        MessageRow(id, sender, clean(o.optString("subject")), Regex("""\d{2}:\d{2}""").find(o.optString("sendingDate"))?.value.orEmpty(),
            o.optInt("hasRead") != 0, o.optInt("filesWereAttached") > 0)
    }

    /** Homework items from `assignmentsHomework/GetByDue`. */
    fun homework(data: JSONObject): List<HomeworkRow> {
        if (data.has("error")) throw FetchError(data.optString("error"))
        val arr = data.optJSONArray("items") ?: return emptyList()
        val out = mutableListOf<HomeworkRow>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optLong("id", -1L)
            if (id <= 0L) continue
            out += HomeworkRow(
                id = id,
                subject = clean(o.optString("subjectName")),
                text = clean(o.optString("text")).replace(Regex("\\s+"), " "),
                due = clean(o.optString("due")),
                teacher = clean(o.optString("teacherName")),
                lessonDate = clean(o.optString("lessonDate")),
                isDone = o.optBoolean("isDone", false),
            )
        }
        return out
    }

    private fun gradeText(value: Any?): String = when (value) {
        is Number -> value.toDouble().let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() }
        null, JSONObject.NULL -> ""
        else -> value.toString().trim().removeSuffix(".0")
    }

    private fun clean(text: String) = text.takeUnless { it == "null" }.orEmpty().replace("``", "\"").replace("\u200E", "").replace("\u200F", "")
        .replace("\u202A", "").replace("\u202B", "").replace("\u202C", "").trim()
}

/** What Scholix last saw for one account. A null part has never been fetched successfully. */
data class Snapshot(
    val grades: List<GradeRow>? = null,
    val days: Map<String, List<Lesson>> = emptyMap(),
    val attendance: List<AttendanceEvent>? = null,
    /** Ids of the messages seen, newest first. */
    val messages: List<String>? = null,
    val homework: List<HomeworkRow>? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        grades?.let { rows -> put("grades", JSONArray(rows.map { JSONArray(listOf(it.subject, it.name, it.date, it.grade)) })) }
        put("days", JSONObject().apply {
            days.forEach { (date, lessons) ->
                put(date, JSONArray(lessons.map {
                    JSONObject().put("h", it.hour).put("t", it.time).put("s", it.subject).put("p", it.teacher).put("r", it.room)
                        .put("c", it.cancelled).put("n", it.note)
                }))
            }
        })
        attendance?.let { list -> put("attendance", JSONArray(list.map { JSONArray(listOf(it.type, it.date, it.subject, it.teacher, it.remark)) })) }
        messages?.let { put("messages", JSONArray(it)) }
        homework?.let { list ->
            put("homework", JSONArray(list.map {
                JSONObject().put("i", it.id).put("s", it.subject).put("t", it.text).put("d", it.due)
                    .put("p", it.teacher).put("l", it.lessonDate).put("x", it.isDone)
            }))
        }
    }

    companion object {
        fun fromJson(json: JSONObject?): Snapshot {
            if (json == null) return Snapshot()
            val grades = json.optJSONArray("grades")?.let { a ->
                (0 until a.length()).mapNotNull { a.optJSONArray(it) }.map { GradeRow(it.optString(0), it.optString(1), it.optString(2), it.optString(3)) }
            }
            val days = json.optJSONObject("days")?.let { d ->
                d.keys().asSequence().associateWith { date ->
                    val a = d.optJSONArray(date) ?: JSONArray()
                    (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map {
                        Lesson(it.optInt("h"), it.optString("t"), it.optString("s"), it.optString("p"), it.optString("r"), it.optBoolean("c"), it.optString("n"))
                    }
                }
            }.orEmpty()
            val attendance = json.optJSONArray("attendance")?.let { a ->
                (0 until a.length()).mapNotNull { a.optJSONArray(it) }.map {
                    AttendanceEvent(it.optString(0), it.optString(1), it.optString(2), it.optString(3), it.optString(4))
                }
            }
            val messages = json.optJSONArray("messages")?.let { a -> (0 until a.length()).map { a.optString(it) } }
            val homework = json.optJSONArray("homework")?.let { a ->
                (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map {
                    HomeworkRow(it.optLong("i"), it.optString("s"), it.optString("t"), it.optString("d"),
                        it.optString("p"), it.optString("l"), it.optBoolean("x"))
                }
            }
            return Snapshot(grades, days, attendance, messages, homework)
        }
    }
}

/** A fresh look at one account. Each part either arrived or failed on its own. */
data class Fetched(
    val grades: Result<List<GradeRow>>,
    val days: Map<String, Result<List<Lesson>>>,
    val attendance: Result<List<AttendanceEvent>>,
    val messages: Result<List<MessageRow>> = Result.failure(FetchError("not_fetched")),
    val homework: Result<List<HomeworkRow>> = Result.failure(FetchError("not_fetched")),
)

/** A grade that is new, or whose value changed (`previous`). `occurrence` tells same-named tests apart. */
data class GradeChange(val row: GradeRow, val previous: String?, val occurrence: Int)

enum class Mark(val wire: String) { NEW("new"), CHANGED("changed"), REMOVED("removed") }

data class LessonRow(val lesson: Lesson, val mark: Mark?, val was: Lesson?)

sealed class Moment {
    data class Grades(val changes: List<GradeChange>) : Moment()
    data class ScheduleDay(val date: String, val rows: List<LessonRow>) : Moment()
    data class Attendance(val events: List<AttendanceEvent>) : Moment()
    data class Messages(val messages: List<MessageRow>) : Moment()
    data class Homework(val items: List<HomeworkRow>) : Moment()
}

/** [read] are the notifications about messages that have been read since: no news, but nothing left to say either. */
data class Update(val snapshot: Snapshot, val moments: List<Moment>, val read: List<WebtopNote> = emptyList())

object MomentDiff {
    /**
     * Compare a fresh look with the saved one. A part seen for the first time only becomes the baseline;
     * a part that failed keeps its saved copy and is never read as "everything was removed".
     * Days before [today] are dropped from the saved copy.
     * Whatever [notes] name is news even when it was already there: Webtop itself just said so.
     */
    fun update(previous: Snapshot, fetched: Fetched, today: String, notes: List<WebtopNote> = emptyList()): Update {
        val moments = mutableListOf<Moment>()
        val grades = fetched.grades.getOrNull()
        if (grades != null) {
            val changes = previous.grades?.let { grades(it, grades) }.orEmpty()
            val named = grades.groupBy { it.key }.values.filter { it.size == 1 }.map { it.single() }
                .filter { row -> changes.none { it.row == row } && notes.any { it.isAbout(row) } }.map { GradeChange(it, null, 0) }
            (changes + named).takeIf { it.isNotEmpty() }?.let { moments += Moment.Grades(it) }
        }
        val days = previous.days.filterKeys { it >= today }.toMutableMap()
        for ((date, result) in fetched.days.toSortedMap()) {
            val lessons = result.getOrNull() ?: continue
            val before = previous.days[date]
            if (before != null) day(before, lessons)?.let { moments += Moment.ScheduleDay(date, it) }
            days[date] = lessons
        }
        val attendance = fetched.attendance.getOrNull()
        if (attendance != null) {
            val fresh = previous.attendance?.let { attendance(it, attendance) }.orEmpty()
            val named = attendance.filter { event -> fresh.none { it.key == event.key } && notes.any { it.isAbout(event) } }
                .distinctBy { it.key }
            (fresh + named).takeIf { it.isNotEmpty() }?.let { moments += Moment.Attendance(it) }
        }
        val messages = fetched.messages.getOrNull()
        if (messages != null) {
            val seen = previous.messages?.toSet()
            // Only what sits above the messages already seen: deleting one pulls an old one up from the next page.
            val fresh = if (seen == null) emptySet() else messages.takeWhile { it.id !in seen }.toSet()
            messages.filter { row -> !row.read && (row in fresh || notes.any { it.isAbout(row) }) }
                .takeIf { it.isNotEmpty() }?.let { moments += Moment.Messages(it) }
        }
        val homework = fetched.homework.getOrNull()
        if (homework != null) {
            val prevById = previous.homework?.associateBy { it.id }
            val fresh = if (prevById == null) emptyList() else homework.filter { row ->
                !row.isDone && (row.id !in prevById || prevById[row.id]?.text != row.text || prevById[row.id]?.due != row.due)
            }
            val named = homework.filter { row -> !row.isDone && fresh.none { it.id == row.id } && notes.any { it.isAbout(row) } }
            (fresh + named).takeIf { it.isNotEmpty() }?.let { moments += Moment.Homework(it) }
        }
        return Update(Snapshot(grades ?: previous.grades, days, attendance ?: previous.attendance,
            messages?.let { rows -> (rows.map { it.id } + previous.messages.orEmpty()).distinct().take(200) } ?: previous.messages,
            homework ?: previous.homework), moments,
            // The newest message a notification fits decides: the same person may send the same subject twice.
            notes.filter { note ->
                messages?.firstOrNull { note.isAbout(it) }?.read == true ||
                    homework?.firstOrNull { note.isAbout(it) }?.isDone == true
            })
    }

    /**
     * Rows are matched by subject + test name + date, and values within such a group are compared as a
     * multiset: two tests sharing a name and date stay apart, and one of them changing is one change.
     * A removed row is not news.
     */
    fun grades(previous: List<GradeRow>, current: List<GradeRow>): List<GradeChange> {
        val before = previous.groupBy { it.key }
        val changes = mutableListOf<GradeChange>()
        current.groupBy { it.key }.forEach { (key, rows) ->
            val left = before[key].orEmpty().map { it.grade }.toMutableList()
            val unmatched = mutableListOf<Pair<Int, GradeRow>>()
            rows.forEachIndexed { index, row -> if (!left.remove(row.grade)) unmatched += index to row }
            unmatched.forEachIndexed { i, (occurrence, row) -> changes += GradeChange(row, left.getOrNull(i), occurrence) }
        }
        return changes
    }

    /** The whole new day with what changed marked, or null when nothing did. */
    fun day(previous: List<Lesson>, current: List<Lesson>): List<LessonRow>? {
        val before = previous.groupBy { it.hour }.mapValues { it.value.toMutableList() }
        val rows = current.map { lesson ->
            val was = before[lesson.hour]?.let { list -> (list.firstOrNull { it.sameAs(lesson) } ?: list.firstOrNull())?.also { list.remove(it) } }
            val mark = when {
                was != null && was.sameAs(lesson) -> null
                lesson.cancelled -> Mark.REMOVED
                was == null -> Mark.NEW
                else -> Mark.CHANGED
            }
            LessonRow(lesson, mark, was?.takeIf { mark != null })
        }
        val gone = before.values.flatten().filterNot { it.cancelled }.map { LessonRow(it.copy(cancelled = true), Mark.REMOVED, it) }
        if (rows.none { it.mark != null } && gone.isEmpty()) return null
        return (rows + gone).sortedBy { it.lesson.hour }
    }

    fun attendance(previous: List<AttendanceEvent>, current: List<AttendanceEvent>): List<AttendanceEvent> {
        val left = previous.map { it.key }.toMutableList()
        return current.filterNot { left.remove(it.key) }
    }
}
