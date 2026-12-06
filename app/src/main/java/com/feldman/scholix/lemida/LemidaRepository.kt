package com.feldman.scholix.lemida

import android.content.Context
import android.content.SharedPreferences
import android.webkit.WebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

data class LemidaSnapshot(val homework: List<Homework> = emptyList(), val courses: List<LemidaCourse> = emptyList(),
    val status: String = "", val updated: Long = 0, val enabled: Boolean = false, val needsLogin: Boolean = false,
    val loaded: Boolean = false, val account: String = "", val materials: List<LemidaMaterial> = emptyList())

class LemidaRepository internal constructor(context: Context, preferencesName: String,
    private val browserFactory: (Context, String?, WebView?) -> LemidaTransport) {
    constructor(context: Context, preferencesName: String = "lemida_sync") :
        this(context, preferencesName, { owner, agent, view -> LemidaBrowser(owner, agent, view) })
    val syncing get() = syncState.asStateFlow()
    private val prefs = context.applicationContext.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
    private val appContext = context.applicationContext
    fun enabled() = prefs.getBoolean("enabled", false)
    fun setEnabled(value: Boolean) { prefs.edit().putBoolean("enabled", value).apply() }
    fun status() = prefs.getString("status", "Sign in to Lemida to sync assignments.").orEmpty()
    fun lastSync() = prefs.getLong("last_sync", 0L)
    fun cached() = LemidaParser.decode(prefs.getString("homework", "[]") ?: "[]")
    fun cachedMaterials() = LemidaMaterial.decode(prefs.getString("materials", "[]") ?: "[]")
    fun cachedCourses(): List<LemidaCourse> = prefs.getString("courses", null)?.let { LemidaCourse.decode(it) }
        ?: cached().map { LemidaCourse(it.courseId, it.course) }.distinctBy { it.id }
    // Preference notifications carry no data; decode the snapshot off the UI thread only when it changes.
    val snapshots = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(Unit) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(Unit)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.conflate().map { snapshotOf(prefs.all) }.flowOn(Dispatchers.IO)

    /** The saved snapshot, read now, so a page can draw saved data on its first frame (and during its transition). */
    fun cachedSnapshot(): LemidaSnapshot = snapshotOf(prefs.all)

    private fun snapshotOf(values: Map<String, *>): LemidaSnapshot {
        // One atomic preference snapshot; never wait behind a network sync just to show saved data.
        // Unchanged lists come from the decode cache, so a page opening or a status line saved during a
        // sync neither parses the whole saved Lemida data again nor hands Compose new lists to redraw.
        val homework = decodedHomework.of(values["homework"] as? String ?: "[]")
        val courses = (values["courses"] as? String)?.let { decodedCourses.of(it) }
            ?: homework.map { LemidaCourse(it.courseId, it.course) }.distinctBy { it.id }.sortedBy { it.name }
        return LemidaSnapshot(homework, courses, values["status"] as? String ?: "",
            values["last_sync"] as? Long ?: 0L, values["enabled"] as? Boolean ?: false,
            values["needs_login"] as? Boolean ?: false, loaded = true, account = values["user_id"] as? String ?: "",
            materials = decodedMaterials.of(values["materials"] as? String ?: "[]"))
    }
    fun setUserAgent(value: String) { prefs.edit().putString("user_agent", value).apply() }
    private fun detailKey(item: Homework) = "detail:${prefs.getString("user_id", "")}:${item.id}"
    fun cachedDetail(item: Homework): HomeworkDetail? = prefs.getString(detailKey(item), null)?.let {
        runCatching { HomeworkDetail.fromJson(it) }.getOrNull()
    }
    suspend fun detail(item: Homework): HomeworkDetail = mutex.withLock {
        withContext(Dispatchers.IO) {
            val browser = withContext(Dispatchers.Main) { browserFactory(appContext, prefs.getString("user_agent", null), null) }
            try {
                browser.prepare()
                fun requireAccount(html: String) {
                    if (!LemidaParser.authenticated(html)) throw LemidaSessionExpired()
                    check(LemidaParser.config(html, "userId") == prefs.getString("user_id", null)) {
                        "The signed-in account changed. Refresh your assignments list first."
                    }
                }
                val html = try {
                    browser.get(item.url).also(::requireAccount)
                } catch (error: LemidaSessionExpired) {
                    if (error is LemidaVerificationRequired) throw error
                    // Only the dashboard follows the observed university SSO entry.
                    requireAccount(browser.get("${LemidaParser.BASE}/my/"))
                    browser.get(item.url).also(::requireAccount)
                }
                val result = LemidaParser.detail(html)
                val items = cached().map { cached ->
                    if (cached.id == item.id && result.dates.isNotBlank()) cached.copy(dates = result.dates) else cached
                }
                val editor = prefs.edit().putString(detailKey(item), result.json().toString())
                    .putString("homework", LemidaParser.encode(items))
                    .putBoolean("needs_login", false).putBoolean("login_notified", false)
                if (needsLogin()) editor.putString("status", "Connected to Lemida. Refresh to update all assignments.")
                check(editor.commit()) { "Could not save assignment details." }
                result
            } catch (e: LemidaSessionExpired) {
                prefs.edit().putBoolean("needs_login", true).putString("status", e.message).commit()
                throw e
            } finally { browser.close() }
        }
    }

    suspend fun openPdf(item: Homework, pdf: LemidaPdf): java.io.File = mutex.withLock {
        withContext(Dispatchers.IO) {
            require(LemidaPdf.allowedUrl(pdf.url) && cachedDetail(item)?.pdfs?.contains(pdf) == true) { "Refresh this assignment before opening its attachment." }
            val directory = java.io.File(appContext.cacheDir, "lemida-pdf").apply { mkdirs() }
            // Previews are temporary; bound leftovers from interrupted processes.
            directory.listFiles()?.filter { it.name.startsWith("attachment-") && it.extension == "pdf" }
                ?.sortedByDescending { it.lastModified() }?.drop(4)?.forEach { it.delete() }
            val file = java.io.File.createTempFile("attachment-", ".pdf", directory)
            val browser = withContext(Dispatchers.Main) { browserFactory(appContext, prefs.getString("user_agent", null), null) }
            var complete = false
            try {
                browser.prepare()
                val page = browser.get("${LemidaParser.BASE}/my/")
                if (!LemidaParser.authenticated(page)) throw LemidaSessionExpired()
                check(LemidaParser.config(page, "userId") == prefs.getString("user_id", null)) { "The signed-in account changed. Refresh your assignments list first." }
                browser.downloadPdf(pdf.url, file)
                LemidaPdf.requireFile(file)
                complete = true
                file
            } catch (e: LemidaSessionExpired) {
                prefs.edit().putBoolean("needs_login", true).putString("status", e.message).commit()
                throw e
            } finally {
                if (!complete) file.delete()
                browser.close()
            }
        }
    }

    /** Downloads posted course material that is a PDF; anything else opens on Lemida instead. */
    suspend fun openMaterial(material: LemidaMaterial): java.io.File = mutex.withLock {
        withContext(Dispatchers.IO) {
            require(material.type == "resource" && LemidaPdf.allowedUrl(material.url) &&
                cachedMaterials().any { it.id == material.id && it.url == material.url }) { "Refresh Lemida before opening this file." }
            val directory = java.io.File(appContext.cacheDir, "lemida-pdf").apply { mkdirs() }
            directory.listFiles()?.filter { it.name.startsWith("material-") && it.extension == "pdf" }
                ?.sortedByDescending { it.lastModified() }?.drop(4)?.forEach { it.delete() }
            val file = java.io.File.createTempFile("material-", ".pdf", directory)
            val browser = withContext(Dispatchers.Main) { browserFactory(appContext, prefs.getString("user_agent", null), null) }
            var complete = false
            try {
                browser.prepare()
                val page = browser.get("${LemidaParser.BASE}/my/")
                if (!LemidaParser.authenticated(page)) throw LemidaSessionExpired()
                check(LemidaParser.config(page, "userId") == prefs.getString("user_id", null)) { "The signed-in account changed. Refresh Lemida first." }
                browser.downloadPdf(material.url, file)
                LemidaPdf.requireFile(file)
                complete = true
                file
            } catch (e: LemidaSessionExpired) {
                prefs.edit().putBoolean("needs_login", true).putString("status", e.message).commit()
                throw e
            } finally {
                if (!complete) file.delete()
                browser.close()
            }
        }
    }

    /** Returns the account of the successfully committed snapshot, for guarded alert delivery. */
    suspend fun sync(view: WebView? = null): String = mutex.withLock {
        syncState.value = true
        try {
            withContext(Dispatchers.IO) {
                val browser = withContext(Dispatchers.Main) { browserFactory(appContext, prefs.getString("user_agent", null), view) }
                try {
                    browser.prepare()
                    var authenticatedPageRead = false
                    suspend fun readSnapshot(): String {
                        val homepage = browser.get("${LemidaParser.BASE}/my/")
                        if (!LemidaParser.authenticated(homepage)) throw LemidaSessionExpired()
                        authenticatedPageRead = true
                        val user = LemidaParser.config(homepage, "userId")
                            ?: throw IOException("Could not identify the signed-in Lemida account.")
                        val key = LemidaParser.config(homepage, "sesskey")
                            ?: throw IOException("Could not discover the Moodle session key.")
                        val courses = linkedMapOf<Int, String>()
                        var offset = 0
                        var complete = false
                        for (page in 0 until 100) {
                            val payload = JSONArray().put(JSONObject().put("index", 0)
                                .put("methodname", "core_course_get_enrolled_courses_by_timeline_classification")
                                .put("args", JSONObject().put("classification", "allincludinghidden")
                                    .put("limit", 50).put("offset", offset).put("sort", "fullname")))
                            val raw = browser.post("${LemidaParser.BASE}/lib/ajax/service.php?sesskey=$key", payload.toString())
                            val data = LemidaParser.ajaxData(raw) as? JSONObject
                                ?: throw IOException("Unexpected Moodle course data. Previous assignments preserved.")
                            val next = LemidaParser.nextCourseOffset(data, offset)
                            val batch = data.getJSONArray("courses")
                            for (i in 0 until batch.length()) {
                                val c = batch.getJSONObject(i)
                                courses[c.getInt("id")] = org.jsoup.Jsoup.parse(c.getString("fullname")).text()
                            }
                            if (next == offset) { complete = true; break }
                            offset = next
                        }
                        if (!complete) throw IOException("Course pagination did not finish; previous data preserved.")
                        val sameAccount = prefs.getString("user_id", null) == user
                        val previous = if (sameAccount) cached().associateBy { it.id } else emptyMap()
                        val materials = mutableListOf<LemidaMaterial>()
                        val items = courses.flatMap { (id, name) ->
                            val payload = JSONArray().put(JSONObject().put("index", 0)
                                .put("methodname", "core_courseformat_get_state").put("args", JSONObject().put("courseid", id)))
                            val raw = browser.post("${LemidaParser.BASE}/lib/ajax/service.php?sesskey=$key", payload.toString())
                            val state = LemidaParser.ajaxData(raw) as? String
                                ?: throw IOException("Unexpected Moodle activity data. Previous assignments preserved.")
                            // Material is extra; a course whose layout can't be read still gives its work.
                            materials += runCatching { LemidaMaterial.fromState(state, id, name) }.getOrDefault(emptyList())
                            LemidaParser.stateHomework(state, id, name).map { item ->
                                item.copy(dates = previous[item.id]?.dates.orEmpty())
                            }
                        }
                        val seen = if (sameAccount) prefs.getStringSet("seen", null)?.toSet() else null
                        val pending = if (sameAccount) LemidaParser.decode(prefs.getString("pending", "[]") ?: "[]") else emptyList()
                        val alerts = LemidaParser.pendingAlerts(items, seen, pending)
                        // Commit only after every course succeeded. Never turn an error into an empty baseline.
                        check(prefs.edit().putString("homework", LemidaParser.encode(items)).putString("user_id", user)
                            .putString("materials", LemidaMaterial.encode(materials))
                            .putString("courses", LemidaCourse.encode(courses.map { (id, name) -> LemidaCourse(id, name) }))
                            .putStringSet("seen", seen.orEmpty() + items.map { it.id })
                            .putString("pending", LemidaParser.encode(alerts))
                            .putLong("last_sync", System.currentTimeMillis()).putBoolean("needs_login", false)
                            .putBoolean("login_notified", false)
                            .putString("status", "${courses.size} courses • ${items.size} assignments • automatic sync every 30 minutes")
                            .commit()) { "Could not save assignments." }
                        return user
                    }
                    try {
                        readSnapshot()
                    } catch (error: LemidaSessionExpired) {
                        if (!authenticatedPageRead || error is LemidaVerificationRequired) throw error
                        // A session can expire after the dashboard and before an AJAX response.
                        // Restart the entire snapshot once with a freshly discovered session key.
                        readSnapshot()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: LemidaSessionExpired) {
                    prefs.edit().putBoolean("needs_login", true).putString("status", e.message).commit()
                    throw e
                } catch (e: IOException) {
                    prefs.edit().putString("status", "Update failed. Previous assignments are still available. ${e.message}").commit()
                    throw e
                } catch (e: Exception) {
                    prefs.edit().putString("status", "Update failed. Previous assignments are still available. Try Refresh.").commit()
                    throw e
                } finally {
                    browser.close()
                }
            }
        } finally { syncState.value = false }
    }
    fun needsLogin() = prefs.getBoolean("needs_login", false)
    suspend fun deliverPending(account: String, deliver: (List<Homework>) -> Boolean) = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (!enabled() || needsLogin() || prefs.getString("user_id", null) != account) return@withContext
            val pending = LemidaParser.decode(prefs.getString("pending", "[]") ?: "[]")
            // Read, deliver, and acknowledge under the same lock as sync/account changes.
            if (pending.isNotEmpty() && deliver(pending)) {
                check(prefs.edit().putString("pending", "[]").commit()) { "Could not acknowledge assignment alerts." }
            }
        }
    }
    suspend fun deliverLoginReminder(deliver: () -> Boolean) = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (enabled() && needsLogin() && !prefs.getBoolean("login_notified", false) && deliver()) {
                check(prefs.edit().putBoolean("login_notified", true).commit()) { "Could not acknowledge sign-in reminder." }
            }
        }
    }

    companion object {
        private val mutex = Mutex()
        private val syncState = MutableStateFlow(false)
        private val decodedHomework = LastDecoded(LemidaParser::decode)
        private val decodedCourses = LastDecoded { raw: String -> LemidaCourse.decode(raw).sortedBy { it.name } }
        private val decodedMaterials = LastDecoded(LemidaMaterial::decode)
    }
}

/**
 * The last text decoded and what it decoded to. The saved Lemida lists run to hundreds of kilobytes,
 * and every page that shows them, and every preference saved during a sync, read them again.
 * The same text gives back the same list.
 */
internal class LastDecoded<T>(private val decode: (String) -> T) {
    @Volatile private var last: Pair<String, T>? = null

    fun of(raw: String): T {
        last?.let { (text, value) -> if (text === raw || text == raw) return value }
        return decode(raw).also { last = raw to it }
    }
}
