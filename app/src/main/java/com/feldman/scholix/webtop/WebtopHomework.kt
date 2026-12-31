package com.feldman.scholix.webtop

import android.content.Context
import com.feldman.scholix.api.PlatformStorage
import com.feldman.scholix.api.platforms.WebtopPlatform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Cleans Webtop's double-backtick quotes (`יח``ל` -> `יח"ל`) and invisible bidi marks. */
fun cleanWebtopText(raw: String?): String = raw.orEmpty()
    .takeUnless { it == "null" }.orEmpty()
    .replace("``", "\"")
    .replace("\u200E", "").replace("\u200F", "")
    .replace("\u202A", "").replace("\u202B", "").replace("\u202C", "")
    .replace("\r\n", "\n").replace("\r", "\n")
    .trim()

data class WebtopHomeworkItem(
    val id: Long,
    val subjectId: Int,
    val subjectName: String,
    val teacherName: String,
    val isFillUpTeacher: Boolean,
    val text: String,
    val lessonTopic: String,
    val lessonDate: String,
    val lessonHour: Int?,
    val due: String,
    val dueHour: Int?,
    val dueHasTime: Boolean,
    val filesCount: Int,
    val isDone: Boolean,
    val markedByRole: String,
    val markedAt: String,
    val isNew: Boolean,
    val isUpdated: Boolean,
) {
    fun dueDateOrNull(): LocalDate? = parseIsoDate(due)
    fun lessonDateOrNull(): LocalDate? = parseIsoDate(lessonDate)
    fun dueTimeOrNull(): String? = if (!dueHasTime) null else Regex("""T(\d{2}:\d{2})""").find(due)?.groupValues?.get(1)

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("subjectId", subjectId)
        .put("subjectName", subjectName)
        .put("teacherName", teacherName)
        .put("isFillUpTeacher", isFillUpTeacher)
        .put("text", text)
        .put("lessonTopic", lessonTopic)
        .put("lessonDate", lessonDate)
        .put("lessonHour", lessonHour ?: JSONObject.NULL)
        .put("due", due)
        .put("dueHour", dueHour ?: JSONObject.NULL)
        .put("dueHasTime", dueHasTime)
        .put("filesCount", filesCount)
        .put("isDone", isDone)
        .put("markedByRole", markedByRole)
        .put("markedAt", markedAt)
        .put("isNew", isNew)
        .put("isUpdated", isUpdated)

    companion object {
        fun fromJson(o: JSONObject): WebtopHomeworkItem? {
            val id = o.optLong("id", -1L)
            if (id <= 0L) return null
            return WebtopHomeworkItem(
                id = id,
                subjectId = o.optInt("subjectId", 0),
                subjectName = cleanWebtopText(o.optString("subjectName")),
                teacherName = cleanWebtopText(o.optString("teacherName")),
                isFillUpTeacher = o.optBoolean("isFillUpTeacher", false),
                text = cleanWebtopText(o.optString("text")),
                lessonTopic = cleanWebtopText(o.optString("lessonTopic")),
                lessonDate = cleanWebtopText(o.optString("lessonDate")),
                lessonHour = if (o.isNull("lessonHour")) null else o.optInt("lessonHour"),
                due = cleanWebtopText(o.optString("due")),
                dueHour = if (o.isNull("dueHour")) null else o.optInt("dueHour"),
                dueHasTime = o.optBoolean("dueHasTime", false),
                filesCount = o.optInt("filesCount", 0),
                isDone = o.optBoolean("isDone", false),
                markedByRole = cleanWebtopText(o.optString("markedByRole")),
                markedAt = cleanWebtopText(o.optString("markedAt")),
                isNew = o.optBoolean("isNew", false),
                isUpdated = o.optBoolean("isUpdated", false),
            )
        }
    }
}

