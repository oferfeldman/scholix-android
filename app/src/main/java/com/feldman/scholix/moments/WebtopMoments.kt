package com.feldman.scholix.moments

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.feldman.scholix.api.Platform
import com.feldman.scholix.api.PlatformStorage
import com.feldman.scholix.api.platforms.DemoPlatform
import com.feldman.scholix.api.platforms.MailboxFolder
import com.feldman.scholix.api.platforms.WebtopPlatform
import com.feldman.scholix.ui.components.MessageHtml
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Year
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/**
 * Webtop updates as Feldman Launcher cards. The launcher tells Scholix when the Webtop app posts a
 * notification (LauncherRefreshReceiver); Scholix then looks at the account, diffs it with what it
 * saw last time (MomentDiff) and publishes a card for each change (LauncherCards). See
 * docs/launcher-cards.md.
 */
object WebtopMoments {
    const val WEBTOP_PACKAGE = "com.smartschool.webtop"
    private const val TAG = "WebtopMoments"
    private const val PREFS = "launcher_moments"
    private const val WORK = "webtop-moments"
    private const val WORK_AGAIN = "webtop-moments-again"
    private const val WORK_REPUBLISH = "webtop-moments-republish"
    private const val MIN_GAP_MS = 15_000L
    /** Webtop can notify before its API has the change: look again this many times, this far apart. */
    private const val FOLLOW_UPS = 2
    private const val FOLLOW_UP_MINUTES = 3L
    private const val MAX_CARDS = 5
    private val lock = Mutex()

    fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** A notification hint: look soon, at most once a minute, folding a burst into one look. */
    fun requestCheck(context: Context, reason: String) {
        val prefs = prefs(context)
        val now = System.currentTimeMillis()
        prefs.edit().putLong("requested_at", now).apply()
        val delay = (prefs.getLong("checked_at", 0) + MIN_GAP_MS - now).coerceIn(0, MIN_GAP_MS)
        enqueueCheck(context, WORK, reason, attempt = 0, delayMs = delay, policy = ExistingWorkPolicy.KEEP)
    }

