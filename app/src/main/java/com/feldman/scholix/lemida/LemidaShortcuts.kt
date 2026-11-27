package com.feldman.scholix.lemida

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import org.json.JSONArray

/**
 * Starred Lemida courses and items (assignments, files, links, anything in a course). Ids are
 * Lemida's own course and module numbers, so a star survives renames and refreshes. On-device
 * preferences only; nothing is sent to Lemida.
 */
@Stable
internal class LemidaFavourites(private val prefs: SharedPreferences) {
    var items by mutableStateOf(prefs.getStringSet(ITEMS, emptySet()).orEmpty().toSet())
        private set
    var courses by mutableStateOf(prefs.getStringSet(COURSES, emptySet()).orEmpty().mapNotNull(String::toIntOrNull).toSet())
        private set

    fun isItem(id: String) = id in items
    fun isCourse(id: Int) = id in courses

    fun toggleItem(id: String) {
        items = if (id in items) items - id else items + id
        prefs.edit().putStringSet(ITEMS, items).apply()
    }

    fun toggleCourse(id: Int) {
        courses = if (id in courses) courses - id else courses + id
        prefs.edit().putStringSet(COURSES, courses.map(Int::toString).toSet()).apply()
    }

    /** Starred courses first, keeping the given order within each group. */
    fun <T> starredFirst(list: List<T>, course: (T) -> Int): List<T> = list.sortedBy { if (course(it) in courses) 0 else 1 }

    companion object {
        private const val ITEMS = "items"
        private const val COURSES = "courses"
        fun of(context: Context) = LemidaFavourites(context.applicationContext.getSharedPreferences("lemida_favourites", Context.MODE_PRIVATE))
    }
}

@Composable
internal fun rememberLemidaFavourites(): LemidaFavourites {
    val context = LocalContext.current
    return remember(context) { LemidaFavourites.of(context) }
}

/**
 * Which quick filters a Lemida page offers, and in what order. Each page ("work" for
 * assignments, "content" for course content) keeps its own choice; unknown or removed
 * filters are dropped, and filters added in a later version are offered at the end.
 */
@Stable
internal class LemidaQuickFilters(private val prefs: SharedPreferences, private val page: String, private val all: List<String>) {
    var chosen by mutableStateOf(read(prefs.getString(page, null), all))
        private set

    fun save(filters: List<String>) {
        chosen = filters.filter { it in all }.distinct()
        prefs.edit().putString(page, encode(chosen, all)).apply()
    }

    fun reset() {
        chosen = all
        prefs.edit().remove(page).apply()
    }

    companion object {
        /** A stored choice is the shown filters, then a marker, then every filter known when it was saved. */
        private const val KNOWN = "\u0000known"

        fun encode(chosen: List<String>, all: List<String>): String =
            JSONArray().apply { chosen.forEach(::put); put(KNOWN); all.forEach(::put) }.toString()

        fun read(raw: String?, all: List<String>): List<String> {
            raw ?: return all
            val values = runCatching { JSONArray(raw).let { a -> (0 until a.length()).map(a::getString) } }.getOrNull() ?: return all
            val marker = values.indexOf(KNOWN)
            val shown = (if (marker < 0) values else values.take(marker)).filter { it in all }.distinct()
            val known = if (marker < 0) all.toSet() else values.drop(marker + 1).toSet()
            return shown + all.filter { it !in known && it !in shown }
        }

        fun of(context: Context, page: String, all: List<String>) = LemidaQuickFilters(
            context.applicationContext.getSharedPreferences("lemida_quick_filters", Context.MODE_PRIVATE), page, all)
    }
}

@Composable
internal fun rememberLemidaQuickFilters(page: String, all: List<String>): LemidaQuickFilters {
    val context = LocalContext.current
    return remember(context, page, all) { LemidaQuickFilters.of(context, page, all) }
}
