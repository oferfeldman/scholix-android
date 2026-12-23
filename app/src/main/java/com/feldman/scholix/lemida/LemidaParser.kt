package com.feldman.scholix.lemida

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONException
import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.math.BigInteger

/** [start] and [end] are Lemida's own course dates in seconds, 0 when it states none. */
data class LemidaCourse(val id: Int, val name: String, val shortName: String = "", val category: String = "",
                        val start: Long = 0, val end: Long = 0) {
    companion object {
        fun encode(courses: List<LemidaCourse>) = JSONArray(courses.map {
            JSONObject().put("id", it.id).put("name", it.name).put("shortName", it.shortName)
                .put("category", it.category).put("start", it.start).put("end", it.end)
        }).toString()
        fun decode(raw: String): List<LemidaCourse> = JSONArray(raw).let { array ->
            (0 until array.length()).map { array.getJSONObject(it).let { course ->
                LemidaCourse(course.getInt("id"), course.getString("name"), course.optString("shortName"),
                    course.optString("category"), course.optLong("start"), course.optLong("end"))
            } }
        }

        /** One course as Moodle's course list describes it. */
        fun fromMoodle(course: JSONObject): LemidaCourse {
            fun text(key: String) = if (course.isNull(key)) "" else Jsoup.parse(course.optString(key)).text()
            return LemidaCourse(course.getInt("id"), Jsoup.parse(course.getString("fullname")).text(),
                text("shortname"), text("coursecategory"), course.optLong("startdate"), course.optLong("enddate"))
        }
    }
}

data class Homework(val id: String, val courseId: Int, val course: String,
                    val title: String, val type: String, val url: String, val dates: String) {
    fun matchesSearch(vararg queries: String): Boolean =
        LemidaSearch.matches(queries.toList(), title, course, LemidaActivities.group(type), moduleName(type))
    fun json() = JSONObject().put("id", id).put("courseId", courseId).put("course", course)
        .put("title", title).put("type", type).put("url", url).put("dates", dates)
    companion object {
        fun fromJson(j: JSONObject) = Homework(j.getString("id"), j.getInt("courseId"),
            j.getString("course"), j.getString("title"), j.getString("type"),
            j.getString("url"), j.optString("dates"))
    }
}

data class HomeworkDetail(val description: String, val dates: String, val tables: List<List<List<String>>>, val text: String,
                          val notices: List<String> = emptyList(), val tableCaptions: List<String> = emptyList(),
                          val pdfs: List<LemidaPdf> = emptyList()) {
    fun json() = JSONObject().put("description", description).put("dates", dates).put("text", text)
        .put("tables", JSONArray(tables.map { table -> JSONArray(table.map { JSONArray(it) }) }))
        .put("notices", JSONArray(notices))
        .put("tableCaptions", JSONArray(tableCaptions))
        .put("pdfs", JSONArray(pdfs.map { JSONObject().put("name", it.name).put("url", it.url) }))
    companion object {
        fun fromJson(raw: String): HomeworkDetail {
            val j = JSONObject(raw)
            val tables = j.getJSONArray("tables")
            return HomeworkDetail(j.optString("description"), j.optString("dates"),
                (0 until tables.length()).map { t ->
                    val rows = tables.getJSONArray(t)
                    (0 until rows.length()).map { r ->
                        val cells = rows.getJSONArray(r)
                        (0 until cells.length()).map { cells.getString(it) }
                    }
                }, j.optString("text"), j.optJSONArray("notices")?.let { messages ->
                    (0 until messages.length()).map { messages.getString(it) }
                }.orEmpty(), j.optJSONArray("tableCaptions")?.let { captions ->
                    (0 until captions.length()).map { captions.getString(it) }
                }.orEmpty(), j.optJSONArray("pdfs")?.let { files ->
                    (0 until files.length()).map { files.getJSONObject(it) }.mapNotNull {
                        LemidaPdf.from(it.optString("name"), it.optString("url"))
                    }
                }.orEmpty())
        }
    }
}

