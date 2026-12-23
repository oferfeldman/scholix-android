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
    val loaded: Boolean = false, val account: String = "", val materials: List<LemidaMaterial> = emptyList(),
    /** Due times Lemida's own timeline states, by activity; null until it has been read once. */
    val timeline: Map<String, Long>? = null)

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
            materials = decodedMaterials.of(values["materials"] as? String ?: "[]"),
            timeline = (values["timeline"] as? String)?.let { decodedTimeline.of(it) })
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
                    browser.getEarly(item.url).also(::requireAccount)
                } catch (error: LemidaSessionExpired) {
                    if (error is LemidaVerificationRequired) throw error
                    // Only the dashboard follows the observed university SSO entry.
                    requireAccount(browser.getEarly("${LemidaParser.BASE}/my/"))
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

    /** Runs [block] in a signed-in Lemida browser of the saved account. Call under [mutex]. */
    private suspend fun <T> signedIn(block: suspend (LemidaTransport) -> T): T = withContext(Dispatchers.IO) {
        val browser = withContext(Dispatchers.Main) { browserFactory(appContext, prefs.getString("user_agent", null), null) }
        try {
            browser.prepare()
            val page = browser.get("${LemidaParser.BASE}/my/")
            if (!LemidaParser.authenticated(page)) throw LemidaSessionExpired()
            check(LemidaParser.config(page, "userId") == prefs.getString("user_id", null)) { "The signed-in account changed. Refresh Lemida first." }
            block(browser)
        } catch (e: LemidaSessionExpired) {
            prefs.edit().putBoolean("needs_login", true).putString("status", e.message).commit()
            throw e
        } finally { browser.close() }
    }

    private fun knownFile(material: LemidaMaterial): Boolean = material.type == "resource" && LemidaPdf.allowedUrl(material.url) &&
        (cachedMaterials().any { it.id == material.id && it.url == material.url } ||
            cachedMaterials().any { it.type == "folder" && material.id.startsWith("${it.id}/") &&
                cachedFolder(it)?.any { file -> file.id == material.id && file.url == material.url } == true })

    /** Downloads posted course material that is a PDF; anything else opens on Lemida instead. */
    suspend fun openMaterial(material: LemidaMaterial): java.io.File = mutex.withLock {
        withContext(Dispatchers.IO) {
            require(knownFile(material)) { "Refresh Lemida before opening this file." }
            val directory = java.io.File(appContext.cacheDir, "lemida-pdf").apply { mkdirs() }
            directory.listFiles()?.filter { it.name.startsWith("material-") && it.extension == "pdf" }
                ?.sortedByDescending { it.lastModified() }?.drop(4)?.forEach { it.delete() }
            val file = java.io.File.createTempFile("material-", ".pdf", directory)
            var complete = false
            try {
                signedIn { it.downloadPdf(material.url, file) }
                LemidaPdf.requireFile(file)
                complete = true
                file
            } finally { if (!complete) file.delete() }
        }
    }

    private fun folderKey(folder: LemidaMaterial) = "folder:${prefs.getString("user_id", "")}:${folder.id}"

    /** A folder's files as last read, or null before it was opened once. */
    fun cachedFolder(folder: LemidaMaterial): List<LemidaMaterial>? =
        prefs.getString(folderKey(folder), null)?.let(LemidaMaterial::decode)

    /** Reads the files a lecturer put in a Lemida folder. */
    suspend fun folder(folder: LemidaMaterial): List<LemidaMaterial> = mutex.withLock {
        require(folder.type == "folder" && cachedMaterials().any { it.id == folder.id && it.url == folder.url }) {
            "Refresh Lemida before opening this folder." }
        val files = signedIn { LemidaFolder.files(it.get(folder.url), folder) }
        withContext(Dispatchers.IO) {
            check(prefs.edit().putString(folderKey(folder), LemidaMaterial.encode(files)).commit()) { "Could not save the folder." }
        }
        files
    }

    /**
     * Downloads [files] in one Lemida session and hands each to [save]. Returns the names of those
     * that failed, so a folder with one broken file still gives the rest.
     */
    suspend fun downloadAll(files: List<LemidaMaterial>, progress: (Int) -> Unit,
                            save: suspend (LemidaMaterial, java.io.File) -> Unit): List<String> = mutex.withLock {
        val failed = mutableListOf<String>()
        val directory = java.io.File(appContext.cacheDir, "lemida-pdf").apply { mkdirs() }
        signedIn { browser ->
            files.forEachIndexed { index, material ->
                withContext(Dispatchers.Main) { progress(index) }
                require(knownFile(material)) { "Refresh Lemida before downloading." }
                val file = java.io.File.createTempFile("folder-", ".pdf", directory)
                try {
                    browser.downloadPdf(material.url, file)
                    save(material, file)
                } catch (e: CancellationException) { throw e }
                catch (e: LemidaSessionExpired) { throw e }
                catch (e: Exception) { failed += material.title }
                finally { file.delete() }
            }
        }
        failed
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
                    suspend fun readSnapshot(early: Boolean): String {
                        val homepage = if (early) browser.getEarly("${LemidaParser.BASE}/my/") else browser.get("${LemidaParser.BASE}/my/")
                        if (!LemidaParser.authenticated(homepage)) throw LemidaSessionExpired()
                        authenticatedPageRead = true
                        val user = LemidaParser.config(homepage, "userId")
                            ?: throw IOException("Could not identify the signed-in Lemida account.")
                        val key = LemidaParser.config(homepage, "sesskey")
                            ?: throw IOException("Could not discover the Moodle session key.")
                        val courses = linkedMapOf<Int, LemidaCourse>()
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
                                LemidaCourse.fromMoodle(batch.getJSONObject(i)).let { courses[it.id] = it }
                            }
                            // A page that is not full is the last one; no need to ask for an empty one after it.
                            if (next == offset || batch.length() < 50) { complete = true; break }
                            offset = next
                        }
                        if (!complete) throw IOException("Course pagination did not finish; previous data preserved.")
                        val sameAccount = prefs.getString("user_id", null) == user
                        val previous = if (sameAccount) cached().associateBy { it.id } else emptyMap()
                        val materials = mutableListOf<LemidaMaterial>()
                        fun stateCall(index: Int, course: Int) = JSONObject().put("index", index)
                            .put("methodname", "core_courseformat_get_state").put("args", JSONObject().put("courseid", course))
                        // Every course in one request. Moodle stops at the first call that fails, so then each is asked alone.
                        val together = if (courses.size < 2) null else try {
                            LemidaParser.ajaxBatch(browser.post("${LemidaParser.BASE}/lib/ajax/service.php?sesskey=$key",
                                JSONArray(courses.keys.mapIndexed(::stateCall)).toString()), courses.size)
                        } catch (e: LemidaSessionExpired) { throw e }
                        catch (e: IOException) { null }
                        val items = courses.values.withIndex().flatMap { (index, course) ->
                            val id = course.id
                            val name = course.name
                            val state = (together?.get(index) ?: LemidaParser.ajaxData(browser.post(
                                "${LemidaParser.BASE}/lib/ajax/service.php?sesskey=$key", JSONArray().put(stateCall(0, id)).toString()))) as? String
                                ?: throw IOException("Unexpected Moodle activity data. Previous assignments preserved.")
                            // Material is extra; a course whose layout can't be read still gives its work.
                            materials += runCatching { LemidaMaterial.fromState(state, id, name) }.getOrDefault(emptyList())
                            LemidaParser.stateHomework(state, id, name).map { item ->
                                item.copy(dates = previous[item.id]?.dates.orEmpty())
                            }
                        }
                        // Due times come from the timeline on Lemida's own dashboard. They are extra: a
                        // site without it still gives its courses and work.
                        val timeline = try {
                            LemidaDue.timeline(LemidaParser.ajaxData(browser.post(
                                "${LemidaParser.BASE}/lib/ajax/service.php?sesskey=$key",
                                LemidaDue.timelineRequest(System.currentTimeMillis() / 1000))))
                        } catch (e: CancellationException) { throw e }
                        catch (e: LemidaSessionExpired) { throw e }
                        catch (e: Exception) { null }
                        val seen = if (sameAccount) prefs.getStringSet("seen", null)?.toSet() else null
                        val pending = if (sameAccount) LemidaParser.decode(prefs.getString("pending", "[]") ?: "[]") else emptyList()
                        val alerts = LemidaParser.pendingAlerts(items, seen, pending)
                        // Commit only after every course succeeded. Never turn an error into an empty baseline.
                        check(prefs.edit().putString("homework", LemidaParser.encode(items)).putString("user_id", user)
                            .putString("materials", LemidaMaterial.encode(materials))
                            .putString("courses", LemidaCourse.encode(courses.values.toList()))
                            .apply {
                                // A failed read keeps the last times of the same account only.
                                if (timeline != null) putString("timeline", LemidaDue.encode(timeline))
                                else if (!sameAccount) remove("timeline")
                            }
                            .putStringSet("seen", seen.orEmpty() + items.map { it.id })
                            .putString("pending", LemidaParser.encode(alerts))
                            .putLong("last_sync", System.currentTimeMillis()).putBoolean("needs_login", false)
                            .putBoolean("login_notified", false)
                            .putString("status", "${courses.size} courses • ${items.size} assignments • automatic sync every 30 minutes")
                            .commit()) { "Could not save assignments." }
                        return user
                    }
                    try {
                        readSnapshot(early = true)
                    } catch (error: IOException) {
                        if (!authenticatedPageRead) throw error
                        // A session can expire after the dashboard and before an AJAX response.
                        // A page answered early can also still move on, for the site's own browser check.
                        // Restart the entire snapshot once, from the finished page and its session key.
                        readSnapshot(early = false)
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
        private val decodedTimeline = LastDecoded(LemidaDue::decode)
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