data class WebtopHomeworkAttachment(
    val fileName: String,
    val displayName: String,
    val fileUrl: String,
    val extension: String,
    val fileSize: Long?,
) {
    val label: String get() = displayName.ifBlank { fileName }.ifBlank { "Attachment" }
    val isPdf: Boolean get() = extension.equals(".pdf", ignoreCase = true) || label.endsWith(".pdf", ignoreCase = true)

    companion object {
        fun fromJson(o: JSONObject): WebtopHomeworkAttachment? {
            val url = cleanWebtopText(o.optString("fileUrl"))
            if (url.isBlank()) return null
            return WebtopHomeworkAttachment(
                fileName = cleanWebtopText(o.optString("fileName")),
                displayName = cleanWebtopText(o.optString("displayName")),
                fileUrl = url,
                extension = cleanWebtopText(o.optString("fileExtantion").ifBlank { o.optString("fileExtension") }),
                fileSize = if (o.isNull("fileSize")) null else o.optLong("fileSize"),
            )
        }
    }
}

data class WebtopHomeworkDetail(
    val item: WebtopHomeworkItem,
    val lessonHourName: String,
    val dueHourName: String,
    val files: List<WebtopHomeworkAttachment>,
    val lessonFiles: List<WebtopHomeworkAttachment>,
    val markedByName: String,
    val notFound: Boolean,
) {
    companion object {
        fun fromJson(o: JSONObject): WebtopHomeworkDetail? {
            if (o.optBoolean("notFound", false)) return null
            val item = WebtopHomeworkItem.fromJson(o) ?: return null
            fun parseFiles(arr: JSONArray?): List<WebtopHomeworkAttachment> {
                if (arr == null) return emptyList()
                return (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(WebtopHomeworkAttachment::fromJson) }
            }
            return WebtopHomeworkDetail(
                item = item,
                lessonHourName = cleanWebtopText(o.optString("lessonHourName")),
                dueHourName = cleanWebtopText(o.optString("dueHourName")),
                files = parseFiles(o.optJSONArray("files")),
                lessonFiles = parseFiles(o.optJSONArray("lessonFiles")),
                markedByName = cleanWebtopText(o.optString("markedByName")),
                notFound = false,
            )
        }
    }
}

data class WebtopHomeworkSubject(
    val subjectId: Int,
    val name: String,
    val openCount: Int,
) {
    fun toJson(): JSONObject = JSONObject().put("subjectId", subjectId).put("name", name).put("openCount", openCount)

    companion object {
        fun fromJson(o: JSONObject): WebtopHomeworkSubject? {
            val id = o.optInt("subjectId", -1)
            if (id < 0) return null
            return WebtopHomeworkSubject(id, cleanWebtopText(o.optString("name")), o.optInt("openCount", 0))
        }
    }
}

data class WebtopHomeworkFileItem(
    val id: Long,
    val historyId: Long,
    val isHomework: Boolean,
    val subjectId: Int,
    val subjectName: String,
    val teacherName: String,
    val lessonTopic: String,
    val lessonDate: String,
    val attachment: WebtopHomeworkAttachment,
) {
    companion object {
        fun fromJson(o: JSONObject): WebtopHomeworkFileItem? {
            val fileObj = o.optJSONObject("file") ?: return null
            val att = WebtopHomeworkAttachment.fromJson(fileObj) ?: return null
            return WebtopHomeworkFileItem(
                id = o.optLong("id", 0L),
                historyId = o.optLong("historyId", 0L),
                isHomework = o.optBoolean("isHomework", false),
                subjectId = o.optInt("subjectId", 0),
                subjectName = cleanWebtopText(o.optString("subjectName")),
                teacherName = cleanWebtopText(o.optString("teacherName")),
                lessonTopic = cleanWebtopText(o.optString("lessonTopic")),
                lessonDate = cleanWebtopText(o.optString("lessonDate")),
                attachment = att,
            )
        }
    }
}

data class WebtopCursor(val lessonDate: String, val id: Long)

