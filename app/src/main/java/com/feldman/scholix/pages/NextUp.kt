package com.feldman.scholix.pages

import com.feldman.scholix.lemida.Homework
import com.feldman.scholix.lemida.HomeworkDetail
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * "Next up" on the home page: Lemida homework that is due soon and the saved university exams and
 * quizzes, in one list ordered by date. Only dates that Lemida or the exam calendar actually give are
 * used; an item without a readable due date is left out rather than guessed.
 */
internal data class NextUpItem(
    val key: String,
    val title: String,
    val course: String,
    val due: LocalDateTime,
    /** "homework", "exam" or "quiz". */
    val kind: String,
    /** Set for homework: the Lemida item to open. */
    val homeworkId: String? = null,
    /** True when only the date is known (an exam without a time). */
    val dateOnly: Boolean = false,
)

internal object NextUp {
    const val HOMEWORK_DAYS = 14L
    const val EXAM_DAYS = 30L
    /** How far after its label a date may start ("יום ראשון, " and the like come first). */
    private const val DATE_REACH = 40
    /** A timed exam stays listed this long after it starts. */
    private const val EXAM_HOURS = 3L

    private val months = mapOf(
        "ינואר" to 1, "פברואר" to 2, "מרץ" to 3, "מרס" to 3, "אפריל" to 4, "מאי" to 5, "יוני" to 6,
        "יולי" to 7, "אוגוסט" to 8, "ספטמבר" to 9, "אוקטובר" to 10, "נובמבר" to 11, "דצמבר" to 12,
        "january" to 1, "february" to 2, "march" to 3, "april" to 4, "may" to 5, "june" to 6,
        "july" to 7, "august" to 8, "september" to 9, "october" to 10, "november" to 11, "december" to 12,
    )

    // Moodle's activity dates, e.g. "מועד הגשה סופי: יום ראשון, 14 דצמבר 2025, 23:59" or "Due: Sunday, 14 December 2025, 11:59 PM".
    private val dueLabel = Regex("(מועד הגשה סופי|מועד הגשה|תאריך הגשה|להגשה עד|נסגר|Due|Closes|Closed)\\s*:", RegexOption.IGNORE_CASE)
    private val date = Regex("(\\d{1,2})\\s+([\\p{L}]+)\\s+(\\d{4})(?:,\\s*(\\d{1,2}):(\\d{2})\\s*(AM|PM)?)?", RegexOption.IGNORE_CASE)

    /** The due date in Moodle's activity-dates text, or null when it has none. */
    fun dueDate(text: String): LocalDateTime? {
        // The last label that has its own date right after it, on the same line: a label without a date
        // must not borrow one from a later line.
        return dueLabel.findAll(text).toList().asReversed().firstNotNullOfOrNull { label ->
            val rest = text.substring(label.range.last + 1).substringBefore('\n').take(DATE_REACH)
            date.find(rest)?.let(::parse)
        }
    }

    private fun parse(m: MatchResult): LocalDateTime? {
        val month = months[m.groupValues[2].lowercase()] ?: return null
        val day = m.groupValues[1].toInt(); val year = m.groupValues[3].toInt()
        var hour = m.groupValues[4].toIntOrNull() ?: 23
        val minute = m.groupValues[5].toIntOrNull() ?: 59
        when (m.groupValues[6].uppercase()) {
            "PM" -> { if (hour !in 1..12) return null; if (hour < 12) hour += 12 }
            "AM" -> { if (hour !in 1..12) return null; if (hour == 12) hour = 0 }
        }
        return runCatching { LocalDateTime.of(year, month, day, hour, minute) }.getOrNull()
    }

    fun items(homework: List<Pair<Homework, HomeworkDetail?>>, exams: List<UniversityExam>,
              now: LocalDateTime): List<NextUpItem> {
        val homeworkItems = homework.mapNotNull { (item, detail) ->
            val due = dueDate(item.dates) ?: detail?.dates?.let(::dueDate) ?: return@mapNotNull null
            if (due.isBefore(now) || due.isAfter(now.plusDays(HOMEWORK_DAYS))) return@mapNotNull null
            NextUpItem("hw:${item.id}", item.title, item.course, due, "homework", homeworkId = item.id)
        }
        val examItems = exams.mapNotNull { exam ->
            val time = Regex("(\\d{1,2}):(\\d{2})").find(exam.time)
                ?.let { LocalTime.of(it.groupValues[1].toInt().coerceIn(0, 23), it.groupValues[2].toInt().coerceIn(0, 59)) }
            val at = exam.date.atTime(time ?: LocalTime.of(23, 59))
            val over = if (time != null) at.plusHours(EXAM_HOURS).isBefore(now) else exam.date.isBefore(now.toLocalDate())
            if (over || exam.date.isAfter(now.toLocalDate().plusDays(EXAM_DAYS))) return@mapNotNull null
            val kind = if (exam.kind == "quiz") "quiz" else "exam"
            NextUpItem("exam:${exam.id}", exam.label.ifBlank { if (kind == "quiz") "Quiz" else "Exam" }, exam.courseName,
                at, kind, dateOnly = time == null)
        }
        return (homeworkItems + examItems).sortedWith(compareBy<NextUpItem> { it.due }.thenBy { it.title })
    }

    /** "Today 23:59", "Tomorrow 09:00", "In 3 days · Sun 14 Dec", for the row's second line. */
    fun whenText(item: NextUpItem, now: LocalDateTime): String {
        val days = java.time.temporal.ChronoUnit.DAYS.between(now.toLocalDate(), item.due.toLocalDate())
        val clock = if (item.dateOnly) "" else " %02d:%02d".format(item.due.hour, item.due.minute)
        val day = item.due.toLocalDate()
        return when (days) {
            0L -> "Today$clock"
            1L -> "Tomorrow$clock"
            else -> "In $days days · ${day.dayOfWeek.name.take(3).lowercase().replaceFirstChar { it.uppercase() }} " +
                "${day.dayOfMonth} ${day.month.name.take(3).lowercase().replaceFirstChar { it.uppercase() }}$clock"
        }
    }
}
