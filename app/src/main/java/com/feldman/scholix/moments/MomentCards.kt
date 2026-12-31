package com.feldman.scholix.moments

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import androidx.compose.ui.graphics.toArgb
import com.feldman.scholix.pages.scheduleColor
import com.feldman.scholix.ui.components.subjectIconName
import java.time.LocalDate
import java.time.ZoneId

/** Which Scholix page a card opens. */
enum class CardPage { GRADES, SCHEDULE, ATTENDANCE, MESSAGES, HOMEWORK }

/**
 * A launcher card, before it becomes the launcher's Bundle (LauncherCards). Kept plain so it can be
 * saved, published again on the launcher's refresh, and tested.
 */
data class CardSpec(
    val id: String,
    val providerId: String,
    val page: CardPage,
    val title: String,
    val subtitle: String,
    val publicTitle: String,
    val value: String = "",
    val valueLabel: String = "",
    val rows: List<CardRow> = emptyList(),
    val expiresAt: Long,
    val dismissOnOpen: Boolean,
    val date: String = "",
    /** The message to open, when the card is about one. */
    val item: String = "",
) {
    /** The launcher's `content` JSON, cut to its limits. */
    fun content(): String {
        val json = JSONObject()
        if (value.isNotBlank()) json.put("value", value.cut(8))
        if (valueLabel.isNotBlank()) json.put("value_label", valueLabel.cut(60))
        if (rows.isNotEmpty()) json.put("rows", JSONArray(fitting(rows).map { it.toJson() }))
        return json.toString().let { if (it.length <= 4000) it else copy(rows = rows.dropLast(1)).content() }
    }

    fun toJson(): JSONObject = JSONObject().put("id", id).put("provider", providerId).put("page", page.name).put("title", title)
        .put("subtitle", subtitle).put("public", publicTitle).put("value", value).put("valueLabel", valueLabel)
        .put("rows", JSONArray(rows.map { it.toJson() })).put("expires", expiresAt).put("dismiss", dismissOnOpen).put("date", date).put("item", item)

    companion object {
        fun fromJson(o: JSONObject): CardSpec? = runCatching {
            val rows = o.optJSONArray("rows") ?: JSONArray()
            CardSpec(o.getString("id"), o.optString("provider"), CardPage.valueOf(o.getString("page")), o.optString("title"),
                o.optString("subtitle"), o.optString("public"), o.optString("value"), o.optString("valueLabel"),
                (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }.map(CardRow::fromJson),
                o.getLong("expires"), o.optBoolean("dismiss"), o.optString("date"), o.optString("item"))
        }.getOrNull()
    }
}

/** [color] and [icon] (a Material Symbol) give a row the look its subject has in the schedule. */
data class CardRow(
    val text: String, val lead: String = "", val note: String = "", val was: String = "", val mark: Mark? = null,
    val color: String = "", val icon: String = "",
) {
    fun toJson(): JSONObject = JSONObject().put("text", text.ifBlank { "—" }.cut(80)).apply {
        if (lead.isNotBlank()) put("lead", lead.cut(12))
        if (note.isNotBlank()) put("note", note.cut(60))
        if (was.isNotBlank()) put("was", was.cut(80))
        mark?.let { put("mark", it.wire) }
        if (color.isNotBlank()) put("color", color)
        if (icon.isNotBlank()) put("icon", icon)
    }

    companion object {
        fun fromJson(o: JSONObject) = CardRow(o.optString("text"), o.optString("lead"), o.optString("note"), o.optString("was"),
            Mark.entries.firstOrNull { it.wire == o.optString("mark") }, o.optString("color"), o.optString("icon"))
    }
}

/** The launcher takes 8 rows. A long day keeps every changed lesson it can, still in order. */
internal fun fitting(rows: List<CardRow>): List<CardRow> = if (rows.size <= 8) rows else
    rows.withIndex().sortedBy { if (it.value.mark != null) 0 else 1 }.take(8).sortedBy { it.index }.map { it.value }

private fun String.cut(max: Int) = if (length <= max) this else take(max - 1).trimEnd() + "…"

object MomentCards {
    const val DAY_MS = 24 * 60 * 60 * 1000L

    fun build(providerId: String, moments: List<Moment>, now: Long, zone: ZoneId, today: LocalDate): List<CardSpec> =
        moments.flatMap { moment ->
            when (moment) {
                is Moment.Grades -> listOf(grades(providerId, moment.changes, now))
                is Moment.ScheduleDay -> listOf(schedule(providerId, moment, now, zone, today))
                is Moment.Attendance -> attendance(providerId, moment.events, now)
                is Moment.Messages -> messages(providerId, moment.messages, now)
                is Moment.Homework -> homework(providerId, moment.items, now)
            }
        }