data class WebtopHomeworkSnapshot(
    val weekStart: String = "",
    val weekEnd: String = "",
    val today: String = "",
    val weekDone: Int = 0,
    val weekTotal: Int = 0,
    val items: List<WebtopHomeworkItem> = emptyList(),
    val subjects: List<WebtopHomeworkSubject> = emptyList(),
    val updatedAt: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("weekStart", weekStart)
        .put("weekEnd", weekEnd)
        .put("today", today)
        .put("weekDone", weekDone)
        .put("weekTotal", weekTotal)
        .put("items", JSONArray(items.map { it.toJson() }))
        .put("subjects", JSONArray(subjects.map { it.toJson() }))
        .put("updatedAt", updatedAt)

    companion object {
        fun fromDueResponse(due: JSONObject, subjects: List<WebtopHomeworkSubject>): WebtopHomeworkSnapshot {
            val week = due.optJSONObject("week")
            val progress = due.optJSONObject("progress")
            val arr = due.optJSONArray("items") ?: JSONArray()
            val items = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(WebtopHomeworkItem::fromJson) }
            return WebtopHomeworkSnapshot(
                weekStart = cleanWebtopText(week?.optString("weekStart")),
                weekEnd = cleanWebtopText(week?.optString("weekEnd")),
                today = cleanWebtopText(week?.optString("today")),
                weekDone = progress?.optInt("done", 0) ?: 0,
                weekTotal = progress?.optInt("total", 0) ?: 0,
                items = items,
                subjects = subjects,
                updatedAt = System.currentTimeMillis(),
            )
        }

        fun fromCache(o: JSONObject?): WebtopHomeworkSnapshot {
            if (o == null) return WebtopHomeworkSnapshot()
            val itemsArr = o.optJSONArray("items") ?: JSONArray()
            val subsArr = o.optJSONArray("subjects") ?: JSONArray()
            return WebtopHomeworkSnapshot(
                weekStart = o.optString("weekStart"),
                weekEnd = o.optString("weekEnd"),
                today = o.optString("today"),
                weekDone = o.optInt("weekDone", 0),
                weekTotal = o.optInt("weekTotal", 0),
                items = (0 until itemsArr.length()).mapNotNull { itemsArr.optJSONObject(it)?.let(WebtopHomeworkItem::fromJson) },
                subjects = (0 until subsArr.length()).mapNotNull { subsArr.optJSONObject(it)?.let(WebtopHomeworkSubject::fromJson) },
                updatedAt = o.optLong("updatedAt", 0L),
            )
        }
    }
}

enum class HomeworkDueBucket(val label: String) {
    OVERDUE("Overdue"),
    TODAY("Due today"),
    THIS_WEEK("This week"),
    UPCOMING("Upcoming"),
    NO_DUE("No due date"),
    DONE("Completed"),
}

object WebtopHomeworkGrouping {
    fun bucketOf(item: WebtopHomeworkItem, today: LocalDate, weekEnd: LocalDate?): HomeworkDueBucket {
        if (item.isDone) return HomeworkDueBucket.DONE
        val due = item.dueDateOrNull() ?: return HomeworkDueBucket.NO_DUE
        return when {
            due.isBefore(today) -> HomeworkDueBucket.OVERDUE
            due == today -> HomeworkDueBucket.TODAY
            weekEnd != null && !due.isAfter(weekEnd) -> HomeworkDueBucket.THIS_WEEK
            else -> HomeworkDueBucket.UPCOMING
        }
    }

    fun groupByDue(items: List<WebtopHomeworkItem>, today: LocalDate, weekEnd: LocalDate?): List<Pair<HomeworkDueBucket, List<WebtopHomeworkItem>>> {
        val grouped = items.groupBy { bucketOf(it, today, weekEnd) }
        return HomeworkDueBucket.entries.mapNotNull { bucket ->
            val list = grouped[bucket]?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val sorted = when (bucket) {
                HomeworkDueBucket.OVERDUE, HomeworkDueBucket.TODAY, HomeworkDueBucket.THIS_WEEK, HomeworkDueBucket.UPCOMING ->
                    list.sortedWith(compareBy<WebtopHomeworkItem> { it.due }.thenByDescending { it.lessonDate })
                HomeworkDueBucket.NO_DUE, HomeworkDueBucket.DONE ->
                    list.sortedByDescending { it.lessonDate.ifBlank { it.due } }
            }
            bucket to sorted
        }
    }

