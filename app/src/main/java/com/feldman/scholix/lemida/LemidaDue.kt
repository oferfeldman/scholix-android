package com.feldman.scholix.lemida

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** When an activity is due. [dayOnly] when only a day is stated, as in "(להגשה ל21.12.26)". */
data class LemidaDue(val at: Long, val dayOnly: Boolean = false) {
    private fun day(zone: ZoneId): LocalDate = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()

    fun isPast(now: Long): Boolean = at < now

    /** "Due today, 23:59", "Due tomorrow", "Due Mon 28 Dec, 23:59". */
    fun label(now: Long, zone: ZoneId = LemidaDue.zone): String {
        val day = day(zone)
        val days = ChronoUnit.DAYS.between(Instant.ofEpochMilli(now).atZone(zone).toLocalDate(), day)
        val name = when (days) {
            0L -> "today"
            1L -> "tomorrow"
            else -> DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH).format(day)
        }
        val time = if (dayOnly) "" else ", " + DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(at).atZone(zone))
        return "Due $name$time"
    }

    companion object {
        val zone: ZoneId = ZoneId.of("Asia/Jerusalem")

        private val months = listOf("ינואר|january", "פברואר|february", "מרץ|march", "אפריל|april", "מאי|may", "יוני|june",
            "יולי|july", "אוגוסט|august", "ספטמבר|september", "אוקטובר|october", "נובמבר|november", "דצמבר|december")
            .flatMapIndexed { index, names -> names.split('|').map { it to index + 1 } }.toMap()
        private val stated = Regex("(?:מועד הגשה|תאריך הגשה|להגשה עד|\\bdue|נסגר|\\bcloses?)[^:\\d]*:\\s*[^\\d:]{0,20}?(\\d{1,2})\\s+(\\p{L}+)\\s+(\\d{4})(?:,\\s*(\\d{1,2}):(\\d{2})(?:\\s*([AP]M))?)?",
            RegexOption.IGNORE_CASE)
        // A title counts only when it says the date is a hand-in date and gives its year.
        private val inTitle = Regex("(?:להגשה|הגשה|\\bdue)[^\\d]{0,12}(\\d{1,2})[./](\\d{1,2})[./](\\d{4}|\\d{2})(?!\\d)", RegexOption.IGNORE_CASE)

        /** The hand-in time in an activity's own dates text ("מועד הגשה סופי: יום שני, 28 דצמבר 2026, 23:59"). */
        fun fromDates(text: String): LemidaDue? = stated.findAll(text).lastOrNull()?.let { match ->
            val (day, month, year, hour, minute, half) = match.destructured
            val number = months[month.lowercase()] ?: return null
            runCatching {
                val date = LocalDate.of(year.toInt(), number, day.toInt())
                if (hour.isBlank()) endOf(date) else {
                    val h = hour.toInt().let { if (half.isBlank()) it else it % 12 + if (half.equals("PM", true)) 12 else 0 }
                    LemidaDue(LocalDateTime.of(date, LocalTime.of(h, minute.toInt())).atZone(zone).toInstant().toEpochMilli())
                }
            }.getOrNull()
        }

        /** The hand-in day a lecturer wrote in the title, such as "תרגיל בית 9 (להגשה ל21.12.26)". */
        fun fromTitle(title: String): LemidaDue? = inTitle.find(title)?.let { match ->
            val (day, month, year) = match.destructured
            runCatching { endOf(LocalDate.of(year.toInt().let { if (it < 100) 2000 + it else it }, month.toInt(), day.toInt())) }.getOrNull()
        }

        private fun endOf(day: LocalDate) = LemidaDue(day.atTime(23, 59).atZone(zone).toInstant().toEpochMilli(), dayOnly = true)

        /** What is stated for [item]: Lemida's timeline first, then its own page, then its title. */
        fun of(item: Homework, timeline: Map<String, Long>?): LemidaDue? =
            timeline?.get(item.id)?.let { LemidaDue(it * 1000) } ?: fromDates(item.dates) ?: fromTitle(item.title)

        private val submitted = Regex("הוגש למתן ציון|submitted for grading", RegexOption.IGNORE_CASE)

        /** Whether the activity's page, as last read, says it was handed in. */
        fun handedIn(detail: HomeworkDetail?): Boolean =
            detail?.tables.orEmpty().any { table -> table.any { row -> row.drop(1).any(submitted::containsMatchIn) } }

        /**
         * What is still ahead within [days], soonest first. Lemida's timeline drops work once it is
         * handed in; for work it doesn't list, [detail] tells whether it was.
         */
        fun upcoming(items: List<Homework>, timeline: Map<String, Long>?, now: Long, days: Int = 14,
                     detail: (Homework) -> HomeworkDetail? = { null }): List<Pair<Homework, LemidaDue>> =
            items.mapNotNull { item -> of(item, timeline)?.let { item to it } }
                .filter { (item, due) -> !due.isPast(now) && due.at <= now + days * 86_400_000L &&
                    (timeline?.containsKey(item.id) == true || !handedIn(detail(item))) }
                .sortedBy { it.second.at }

        fun timelineRequest(nowSeconds: Long): String = JSONArray().put(JSONObject().put("index", 0)
            .put("methodname", "core_calendar_get_action_events_by_timesort")
            .put("args", JSONObject().put("limitnum", 50).put("timesortfrom", nowSeconds - 86_400)
                .put("limittononsuspendedevents", true))).toString()

        /** Due times by activity id, from the timeline's answer. An opening time is not a due time. */
        fun timeline(answer: Any?): Map<String, Long> {
            val events = requireNotNull((answer as? JSONObject)?.optJSONArray("events")) { "Unexpected Moodle timeline." }
            val due = linkedMapOf<String, Long>()
            for (index in 0 until events.length()) {
                val event = events.getJSONObject(index)
                if (event.optString("eventtype") in setOf("open", "gradingdue")) continue
                val course = event.optJSONObject("course")?.optInt("id") ?: continue
                val (type, id) = listOf(event.optString("url"), event.optJSONObject("action")?.optString("url").orEmpty())
                    .firstNotNullOfOrNull { LemidaParser.activity(it, anyType = true) } ?: continue
                val at = event.optLong("timesort")
                if (at > 0) due.merge("$course:$type:$id", at, ::minOf)
            }
            return due
        }

        fun encode(timeline: Map<String, Long>): String = JSONObject(timeline).toString()
        fun decode(raw: String): Map<String, Long> = runCatching {
            JSONObject(raw).let { json -> json.keys().asSequence().associateWith { json.getLong(it) } }
        }.getOrDefault(emptyMap())
    }
}