    private fun grades(providerId: String, changes: List<GradeChange>, now: Long): CardSpec {
        if (changes.size == 1) {
            val c = changes.single()
            return CardSpec(
                id = "grade:" + hash(providerId, c.row.key, c.occurrence.toString()), providerId = providerId, page = CardPage.GRADES,
                title = c.row.subject.ifBlank { c.row.name }, subtitle = if (c.previous != null) "Grade changed" else "New grade",
                publicTitle = if (c.previous != null) "Grade changed" else "New grade", value = c.row.grade, valueLabel = c.row.name,
                rows = c.previous?.let { listOf(CardRow(text = c.row.name, lead = c.row.grade, note = day(c.row.date) ?: c.row.date, was = it, mark = Mark.CHANGED)) }.orEmpty(),
                expiresAt = now + DAY_MS, dismissOnOpen = true)
        }
        val changed = changes.count { it.previous != null }
        val title = when (changed) {
            0 -> "${changes.size} new grades"
            changes.size -> "${changes.size} grades changed"
            else -> "${changes.size} grades updated"
        }
        return CardSpec(
            id = "grades:" + hash(providerId, *changes.map { it.row.key + "#" + it.occurrence + "=" + it.row.grade }.toTypedArray()),
            providerId = providerId, page = CardPage.GRADES, title = title, subtitle = changes.map { it.row.subject }.distinct().joinToString(", "),
            publicTitle = "New grades",
            rows = changes.map { CardRow(text = it.row.name, lead = it.row.grade, note = it.row.subject, was = it.previous.orEmpty(),
                mark = if (it.previous != null) Mark.CHANGED else Mark.NEW) },
            expiresAt = now + DAY_MS, dismissOnOpen = true)
    }

    private fun schedule(providerId: String, day: Moment.ScheduleDay, now: Long, zone: ZoneId, today: LocalDate): CardSpec {
        val date = LocalDate.parse(day.date)
        val title = when (date) {
            today -> "Today's schedule changed"
            today.plusDays(1) -> "Tomorrow's schedule changed"
            else -> "Schedule changed"
        }
        val endOfDay = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return CardSpec(
            id = "schedule:" + hash(providerId, day.date), providerId = providerId, page = CardPage.SCHEDULE, title = title,
            // The title says it and the marked lessons show it.
            subtitle = "", publicTitle = "Schedule changed", rows = lessons(day.rows),
            expiresAt = minOf(endOfDay, now + DAY_MS), dismissOnOpen = false, date = day.date)
    }

    private fun attendance(providerId: String, events: List<AttendanceEvent>, now: Long): List<CardSpec> {
        fun row(e: AttendanceEvent) = CardRow(text = e.subject.ifBlank { e.type }, lead = shortDate(e.date), note = e.remark.ifBlank { e.teacher })
        // Each event is its own card, but a burst (a day of absences) must not take every launcher slot.
        if (events.size <= 2) return events.map { e ->
            CardSpec(id = "attendance:" + hash(providerId, e.key), providerId = providerId, page = CardPage.ATTENDANCE,
                title = e.type.ifBlank { "Attendance" }, subtitle = listOf(e.subject, day(e.date) ?: e.date).filter { it.isNotBlank() }.joinToString(" · "),
                publicTitle = "Attendance update", rows = listOf(row(e)), expiresAt = now + DAY_MS, dismissOnOpen = true)
        }
        return listOf(CardSpec(id = "attendance:" + hash(providerId, *events.map { it.key }.toTypedArray()), providerId = providerId,
            page = CardPage.ATTENDANCE, title = "${events.size} attendance events", subtitle = events.map { it.type }.distinct().joinToString(", "),
            publicTitle = "Attendance update", rows = events.map { row(it).copy(note = it.type) }, expiresAt = now + DAY_MS, dismissOnOpen = true))
    }

    private fun messages(providerId: String, messages: List<MessageRow>, now: Long): List<CardSpec> {
        if (messages.size <= 2) return messages.map { m ->
            CardSpec(id = "message:" + hash(providerId, m.id), providerId = providerId, page = CardPage.MESSAGES,
                title = m.subject.ifBlank { m.sender }.ifBlank { "New message" }, subtitle = m.sender, publicTitle = "New message",
                rows = listOf(CardRow(text = m.sender, lead = m.time, note = if (m.files) "Has files" else "")),
                expiresAt = now + DAY_MS, dismissOnOpen = true, item = m.id)
        }
        return listOf(CardSpec(id = "messages:" + hash(providerId, *messages.map { it.id }.toTypedArray()), providerId = providerId,
            page = CardPage.MESSAGES, title = "${messages.size} new messages", subtitle = messages.map { it.sender }.distinct().joinToString(", "),
            publicTitle = "New messages", rows = messages.map { CardRow(text = it.subject, lead = it.time, note = it.sender) },
            expiresAt = now + DAY_MS, dismissOnOpen = true))
    }

