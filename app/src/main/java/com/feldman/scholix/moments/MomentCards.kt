package com.feldman.scholix.moments

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId

/** Which Scholix page a card opens. */
enum class CardPage { GRADES, SCHEDULE, ATTENDANCE }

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
) {
    /** The launcher's `content` JSON, cut to its limits. */
    fun content(): String {
        val json = JSONObject()
        if (value.isNotBlank()) json.put("value", value.cut(8))
        if (valueLabel.isNotBlank()) json.put("value_label", valueLabel.cut(60))
        if (rows.isNotEmpty()) json.put("rows", JSONArray(rows.take(8).map { it.toJson() }))
        return json.toString().let { if (it.length <= 4000) it else copy(rows = rows.dropLast(1)).content() }
    }

    fun toJson(): JSONObject = JSONObject().put("id", id).put("provider", providerId).put("page", page.name).put("title", title)
        .put("subtitle", subtitle).put("public", publicTitle).put("value", value).put("valueLabel", valueLabel)
        .put("rows", JSONArray(rows.map { it.toJson() })).put("expires", expiresAt).put("dismiss", dismissOnOpen).put("date", date)

    companion object {
        fun fromJson(o: JSONObject): CardSpec? = runCatching {
            val rows = o.optJSONArray("rows") ?: JSONArray()
            CardSpec(o.getString("id"), o.optString("provider"), CardPage.valueOf(o.getString("page")), o.optString("title"),
                o.optString("subtitle"), o.optString("public"), o.optString("value"), o.optString("valueLabel"),
                (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }.map(CardRow::fromJson),
                o.getLong("expires"), o.optBoolean("dismiss"), o.optString("date"))
        }.getOrNull()
    }
}

data class CardRow(val text: String, val lead: String = "", val note: String = "", val was: String = "", val mark: Mark? = null) {
    fun toJson(): JSONObject = JSONObject().put("text", text.ifBlank { "—" }.cut(80)).apply {
        if (lead.isNotBlank()) put("lead", lead.cut(12))
        if (note.isNotBlank()) put("note", note.cut(60))
        if (was.isNotBlank()) put("was", was.cut(80))
        mark?.let { put("mark", it.wire) }
    }

    companion object {
        fun fromJson(o: JSONObject) = CardRow(o.optString("text"), o.optString("lead"), o.optString("note"), o.optString("was"),
            Mark.entries.firstOrNull { it.wire == o.optString("mark") })
    }
}

private fun String.cut(max: Int) = if (length <= max) this else take(max - 1).trimEnd() + "…"

object MomentCards {
    const val DAY_MS = 24 * 60 * 60 * 1000L

    fun build(providerId: String, moments: List<Moment>, now: Long, zone: ZoneId, today: LocalDate): List<CardSpec> =
        moments.flatMap { moment ->
            when (moment) {
                is Moment.Grades -> listOf(grades(providerId, moment.changes, now))
                is Moment.ScheduleDay -> listOf(schedule(providerId, moment, now, zone, today))
                is Moment.Attendance -> attendance(providerId, moment.events, now)
            }
        }

    private fun grades(providerId: String, changes: List<GradeChange>, now: Long): CardSpec {
        if (changes.size == 1) {
            val c = changes.single()
            return CardSpec(
                id = "grade:" + hash(providerId, c.row.key, c.occurrence.toString()), providerId = providerId, page = CardPage.GRADES,
                title = c.row.subject.ifBlank { c.row.name }, subtitle = if (c.previous != null) "Grade changed" else "New grade",
                publicTitle = if (c.previous != null) "Grade changed" else "New grade", value = c.row.grade, valueLabel = c.row.name,
                rows = c.previous?.let { listOf(CardRow(text = c.row.name, lead = c.row.grade, note = c.row.date, was = it, mark = Mark.CHANGED)) }.orEmpty(),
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
        val changed = day.rows.count { it.mark != null }
        return CardSpec(
            id = "schedule:" + hash(providerId, day.date), providerId = providerId, page = CardPage.SCHEDULE, title = title,
            subtitle = if (changed == 1) "1 lesson changed" else "$changed lessons changed", publicTitle = "Schedule changed",
            rows = day.rows.map { row ->
                val l = row.lesson
                CardRow(text = l.subject, lead = l.time.ifBlank { l.hour.toString() },
                    note = listOf(l.room, l.note).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { l.teacher },
                    // What the lesson was before: its subject, else its teacher, else its room.
                    was = row.was?.let { w ->
                        when {
                            w.subject != l.subject -> w.subject
                            w.teacher != l.teacher -> w.teacher
                            w.room != l.room -> w.room
                            else -> ""
                        }
                    }.orEmpty(),
                    mark = row.mark)
            },
            expiresAt = minOf(endOfDay, now + DAY_MS), dismissOnOpen = false, date = day.date)
    }

    private fun attendance(providerId: String, events: List<AttendanceEvent>, now: Long): List<CardSpec> {
        fun row(e: AttendanceEvent) = CardRow(text = e.subject.ifBlank { e.type }, lead = shortDate(e.date), note = e.remark.ifBlank { e.teacher })
        // Each event is its own card, but a burst (a day of absences) must not take every launcher slot.
        if (events.size <= 2) return events.map { e ->
            CardSpec(id = "attendance:" + hash(providerId, e.key), providerId = providerId, page = CardPage.ATTENDANCE,
                title = e.type.ifBlank { "Attendance" }, subtitle = listOf(e.subject, e.date).filter { it.isNotBlank() }.joinToString(" · "),
                publicTitle = "Attendance update", rows = listOf(row(e)), expiresAt = now + DAY_MS, dismissOnOpen = true)
        }
        return listOf(CardSpec(id = "attendance:" + hash(providerId, *events.map { it.key }.toTypedArray()), providerId = providerId,
            page = CardPage.ATTENDANCE, title = "${events.size} attendance events", subtitle = events.map { it.type }.distinct().joinToString(", "),
            publicTitle = "Attendance update", rows = events.map { row(it).copy(note = it.type) }, expiresAt = now + DAY_MS, dismissOnOpen = true))
    }

    /** Webtop dates come as dd/MM/yyyy or yyyy-MM-dd; the lead has room for 12 characters. */
    private fun shortDate(date: String): String = when {
        Regex("""\d{4}-\d{2}-\d{2}.*""").matches(date) -> date.substring(8, 10) + "/" + date.substring(5, 7)
        Regex("""\d{2}/\d{2}/\d{4}""").matches(date) -> date.substring(0, 5)
        else -> date.take(12)
    }

    fun hash(vararg parts: String): String = MessageDigest.getInstance("SHA-256").digest(parts.joinToString("\u0000").toByteArray())
        .take(8).joinToString("") { "%02x".format(it) }
}