    fun requestRepublish(context: Context) {
        val request = OneTimeWorkRequestBuilder<WebtopMomentsWorker>().setInputData(workDataOf("mode" to "republish"))
            .apply { if (Build.VERSION.SDK_INT >= 31) setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST) }.build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK_REPUBLISH, ExistingWorkPolicy.REPLACE, request)
    }

    private fun enqueueCheck(context: Context, name: String, reason: String, attempt: Int, delayMs: Long, policy: ExistingWorkPolicy) {
        val builder = OneTimeWorkRequestBuilder<WebtopMomentsWorker>()
            .setInputData(workDataOf("mode" to "check", "reason" to reason, "attempt" to attempt))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        // Expedited work cannot wait, and before Android 12 it would need a notification of its own.
        if (delayMs > 0) builder.setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
        else if (Build.VERSION.SDK_INT >= 31) builder.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        WorkManager.getInstance(context).enqueueUniqueWork(name, policy, builder.build())
    }

    /** Called by the worker once a look is done. */
    internal fun afterCheck(context: Context, reason: String, attempt: Int, startedAt: Long, foundChanges: Boolean) {
        if (prefs(context).getLong("requested_at", 0) > startedAt) {
            // Another notification arrived while this look was running: it may be about something newer.
            enqueueCheck(context, WORK_AGAIN, "notification", 0, MIN_GAP_MS, ExistingWorkPolicy.REPLACE)
        } else if (reason == "notification" && !foundChanges && attempt < FOLLOW_UPS) {
            enqueueCheck(context, WORK_AGAIN, reason, attempt + 1, TimeUnit.MINUTES.toMillis(FOLLOW_UP_MINUTES), ExistingWorkPolicy.REPLACE)
        }
    }

    /** Look at every Webtop account, save what was seen, and publish a card per change. Returns the publish results. */
    suspend fun check(context: Context, onlyProvider: String? = null): List<Pair<CardSpec, String?>> = lock.withLock {
        withContext<List<Pair<CardSpec, String?>>>(Dispatchers.IO) {
            val prefs = prefs(context)
            prefs.edit().putLong("checked_at", System.currentTimeMillis()).apply()
            val zone = ZoneId.systemDefault()
            val today = LocalDate.now(zone)
            val now = System.currentTimeMillis()
            val cards = mutableListOf<CardSpec>()
            val existing = cards(context)
            val initialNotes = WebtopListener.notes()
            val answered = mutableMapOf<WebtopNote, MutableSet<String>>()
            val seenMoments = mutableListOf<Pair<Moment, List<String>>>()
            for (source in sources(context).filter { onlyProvider == null || it.providerId == onlyProvider }) {
                try {
                    val fetched = source.fetch(scheduleDates(today))
                    val key = "snapshot:${source.providerId}"
                    val update = MomentDiff.update(Snapshot.fromJson(prefs.getString(key, null)?.let(::JSONObject)), fetched, today.toString(), initialNotes)
                    prefs.edit().putString(key, update.snapshot.toJson().toString()).apply()
                    WebtopListener.clear(update.read)
                    update.moments.forEach { moment ->
                        val built = MomentCards.build(source.providerId, listOf(moment), now, zone, today)
                            .map { MomentCards.once(it, cards + existing) }
                            .distinctBy { it.id }
                        cards += built.filter { new -> cards.none { it.id == new.id } }
                        seenMoments += moment to built.map { it.id }
                    }
                    Log.i(TAG, "${source.providerId}: ${update.moments.size} changes, ${update.read.size} already read")
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (e: Exception) {
                    Log.w(TAG, "Could not look at ${source.providerId}", e)
                } finally {
                    source.done()
                }
            }
            // Re-read active Webtop notifications so one that arrived during the fetch is cleared immediately too.
            val allNotes = (initialNotes + WebtopListener.notes()).distinctBy { it.key }
            seenMoments.forEach { (moment, ids) ->
                allNotes.filter { it.isAnsweredBy(moment) }.forEach { note -> answered.getOrPut(note) { mutableSetOf() } += ids }
            }
            // If Webtop's FCM arrived after Scholix already published a card for that event (e.g. schedule or attendance),
            // verify the saved card with the launcher and clear the duplicate Webtop notification.
            val toVerify = mutableListOf<CardSpec>()
            allNotes.filter { it !in answered }.forEach { note ->
                existing.filter { note.isAbout(it) }.forEach { saved ->
                    if (cards.none { it.id == saved.id } && toVerify.none { it.id == saved.id }) toVerify += saved
                    answered.getOrPut(note) { mutableSetOf() } += saved.id
                }
            }
            if (cards.isNotEmpty()) saveCards(context, cards)
            val publishList = cards + toVerify
            if (publishList.isEmpty()) return@withContext emptyList()
            publishList.map { it to LauncherCards.publish(context, it) }.also { results ->
                results.filter { it.second == "dismissed" }.forEach { dropCard(context, it.first.id) }
                // The card says it all now. A notification without one stays where it is.
                val taken = results.filter { it.second == "ok" || it.second == "dismissed" }.map { it.first.id }.toSet()
                WebtopListener.clear(answered.filterValues { it.isNotEmpty() && taken.containsAll(it) }.keys)
            }
        }
    }

    private fun WebtopNote.isAnsweredBy(moment: Moment): Boolean = when (moment) {
        is Moment.Grades -> moment.changes.take(8).any { isAbout(it.row) }
        is Moment.Messages -> moment.messages.take(8).any { isAbout(it) }
        is Moment.ScheduleDay -> isAboutSchedule(moment.date)
        is Moment.Attendance -> moment.events.any { isAbout(it) } || isAboutAttendance()
        is Moment.Homework -> moment.items.take(8).any { isAbout(it) } || isAboutHomework()
    }

    /** Clears a newly posted Webtop notification immediately if an already-saved card answers it. Returns true if cleared. */
    fun clearIfCovered(context: Context, note: WebtopNote): Boolean {
        val matching = cards(context).filter { note.isAbout(it) }
        if (matching.isEmpty()) return false
        val results = matching.map { it to LauncherCards.publish(context, it) }
        results.filter { it.second == "dismissed" }.forEach { dropCard(context, it.first.id) }
        val covered = results.all { it.second == "ok" || it.second == "dismissed" }
        if (covered) WebtopListener.clear(listOf(note))
        return covered
    }

    /** Every account has been looked at once, messages included. */
    fun hasBaseline(context: Context): Boolean = prefs(context).all.filterKeys { it.startsWith("snapshot:") }.values
        .let { all -> all.isNotEmpty() && all.all { "\"messages\"" in it.toString() } }

    /** The launcher keeps cards in memory only: give it the current ones again. */
    fun republish(context: Context): List<Pair<CardSpec, String?>> {
        val results = cards(context).map { it to LauncherCards.publish(context, it) }
        results.filter { it.second == "dismissed" }.forEach { dropCard(context, it.first.id) }
        return results
    }

    fun cards(context: Context): List<CardSpec> {
        val array = runCatching { JSONArray(prefs(context).getString("cards", "[]")) }.getOrDefault(JSONArray())
        val now = System.currentTimeMillis()
        return (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(CardSpec::fromJson) }.filter { it.expiresAt > now }
    }

    @Synchronized private fun saveCards(context: Context, new: List<CardSpec>) {
        val deduped = new.distinctBy { it.id }
        val ids = deduped.map { it.id }.toSet()
        val kept = (cards(context).distinctBy { it.id }.filterNot { it.id in ids } + deduped).takeLast(MAX_CARDS)
        prefs(context).edit().putString("cards", JSONArray(kept.map { it.toJson() }).toString()).apply()
    }

    @Synchronized fun dropCard(context: Context, id: String) {
        prefs(context).edit().putString("cards", JSONArray(cards(context).filterNot { it.id == id }.map { it.toJson() }).toString()).apply()
    }

    /** Forget what was seen and the cards (debug resets, a removed account). */
    fun forget(context: Context, providerId: String) {
        prefs(context).edit().remove("snapshot:$providerId").apply()
        val keep = cards(context).filterNot { it.providerId == providerId }
        prefs(context).edit().putString("cards", JSONArray(keep.map { it.toJson() }).toString()).apply()
    }

    /** Today, and tomorrow while it is in the same Webtop week (Webtop serves one week, Sunday to Saturday). */
    internal fun scheduleDates(today: LocalDate): List<LocalDate> =
        listOf(today, today.plusDays(1)).filter { it.dayOfWeek != DayOfWeek.SATURDAY && (it == today || today.dayOfWeek != DayOfWeek.SATURDAY) }

    internal fun dayIndex(date: LocalDate) = date.dayOfWeek.value % 7

    private fun sources(context: Context): List<MomentSource> {
        val debuggable = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        return PlatformStorage.loadPlatforms(context).mapNotNull { platform ->
            when {
                platform is WebtopPlatform -> WebtopSource(context, platform)
                // Invented data only, and only in debug builds: lets the launcher test every card.
                platform is DemoPlatform && debuggable -> DemoSource(context, platform)
                else -> null
            }
        }
    }
}