    private fun homework(providerId: String, items: List<HomeworkRow>, now: Long): List<CardSpec> {
        if (items.size <= 2) return items.map { h ->
            val due = shortDate(h.due)
            val summary = h.text.replace(Regex("\\s+"), " ").trim()
            CardSpec(
                id = "homework:" + hash(providerId, h.id.toString()),
                providerId = providerId,
                page = CardPage.HOMEWORK,
                title = h.subject.ifBlank { "New homework" },
                subtitle = listOf(summary, due).filter { it.isNotBlank() }.joinToString(" · "),
                publicTitle = "New homework",
                rows = listOf(CardRow(text = summary.ifBlank { h.subject }, lead = due, note = h.teacher)),
                expiresAt = now + DAY_MS,
                dismissOnOpen = true,
                item = h.id.toString(),
            )
        }
        return listOf(CardSpec(
            id = "homework:" + hash(providerId, *items.map { it.id.toString() }.toTypedArray()),
            providerId = providerId,
            page = CardPage.HOMEWORK,
            title = "${items.size} new homework",
            subtitle = items.map { it.subject }.distinct().joinToString(", "),
            publicTitle = "New homework",
            rows = items.map { h ->
                CardRow(
                    text = h.subject.ifBlank { "Homework" },
                    lead = shortDate(h.due),
                    note = h.text.replace(Regex("\\s+"), " ").trim(),
                    mark = Mark.NEW,
                    color = "#%06X".format(scheduleColor(h.subject).color.toArgb() and 0xFFFFFF),
                    icon = subjectIconName(h.subject),
                )
            },
            expiresAt = now + DAY_MS,
            dismissOnOpen = true,
        ))
    }

    /** The day as dd/MM/yyyy, the way Webtop's app writes it, or null when [date] is something else. */
    fun day(date: String): String? = Regex("""(\d{4})-(\d{2})-(\d{2}).*""").matchEntire(date)?.destructured?.let { (y, m, d) -> "$d/$m/$y" }
        ?: date.takeIf { Regex("""\d{2}/\d{2}/\d{4}""").matches(it) }

    /** The same student can be connected twice. Their second card is the first one again, not another. */
    fun once(card: CardSpec, shown: List<CardSpec>): CardSpec =
        shown.firstOrNull { it.said() == card.said() }?.let { card.copy(id = it.id, providerId = it.providerId) } ?: card

    private fun CardSpec.said() = listOf(page, title, subtitle, value, valueLabel, rows, date, item)

    /** Lessons as the schedule page draws them. The same lesson twice in a row is one longer lesson. */
    internal fun lessons(rows: List<LessonRow>): List<CardRow> {
        val out = mutableListOf<CardRow>()
        var last: LessonRow? = null
        var start = ""
        for (row in rows) {
            val l = row.lesson
            val (from, to) = l.time.split("-").map { it.trim() }.let { it.first() to it.getOrElse(1) { "" } }
            val subject = l.subject.replace("``", "\"")
            val card = CardRow(text = subject, lead = "",
                note = listOf(l.room, l.note).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { l.teacher },
                // What the lesson was before: its subject, else its teacher, else its room.
                was = row.was?.let { w ->
                    when {
                        w.subject != l.subject -> w.subject.replace("``", "\"")
                        w.teacher != l.teacher -> w.teacher
                        w.room != l.room -> w.room
                        else -> ""
                    }
                }.orEmpty(),
                mark = row.mark, color = "#%06X".format(scheduleColor(l.subject).color.toArgb() and 0xFFFFFF), icon = subjectIconName(l.subject))
            val joins = out.isNotEmpty() && out.last().copy(lead = "") == card && last?.lesson?.hour == l.hour - 1
            if (!joins) start = from
            val lead = listOf(start, to).filter { it.isNotBlank() }.joinToString("–").ifBlank { l.hour.toString() }
            if (joins) out[out.lastIndex] = card.copy(lead = lead) else out += card.copy(lead = lead)
            last = row
        }
        return out
    }

    /** Webtop dates come as dd/MM/yyyy or yyyy-MM-dd; the lead has room for 12 characters. */
    fun shortDate(date: String): String = when {
        Regex("""\d{4}-\d{2}-\d{2}.*""").matches(date) -> date.substring(8, 10) + "/" + date.substring(5, 7)
        Regex("""\d{2}/\d{2}/\d{4}""").matches(date) -> date.substring(0, 5)
        else -> date.take(12)
    }

    fun hash(vararg parts: String): String = MessageDigest.getInstance("SHA-256").digest(parts.joinToString("\u0000").toByteArray())
        .take(8).joinToString("") { "%02x".format(it) }
}