object LemidaParser {
    const val BASE = "https://lemida.biu.ac.il"
    fun authenticated(html: String): Boolean {
        val doc = Jsoup.parse(html)
        return doc.body()?.hasClass("notloggedin") == false &&
            doc.selectFirst("a[href*=/login/logout.php]") != null
    }
    fun config(html: String, name: String): String? =
        Regex("\"${Regex.escape(name)}\"\\s*:\\s*(?:\"([^\"]+)\"|(\\d+))")
            .find(html)?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }

    /** Follow only a single university login entry observed in the returned Moodle page. */
    fun reconnectUrl(html: String): String? {
        val entries = Jsoup.parse(html, BASE).select("a[href]").mapNotNull { link ->
            runCatching {
                val uri = URI(BASE).resolve(link.attr("href"))
                if (uri.scheme != "https" || !uri.host.equals("lemida.biu.ac.il", ignoreCase = true) ||
                    uri.port !in setOf(-1, 443) || uri.userInfo != null ||
                    uri.path !in setOf("/auth/multioauth/login.php", "/login/index.php")) null
                else uri.toString()
            }.getOrNull()
        }.distinct()
        val providers = entries.filter { URI(it).path == "/auth/multioauth/login.php" }
        return if (providers.isNotEmpty()) providers.singleOrNull() else entries.singleOrNull()
    }

    /** A login redirect can be HTML with HTTP 200, not a JSON error envelope. */
    fun ajaxData(raw: String): Any {
        if (raw.trimStart().startsWith('<')) {
            val body = Jsoup.parse(raw).body()
            if (body.hasClass("notloggedin") || body.id().startsWith("page-login-")) throw LemidaSessionExpired()
            throw IOException("Unexpected Moodle page. Try Refresh or reconnect to Lemida.")
        }
        try {
            val envelope = JSONArray(raw)
            if (envelope.length() != 1) throw IOException("Unexpected Moodle API response. Previous assignments preserved.")
            val response = envelope.getJSONObject(0)
            if (response.optBoolean("error")) {
                val code = response.optJSONObject("exception")?.optString("errorcode").orEmpty()
                if (code in setOf("invalidsesskey", "requireloginerror", "servicerequireslogin")) throw LemidaSessionExpired()
                throw IOException("Moodle API is unavailable (${code.ifBlank { "unknown" }}). Previous assignments preserved.")
            }
            if (!response.has("data") || response.isNull("data")) throw IOException("Moodle returned no API data. Previous assignments preserved.")
            return response.get("data")
        } catch (e: JSONException) {
            throw IOException("Unexpected Moodle API response. Try Refresh or reconnect to Lemida.", e)
        }
    }

    /** The answers to several calls sent together, or null when any is missing or failed, to be asked one by one. */
    fun ajaxBatch(raw: String, count: Int): List<Any>? = runCatching {
        val envelope = JSONArray(raw)
        if (envelope.length() != count) null
        else List(count) { ajaxData(JSONArray().put(envelope.getJSONObject(it)).toString()) }
    }.getOrNull()

    /** Moodle returns current offset + processed count; only an empty stalled page is complete. */
    fun nextCourseOffset(data: JSONObject, offset: Int): Int {
        val courses = data.optJSONArray("courses")
        val next = data.opt("nextoffset")
        if (courses == null || next !is Int || next < offset ||
            (next == offset && courses.length() != 0)) {
            throw IOException("Course pagination did not finish; previous data preserved.")
        }
        return next
    }

    fun homework(html: String, courseId: Int, courseName: String): List<Homework> {
        val doc = Jsoup.parse(html, BASE)
        check(doc.body().id().startsWith("page-course-view")) { "Unexpected course page" }
        return doc.select(".activity").mapNotNull { item ->
            val a = item.selectFirst(".activityname a[href], a[href*=/mod/]") ?: return@mapNotNull null
            val url = runCatching { URI(BASE).resolve(a.attr("href")).toString() }.getOrNull()
                ?: return@mapNotNull null
            val (type, id) = activityIdentity(url) ?: return@mapNotNull null
            val title = item.selectFirst("[data-activityname]")?.attr("data-activityname")
                ?.takeIf { it.isNotBlank() } ?: a.text()
            if (!LemidaActivities.counts(type, title)) return@mapNotNull null
            val dates = item.select("[data-region=activity-dates], .activity-dates").text()
            Homework("$courseId:$type:$id", courseId, courseName, title, type, url.substringBefore('#'), dates)
        }.distinctBy { it.id }
    }

    fun stateHomework(raw: String, courseId: Int, courseName: String): List<Homework> {
        val modules = JSONObject(raw).getJSONArray("cm")
        return (0 until modules.length()).mapNotNull { index ->
            val module = modules.getJSONObject(index)
            // Moodle's accessvisible means available to everyone; uservisible includes this account's restrictions.
            if (!module.optBoolean("uservisible", true)) return@mapNotNull null
            val url = module.optString("url")
            val (type, id) = activityIdentity(url) ?: return@mapNotNull null
            val title = Jsoup.parse(module.getString("name")).text()
            if (!LemidaActivities.counts(type, title)) return@mapNotNull null
            Homework("$courseId:$type:$id", courseId, courseName, title, type, url.substringBefore('#'), "")
        }.distinctBy { it.id }
    }

    private fun activityIdentity(url: String): Pair<String, String>? = activity(url)

    /** Parse the endpoint and complete ID parameter, regardless of query ordering. */
    internal fun activity(url: String, anyType: Boolean = false): Pair<String, String>? = runCatching {
        val uri = URI(url)
        if (uri.scheme != "https" || !uri.host.equals("lemida.biu.ac.il", ignoreCase = true) ||
            uri.port !in setOf(-1, 443) || uri.userInfo != null) return null
        val type = Regex("^/mod/([a-z0-9]+)/view\\.php$")
            .matchEntire(uri.path.orEmpty())?.groupValues?.get(1)
            ?.takeIf { anyType || it in LemidaActivities.types || it in LemidaMaterial.types } ?: return null
        val ids = uri.rawQuery.orEmpty().split('&').mapNotNull { part ->
            val key = URLDecoder.decode(part.substringBefore('='), "UTF-8")
            if (key == "id") URLDecoder.decode(part.substringAfter('=', ""), "UTF-8") else null
        }
        val id = ids.singleOrNull() ?: return null
        if (!Regex("[0-9]+").matches(id) || (id.toLongOrNull() ?: 0) <= 0) return null
        type to id
    }.getOrNull()

    fun decode(raw: String): List<Homework> {
        val array = JSONArray(raw)
        return (0 until array.length()).map { Homework.fromJson(array.getJSONObject(it)) }
    }
    fun detail(html: String): HomeworkDetail {
        val doc = Jsoup.parse(html)
        val main = doc.selectFirst("#region-main") ?: throw IllegalStateException("Assignment page content is missing")
        if (doc.body().id() == "page-error" || main.selectFirst(".errorbox") != null) {
            throw IOException("Lemida could not open this assignment. Try refreshing the assignment list.")
        }
        main.select("script, style, noscript, form, button, nav").remove()
        val alerts = main.select(".alert")
        val visibleAlerts = alerts.filter { notice ->
            generateSequence(notice) { it.parent() }.none { element ->
                element.hasAttr("hidden") || element.attr("aria-hidden").equals("true", ignoreCase = true) ||
                    element.hasClass("d-none") ||
                    Regex("(?:^|;)\\s*(?:display\\s*:\\s*none|visibility\\s*:\\s*hidden)\\b", RegexOption.IGNORE_CASE)
                        .containsMatchIn(element.attr("style"))
            }
        }
        alerts.filter { it !in visibleAlerts }.forEach { it.remove() }
        val notices = visibleAlerts.filter { notice -> notice.parents().none { it in visibleAlerts } }
            .map { readableText(it) }.filter { it.isNotBlank() }.distinct()
        // Notices have their own section; don't repeat them in instructions or fallback text.
        alerts.remove()
        val pdfs = main.select("a[href], iframe[src], embed[src], object[data]").mapNotNull { element ->
            val url = element.attr(if (element.tagName() == "a") "href" else if (element.tagName() == "object") "data" else "src")
            val name = element.text().ifBlank { element.attr("title") }.ifBlank { element.attr("download") }
            val pdfHint = element.attr("type").equals("application/pdf", true) ||
                Regex("\\.pdf(?:$|[\\s)])", RegexOption.IGNORE_CASE).containsMatchIn(name)
            LemidaPdf.from(name, url, pdfHint)
        }.distinctBy { it.url }
        val parsedTables = main.select("table").mapNotNull { table ->
            val rows = table.select("tr").filter { row -> row.parents().firstOrNull { it.tagName() == "table" } == table }
                .map { row -> row.children().filter { it.tagName() in setOf("th", "td") }.map { cell ->
                    val content = cell.clone()
                    content.select("table").remove()
                    readableText(content)
                } }.filter { cells -> cells.any { it.isNotBlank() } }
            if (rows.isEmpty()) null else rows to table.children().firstOrNull { it.tagName() == "caption" }
                ?.let { readableText(it) }.orEmpty()
        }
        val descriptions = main.select(".activity-description, #intro, .generalbox")
        val topLevelDescriptions = descriptions.filter { element -> element.parents().none { it in descriptions } }
        return HomeworkDetail(topLevelDescriptions.joinToString("\n\n") { readableText(it) },
            main.select("[data-region=activity-dates], .activity-dates").text(), parsedTables.map { it.first },
            readableText(main), notices, parsedTables.map { it.second }, pdfs)
    }
    private fun readableText(element: Element): String {
        val content = element.clone()
        content.select("br").forEach { it.before("\n"); it.remove() }
        content.select("ol, ul, menu").forEach { list ->
            val items = list.children().filter { it.tagName() == "li" }
            val ordered = list.tagName() == "ol"
            val reversed = list.hasAttr("reversed")
            var ordinal = listOrdinal(list.attr("start"))
                ?: BigInteger.valueOf(if (reversed) items.size.toLong() else 1L)
            items.forEach { item ->
                if (ordered) ordinal = listOrdinal(item.attr("value")) ?: ordinal
                val marker = if (ordered) listMarker(ordinal, item.attr("type").ifEmpty { list.attr("type") }) + "." else "•"
                item.prependText("$marker ")
                ordinal += if (reversed) -BigInteger.ONE else BigInteger.ONE
            }
            // A nested list starts a new line, even if its parent item has no paragraph.
            list.prependText("\n")
            list.appendText("\n")
        }
        content.select("li").filter { it.parent()?.tagName() !in setOf("ol", "ul", "menu") }
            .forEach { it.prependText("• ") }
        content.select("th, td").forEach { it.appendText(" ") }
        content.select("p, div, li, h1, h2, h3, tr").forEach { it.appendText("\n") }
        return content.wholeText().lineSequence().map { it.trim().replace(Regex("[\\t ]+"), " ") }
            .filter { it.isNotBlank() }.joinToString("\n")
    }
    private fun listOrdinal(raw: String): BigInteger? =
        Regex("^[\\t\\n\\f\\r ]*([+-]?[0-9]+)").find(raw)?.groupValues?.get(1)?.let { BigInteger(it) }

    private fun listMarker(ordinal: BigInteger, type: String): String {
        if (type in setOf("a", "A") && ordinal.signum() > 0) {
            var remaining = ordinal
            val letters = StringBuilder()
            val radix = BigInteger.valueOf(26)
            while (remaining.signum() > 0) {
                val (quotient, remainder) = (remaining - BigInteger.ONE).divideAndRemainder(radix)
                letters.append('a' + remainder.toInt())
                remaining = quotient
            }
            return letters.reverse().toString().let { if (type == "A") it.uppercase() else it }
        }
        if (type in setOf("i", "I") && ordinal in BigInteger.ONE..BigInteger.valueOf(3999)) {
            var remaining = ordinal.toInt()
            val roman = StringBuilder()
            for ((value, symbol) in listOf(1000 to "M", 900 to "CM", 500 to "D", 400 to "CD",
                100 to "C", 90 to "XC", 50 to "L", 40 to "XL", 10 to "X", 9 to "IX", 5 to "V", 4 to "IV", 1 to "I")) {
                while (remaining >= value) { roman.append(symbol); remaining -= value }
            }
            return roman.toString().let { if (type == "i") it.lowercase() else it }
        }
        return ordinal.toString()
    }
    fun encode(items: List<Homework>) = JSONArray().apply { items.forEach { put(it.json()) } }.toString()
    // Keep the union: an activity temporarily hidden and later visible isn't new again.
    fun newItems(items: List<Homework>, seen: Set<String>?) =
        if (seen == null) emptyList() else items.filter { it.id !in seen }
    // Refresh queued titles/dates from the complete snapshot; don't announce withdrawn activities.
    fun pendingAlerts(items: List<Homework>, seen: Set<String>?, pending: List<Homework>): List<Homework> {
        val current = items.associateBy { it.id }
        return (pending + newItems(items, seen)).mapNotNull { current[it.id] }.distinctBy { it.id }
    }
}