    fun applyDoneLocally(snapshot: WebtopHomeworkSnapshot, historyId: Long, isDone: Boolean, markedAt: String = "", markedByRole: String = ""): WebtopHomeworkSnapshot {
        val existing = snapshot.items.firstOrNull { it.id == historyId }
        val delta = if (existing == null || existing.isDone == isDone) 0 else if (isDone) 1 else -1
        val inWeek = existing?.dueDateOrNull()?.let { d ->
            val start = parseIsoDate(snapshot.weekStart)
            val end = parseIsoDate(snapshot.weekEnd)
            start != null && end != null && !d.isBefore(start) && !d.isAfter(end)
        } == true
        val nextItems = snapshot.items.map {
            if (it.id == historyId) it.copy(
                isDone = isDone,
                markedAt = if (isDone) markedAt.ifBlank { it.markedAt } else "",
                markedByRole = if (isDone) markedByRole.ifBlank { it.markedByRole } else "",
            ) else it
        }
        val nextSubjects = if (existing != null && delta != 0 && existing.due.isNotBlank()) {
            snapshot.subjects.map { s ->
                if (s.subjectId == existing.subjectId) s.copy(openCount = (s.openCount - delta).coerceAtLeast(0)) else s
            }
        } else snapshot.subjects
        return snapshot.copy(
            weekDone = if (inWeek) (snapshot.weekDone + delta).coerceIn(0, snapshot.weekTotal.coerceAtLeast(snapshot.weekDone + delta)) else snapshot.weekDone,
            items = nextItems,
            subjects = nextSubjects,
        )
    }
}

internal fun parseIsoDate(raw: String): LocalDate? {
    val head = raw.trim().take(10)
    if (head.length < 10) return null
    return runCatching { LocalDate.parse(head) }.getOrNull()
}

internal fun formatShortDate(raw: String): String {
    val date = parseIsoDate(raw) ?: return raw
    return date.format(DateTimeFormatter.ofPattern("dd/MM"))
}

internal fun formatMediumDate(raw: String): String {
    val date = parseIsoDate(raw) ?: return raw
    return date.format(DateTimeFormatter.ofPattern("EEE, dd/MM/yyyy"))
}

internal fun formatMarkedAt(raw: String): String {
    if (raw.isBlank()) return ""
    val clean = raw.substringBefore('.').substringBefore('+').substringBefore('Z')
    return runCatching {
        LocalDateTime.parse(clean).format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"))
    }.getOrElse { formatShortDate(raw) }
}

/** Shared in-memory + SharedPreferences cache per Webtop account so list & detail stay in sync. */
object WebtopHomeworkStore {
    private const val PREFS = "webtop_homework_cache"
    private val flows = mutableMapOf<String, MutableStateFlow<WebtopHomeworkSnapshot>>()

    @Synchronized
    fun flow(context: Context, providerId: String): StateFlow<WebtopHomeworkSnapshot> =
        mutableFlow(context, providerId).asStateFlow()

    @Synchronized
    private fun mutableFlow(context: Context, providerId: String): MutableStateFlow<WebtopHomeworkSnapshot> =
        flows.getOrPut(providerId) {
            val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val saved = prefs.getString("snap:$providerId", null)?.let { runCatching { JSONObject(it) }.getOrNull() }
            MutableStateFlow(WebtopHomeworkSnapshot.fromCache(saved))
        }

    private fun persist(context: Context, providerId: String, snapshot: WebtopHomeworkSnapshot) {
        mutableFlow(context, providerId).value = snapshot
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString("snap:$providerId", snapshot.toJson().toString()).apply()
    }

    suspend fun refresh(context: Context, platform: WebtopPlatform): Result<WebtopHomeworkSnapshot> = withContext(Dispatchers.IO) {
        val beforeCookies = platform.cookies
        try {
            val due = platform.getHomeworkByDue()
            if (due.has("error")) return@withContext Result.failure(IllegalStateException(due.optString("error")))
            val subjectsJson = platform.getHomeworkSubjects()
            val subjects = if (subjectsJson.length() > 0 && subjectsJson.optJSONObject(0)?.has("error") == true) {
                mutableFlow(context, platform.id).value.subjects
            } else {
                (0 until subjectsJson.length()).mapNotNull { subjectsJson.optJSONObject(it)?.let(WebtopHomeworkSubject::fromJson) }
            }
            val snap = WebtopHomeworkSnapshot.fromDueResponse(due, subjects)
            persist(context, platform.id, snap)
            Result.success(snap)
        } finally {
            PlatformStorage.saveWebtopSession(context, platform, beforeCookies)
        }
    }