internal interface MomentSource {
    val providerId: String
    fun fetch(dates: List<LocalDate>): Fetched
    fun done() {}
}

private inline fun <T> attempt(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (cancel: CancellationException) {
    throw cancel
} catch (e: Exception) {
    Result.failure(e)
}

private class WebtopSource(private val context: Context, private val platform: WebtopPlatform) : MomentSource {
    private val cookies = platform.cookies
    override val providerId: String get() = platform.id

    override fun fetch(dates: List<LocalDate>): Fetched {
        val semester = WebtopPlatform.getCurrentSemester()
        val year = Year.now().value + if (semester == "a") 1 else 0
        return Fetched(
            grades = attempt { MomentParse.grades(platform.getGrades("all", null, null)) },
            days = dates.associate { it.toString() to attempt { MomentParse.lessons(platform.getSchedule(WebtopMoments.dayIndex(it))) } },
            attendance = attempt { MomentParse.attendance(platform.getAttendanceEvents(year, semester)) },
            messages = attempt {
                MomentParse.messages(platform.mailbox.messages(MailboxFolder.INBOX, 1)).map {
                    it.copy(sender = MessageHtml.plainText(it.sender).trim(), subject = MessageHtml.plainText(it.subject).trim())
                }
            },
            homework = attempt { MomentParse.homework(platform.getHomeworkByDue()) },
        )
    }

    override fun done() = PlatformStorage.saveWebtopSession(context, platform, cookies)
}

/**
 * The demo account with the debug test's changes applied (DebugMomentsReceiver sets them). Only
 * debug builds read it.
 */
internal class DemoSource(private val context: Context, private val platform: Platform) : MomentSource {
    override val providerId: String get() = platform.id

    override fun fetch(dates: List<LocalDate>): Fetched {
        val changes = WebtopMoments.prefs(context).getStringSet("demo_changes", emptySet()).orEmpty()
        val grades = attempt {
            val array = platform.getGrades("all", null, null)
            if ("grades" in changes) {
                for (i in 0 until array.length()) {
                    val g = array.getJSONObject(i)
                    if (g.optString("name") == "מבחן בעברית") g.put("grade", 97)
                }
                array.put(JSONObject().put("subject", "פיזיקה").put("name", "מבחן בקינמטיקה").put("date", "30/12/2026").put("grade", 92))
            }
            MomentParse.grades(array)
        }
        val days = dates.associate { date ->
            date.toString() to attempt {
                val index = WebtopMoments.dayIndex(date)
                val day = JSONObject(platform.getSchedule(index.coerceAtMost(5)).toString())
                if ("schedule" in changes && date == dates.last()) {
                    day.optJSONObject("2")?.put("colorClass", "cancel-cell")?.put("changes", "ביטול שיעור")
                    day.optJSONObject("3")?.put("subject", "מתמטיקה")?.put("teacher", "רון נתניהו")?.put("changes", "מילוי מקום")
                }
                MomentParse.lessons(day)
            }
        }
        val attendance = attempt {
            val result = JSONObject(platform.getAttendanceEvents("b").toString())
            if ("attendance" in changes) {
                val events = result.getJSONObject("events")
                val late = events.optJSONArray("איחור") ?: JSONArray().also { events.put("איחור", it) }
                late.put(JSONObject().put("type", "איחור").put("date", LocalDate.now().toString()).put("subject", "מתמטיקה")
                    .put("teacher", "רון נתניהו").put("remark", "10 דקות"))
            }
            MomentParse.attendance(result)
        }
        val messages = attempt {
            val array = platform.getMessages(1)
            val rows = (0 until array.length()).map { array.getJSONObject(it) }.map { JSONObject(it.toString()).put("student_F_name", it.optString("from")).put("sendingDate", it.optString("date")) }
            val new = JSONObject().put("messageId", "DEMO-NEW").put("subject", "השיעור מחר").put("student_F_name", "רון").put("student_L_name", "נתניהו")
                .put("sendingDate", LocalDate.now().toString() + "T19:40:00").put("hasRead", 0)
            MomentParse.messages(if ("messages" in changes) listOf(new) + rows else rows)
        }
        return Fetched(grades, days, attendance, messages)
    }
}

class WebtopMomentsWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!LauncherCards.available(applicationContext)) return Result.success()
        if (inputData.getString("mode") == "republish") {
            withContext(Dispatchers.IO) { WebtopMoments.republish(applicationContext) }
            return Result.success()
        }
        val reason = inputData.getString("reason").orEmpty()
        val attempt = inputData.getInt("attempt", 0)
        val startedAt = System.currentTimeMillis()
        val results = WebtopMoments.check(applicationContext)
        delay(1_000)
        // One notification can be answered while another still waits for Webtop to catch up.
        WebtopMoments.afterCheck(applicationContext, reason, attempt, startedAt,
            foundChanges = results.isNotEmpty() && WebtopListener.notes().isEmpty())
        return Result.success()
    }
}
