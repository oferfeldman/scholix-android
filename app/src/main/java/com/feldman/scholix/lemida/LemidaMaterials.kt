package com.feldman.scholix.lemida

import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup

/**
 * One thing a Lemida course shows: lecture slides, recitation sheets (תרגולים), whiteboard scans,
 * links, folders, forums, assignments, quizzes and the text the lecturer writes between them.
 * Kept with the course section it sits in, since lecturers organise a course by those sections
 * ("הרצאות", "תרגולים", "לוח").
 */
data class LemidaMaterial(
    val id: String,
    val courseId: Int,
    val course: String,
    val section: String,
    /** The section's place in the course, so sections keep Lemida's order. */
    val sectionIndex: Int,
    val title: String,
    val type: String,
    val url: String,
) {
    fun json(): JSONObject = JSONObject().put("id", id).put("courseId", courseId).put("course", course)
        .put("section", section).put("sectionIndex", sectionIndex).put("title", title).put("type", type).put("url", url)

    fun matchesSearch(vararg queries: String): Boolean =
        LemidaSearch.matches(queries.toList(), title, section, course, LemidaContent.category(type), moduleName(type))

    /** Lemida's own text between activities; it has no page of its own, so it opens in its course. */
    val isText get() = type == "label"

    companion object {
        /** Module types that are files to read, as counted beside a course's name. */
        val types = setOf("resource", "folder", "url", "page", "book")

        /** Shown in the course but never content in themselves (Moodle 4.5 subsections, question banks). */
        private val structural = setOf("subsection", "qbank")

        fun fromJson(json: JSONObject) = LemidaMaterial(json.getString("id"), json.getInt("courseId"),
            json.getString("course"), json.optString("section"), json.optInt("sectionIndex"),
            json.getString("title"), json.getString("type"), json.getString("url"))

        fun encode(items: List<LemidaMaterial>): String = JSONArray().apply { items.forEach { put(it.json()) } }.toString()

        fun decode(raw: String): List<LemidaMaterial> = runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).map { fromJson(array.getJSONObject(it)) }
        }.getOrDefault(emptyList())

        /**
         * Reads everything visible in one course's `core_courseformat_get_state` answer, in the
         * order Lemida shows it: by section, then by each section's own list.
         */
        fun fromState(raw: String, courseId: Int, courseName: String): List<LemidaMaterial> {
            val state = JSONObject(raw)
            val sections = state.optJSONArray("section") ?: JSONArray()
            val sectionOf = HashMap<String, Pair<Int, String>>()
            val placeOf = HashMap<String, Int>()
            for (index in 0 until sections.length()) {
                val section = sections.getJSONObject(index)
                val title = Jsoup.parse(section.optString("title")).text()
                sectionOf[section.optString("id")] = index to title
                section.optJSONArray("cmlist")?.let { list ->
                    for (place in 0 until list.length()) placeOf[list.optString(place)] = place
                }
            }
            val modules = state.optJSONArray("cm") ?: JSONArray()
            return (0 until modules.length()).mapNotNull { index ->
                val module = modules.getJSONObject(index)
                if (!module.optBoolean("uservisible", true)) return@mapNotNull null
                val url = module.optString("url")
                val cm = module.optString("id")
                val (type, id) = LemidaParser.activity(url, anyType = true) ?: run {
                    // Text and media placed between activities has no page of its own.
                    // "module" is the plugin name; "modname" is its translated display name.
                    val name = module.optString("module").ifBlank { module.optString("modname") }
                    if (name == "label" && Regex("[0-9]+").matches(cm)) "label" to cm else return@mapNotNull null
                }
                if (type in structural) return@mapNotNull null
                val title = Jsoup.parse(module.optString("name")).text().ifBlank { if (type == "label") return@mapNotNull null else "Untitled" }
                val (sectionIndex, section) = sectionOf[module.optString("sectionid")] ?: (Int.MAX_VALUE to "")
                val link = if (type == "label") "${LemidaParser.BASE}/course/view.php?id=$courseId#module-$cm" else url.substringBefore('#')
                Triple(LemidaMaterial("$courseId:$type:$id", courseId, courseName, section, sectionIndex, title, type, link),
                    placeOf[cm] ?: Int.MAX_VALUE, index)
            }.sortedWith(compareBy({ it.first.sectionIndex }, { it.second }, { it.third }))
                .map { it.first }.distinctBy { it.id }
        }
    }
}

/** Readable kinds of course content, for the quick filters and each row's description. */
object LemidaContent {
    const val FAVOURITES = "Favourites"
    val categories = listOf("Files", "Folders", "Links", "Pages", "Text", "Forums", "Assignments", "Quizzes",
        "Recordings", "Other")

    fun category(type: String): String = when (type) {
        "resource" -> "Files"
        "folder" -> "Folders"
        "url" -> "Links"
        "page", "book" -> "Pages"
        "label" -> "Text"
        "forum", "hsuforum", "ouilforum" -> "Forums"
        "assign", "assignment", "workshop", "vpl", "lti" -> "Assignments"
        "quiz" -> "Quizzes"
        "videostream", "zoom", "bigbluebuttonbn", "panopto", "kalvidres", "kalvidpres", "videofile", "ouilvideocollection" -> "Recordings"
        else -> "Other"
    }
}

/** A module's own name, for rows of kinds Scholix has no better word for. */
internal fun moduleName(type: String): String = when (type) {
    "resource" -> "File"
    "folder" -> "Folder"
    "url" -> "Link"
    "page", "book" -> "Page"
    "label" -> "Text"
    "forum", "hsuforum" -> "Forum"
    "assign", "assignment" -> "Assignment"
    "quiz" -> "Quiz"
    "workshop" -> "Workshop"
    "vpl" -> "Programming exercise"
    "lti" -> "External tool"
    "choice" -> "Poll"
    "feedback", "questionnaire" -> "Survey"
    "glossary" -> "Glossary"
    "wiki" -> "Wiki"
    "data" -> "Database"
    "lesson" -> "Lesson"
    "h5pactivity", "hvp" -> "Interactive content"
    "scorm" -> "SCORM package"
    "videostream", "videofile" -> "Recording"
    "zoom", "bigbluebuttonbn" -> "Online meeting"
    "board" -> "Board"
    "attendance" -> "Attendance"
    "chat" -> "Chat"
    else -> type.replaceFirstChar { it.uppercase() }
}