    suspend fun setDone(context: Context, platform: WebtopPlatform, historyId: Long, isDone: Boolean): Result<WebtopHomeworkSnapshot> {
        val previous = mutableFlow(context, platform.id).value
        val optimistic = WebtopHomeworkGrouping.applyDoneLocally(previous, historyId, isDone)
        persist(context, platform.id, optimistic)
        return withContext(Dispatchers.IO) {
            val beforeCookies = platform.cookies
            try {
                val res = platform.setHomeworkDone(historyId, isDone)
                if (res.has("error") || res.optBoolean("notFound", false) || res.optBoolean("readOnly", false)) {
                    persist(context, platform.id, previous)
                    return@withContext Result.failure(IllegalStateException(res.optString("error").ifBlank { "Could not update homework status" }))
                }
                val confirmed = WebtopHomeworkGrouping.applyDoneLocally(
                    previous, historyId, res.optBoolean("isDone", isDone),
                    markedAt = cleanWebtopText(res.optString("markedAt")),
                    markedByRole = cleanWebtopText(res.optString("markedByRole")),
                )
                persist(context, platform.id, confirmed)
                Result.success(confirmed)
            } catch (e: Exception) {
                persist(context, platform.id, previous)
                Result.failure(e)
            } finally {
                PlatformStorage.saveWebtopSession(context, platform, beforeCookies)
            }
        }
    }

    suspend fun loadSubjectPage(
        context: Context,
        platform: WebtopPlatform,
        subjectId: Int,
        cursor: WebtopCursor? = null,
    ): Result<Pair<List<WebtopHomeworkItem>, WebtopCursor?>> = withContext(Dispatchers.IO) {
        val beforeCookies = platform.cookies
        try {
            val res = platform.getHomeworkBySubject(subjectId, cursor?.lessonDate, cursor?.id)
            if (res.has("error")) return@withContext Result.failure(IllegalStateException(res.optString("error")))
            val arr = res.optJSONArray("items") ?: JSONArray()
            val items = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(WebtopHomeworkItem::fromJson) }
            val next = res.optJSONObject("nextCursor")?.let { c ->
                val date = cleanWebtopText(c.optString("lessonDate"))
                val id = c.optLong("id", -1L)
                if (date.isNotBlank() && id > 0L) WebtopCursor(date, id) else null
            }
            Result.success(items to next)
        } finally {
            PlatformStorage.saveWebtopSession(context, platform, beforeCookies)
        }
    }

    suspend fun loadDetail(context: Context, platform: WebtopPlatform, historyId: Long): Result<WebtopHomeworkDetail> = withContext(Dispatchers.IO) {
        val beforeCookies = platform.cookies
        try {
            val res = platform.getHomeworkDetail(historyId)
            if (res.has("error")) return@withContext Result.failure(IllegalStateException(res.optString("error")))
            val detail = WebtopHomeworkDetail.fromJson(res)
                ?: return@withContext Result.failure(IllegalStateException("not_found"))
            Result.success(detail)
        } finally {
            PlatformStorage.saveWebtopSession(context, platform, beforeCookies)
        }
    }

    suspend fun loadFiles(
        context: Context,
        platform: WebtopPlatform,
        subjectId: Int? = null,
        search: String? = null,
        cursor: WebtopCursor? = null,
    ): Result<Pair<List<WebtopHomeworkFileItem>, WebtopCursor?>> = withContext(Dispatchers.IO) {
        val beforeCookies = platform.cookies
        try {
            val res = platform.getHomeworkFiles(subjectId, search, cursor?.lessonDate, cursor?.id)
            if (res.has("error")) return@withContext Result.failure(IllegalStateException(res.optString("error")))
            val arr = res.optJSONArray("items") ?: JSONArray()
            val items = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(WebtopHomeworkFileItem::fromJson) }
            val next = res.optJSONObject("nextCursor")?.let { c ->
                val date = cleanWebtopText(c.optString("lessonDate"))
                val id = c.optLong("fileId", c.optLong("id", -1L))
                if (date.isNotBlank() && id > 0L) WebtopCursor(date, id) else null
            }
            Result.success(items to next)
        } finally {
            PlatformStorage.saveWebtopSession(context, platform, beforeCookies)
        }
    }
}
