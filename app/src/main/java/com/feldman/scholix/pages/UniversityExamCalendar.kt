package com.feldman.scholix.pages

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * University exams and quizzes (Bar-Ilan Shoham/Inbar) saved on the device.
 *
 * Each entry keeps the source it was read from, so the calendar never shows a date
 * without saying where it came from. Entries are kept by stable id: a repeat import
 * replaces an entry with the same id and leaves the others alone.
 */
internal data class UniversityExam(
    val id: String,
    val date: LocalDate,
    val courseCode: String,
    val courseName: String,
    /** "exam" (מבחן) or "quiz" (בוחן). */
    val kind: String,
    /** e.g. "מועד א'", "בוחן אמצע". */
    val label: String,
    val time: String = "",
    val room: String = "",
    val notes: String = "",
    val source: String = "",
) {
    fun toCalendarItem(): SchoolCalendarItem = SchoolCalendarItem(
        id = id,
        date = date,
        title = courseName,
        subtitle = listOf(label, time).filter(String::isNotBlank).joinToString(" · "),
        details = listOfNotNull(
            courseCode.takeIf(String::isNotBlank),
            notes.takeIf(String::isNotBlank),
            source.takeIf(String::isNotBlank)?.let { "מקור: $it" },
        ),
        rooms = listOfNotNull(room.takeIf(String::isNotBlank)),
        isExam = true,
    )

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("date", date.toString()).put("courseCode", courseCode)
        .put("courseName", courseName).put("kind", kind).put("label", label)
        .put("time", time).put("room", room).put("notes", notes).put("source", source)

    companion object {
        fun fromJson(o: JSONObject): UniversityExam? = runCatching {
            UniversityExam(
                id = o.getString("id"),
                date = LocalDate.parse(o.getString("date")),
                courseCode = o.optString("courseCode"),
                courseName = o.getString("courseName"),
                kind = o.optString("kind", "exam"),
                label = o.optString("label"),
                time = o.optString("time"),
                room = o.optString("room"),
                notes = o.optString("notes"),
                source = o.optString("source"),
            )
        }.getOrNull()
    }
}

internal object UniversityExamCalendar {
    const val PREFS = "university_exams"
    const val KEY = "items"

    fun parse(json: String?): List<UniversityExam> {
        if (json.isNullOrBlank()) return emptyList()
        val array = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        return (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(UniversityExam::fromJson) }
            .distinctBy { it.id }
    }

    /** Entries with the same id are replaced; all other saved entries are kept. */
    fun merge(existing: List<UniversityExam>, incoming: List<UniversityExam>): List<UniversityExam> {
        val byId = LinkedHashMap<String, UniversityExam>()
        existing.forEach { byId[it.id] = it }
        incoming.forEach { byId[it.id] = it }
        return byId.values.sortedWith(compareBy<UniversityExam> { it.date }.thenBy { it.courseName })
    }

    fun serialize(items: List<UniversityExam>): String = JSONArray(items.map { it.toJson() }).toString()

    fun load(context: Context): List<UniversityExam> =
        parse(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null))

    fun save(context: Context, items: List<UniversityExam>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, serialize(items)).apply()
    }
}
