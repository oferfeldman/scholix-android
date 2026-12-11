package com.feldman.scholix.drive

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import org.json.JSONObject
import java.io.File
import android.os.ParcelFileDescriptor
import java.util.concurrent.TimeUnit

/**
 * Copies Feldman Documents' notes to the user's Google Drive. Documents exposes its files read-only
 * to apps signed with the same key (NotesBackupProvider); Scholix holds the Drive connection.
 *
 * Drive layout: My Drive › "Feldman Documents backup" › "<device> · <package>" › one Drive file per
 * note file, named by its path. Only new or changed files are sent; a changed file's Drive copy is
 * updated in place, so Drive keeps the earlier content as a revision. Nothing is ever deleted from
 * Drive, including files that were deleted in Documents.
 */
object DocumentsBackupPlan {
    /** A file changed within this time may still be being written; it waits for the next run. */
    const val SETTLE_MS = 60_000L

    data class Local(val path: String, val size: Long, val modified: Long)
    data class Saved(val size: Long, val modified: Long, val id: String, val md5: String)

    fun settled(local: List<Local>, now: Long) = local.filter { now - it.modified >= SETTLE_MS }

    /** New or changed files, the current notes and studies first and recordings last. */
    fun toUpload(local: List<Local>, saved: Map<String, Saved>, now: Long): List<Local> =
        settled(local, now).filter { f ->
            val s = saved[f.path]
            s == null || s.size != f.size || s.modified != f.modified
        }.sortedWith(compareBy<Local>({ priority(it.path) }, { it.size }, { it.path }))

    fun priority(path: String) = when {
        path.endsWith("/current.note") || path.endsWith("/current.study") -> 0
        path.startsWith("notes-v1/") || path.startsWith("studies-v1/") || path.startsWith("documents-v1/") -> 1
        path.startsWith("lecture-rewind-v1/") -> 3
        else -> 2
    }
}

/** Per-Documents-app record of what is already in Drive. Lives in no_backup; never leaves the device. */
internal class DocumentsBackupManifest(private val file: File) {
    var root = ""
    var folder = ""
    val files = LinkedHashMap<String, DocumentsBackupPlan.Saved>()

    init {
        runCatching {
            val j = JSONObject(file.readText())
            root = j.optString("root"); folder = j.optString("folder")
            val f = j.getJSONObject("files")
            f.keys().forEach { k ->
                val e = f.getJSONObject(k)
                files[k] = DocumentsBackupPlan.Saved(e.getLong("s"), e.getLong("m"), e.getString("id"), e.optString("md5"))
            }
        }
    }

    fun reset() { root = ""; folder = ""; files.clear() }

    fun save() {
        file.parentFile?.mkdirs()
        val f = JSONObject()
        files.forEach { (k, v) -> f.put(k, JSONObject().put("s", v.size).put("m", v.modified).put("id", v.id).put("md5", v.md5)) }
        val temp = File(file.path + ".tmp")
        temp.writeText(JSONObject().put("root", root).put("folder", folder).put("files", f).toString())
        java.nio.file.Files.move(temp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            java.nio.file.StandardCopyOption.ATOMIC_MOVE)
    }
}

object DocumentsBackup {
    const val ACTION = "com.feldman.documents.action.NOTES_BACKUP"
    const val ROOT_FOLDER = "Feldman Documents backup"
    private const val PREFS = "documents_backup"
    private const val NIGHTLY = "documents-backup-nightly"
    const val NOW = "documents-backup-now"
    private const val MORE = "documents-backup-continue"
    val WORK_NAMES = listOf(NIGHTLY, NOW, MORE)
    internal const val NIGHTLY_RUN = "nightly"

    data class Source(val packageName: String, val authority: String)

    data class Status(
        val finishedAt: Long = 0, val ok: Boolean = false, val files: Int = 0, val uploaded: Int = 0,
        val pending: Int = 0, val error: String = "", val needsConsent: Boolean = false,
    )

    /** Every installed Documents build that offers its notes for backup (normally just one). */
    fun sources(context: Context): List<Source> =
        context.packageManager.queryIntentContentProviders(Intent(ACTION), 0)
            .mapNotNull { r -> r.providerInfo?.let { Source(it.packageName, it.authority) } }
            .distinctBy { it.packageName }

    fun enabled(context: Context) = prefs(context).getBoolean("enabled", false)

    fun setEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("enabled", on).apply()
        val work = WorkManager.getInstance(context)
        if (on) work.enqueueUniquePeriodicWork(NIGHTLY, ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<DocumentsBackupWorker>(24, TimeUnit.HOURS)
                .setConstraints(constraints(nightly = true)).setInputData(workDataOf(NIGHTLY_RUN to true))
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.MINUTES).build())
        else { work.cancelUniqueWork(NIGHTLY); work.cancelUniqueWork(MORE) }
    }

    /** Runs as soon as there is Wi-Fi (or another unmetered network). */
    fun runNow(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<DocumentsBackupWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build())
                .build())
    }

    /** Stops a running or waiting backup; the nightly schedule stays as it is. Copied files stay recorded. */
    fun stop(context: Context) {
        WorkManager.getInstance(context).apply { cancelUniqueWork(NOW); cancelUniqueWork(MORE) }
    }

    /** A run that ran out of time continues with the same conditions (a nightly one only while charging). */
    internal fun continueLater(context: Context, nightly: Boolean) {
        WorkManager.getInstance(context).enqueueUniqueWork(MORE, ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<DocumentsBackupWorker>()
                .setConstraints(constraints(nightly)).setInputData(workDataOf(NIGHTLY_RUN to nightly))
                .setInitialDelay(5, TimeUnit.SECONDS).build())
    }

    private fun constraints(nightly: Boolean) = Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED)
        .apply { if (nightly) setRequiresCharging(true).setRequiresBatteryNotLow(true) }.build()

    fun status(context: Context): Status = prefs(context).let {
        Status(it.getLong("finishedAt", 0), it.getBoolean("ok", false), it.getInt("files", 0),
            it.getInt("uploaded", 0), it.getInt("pending", 0), it.getString("error", "").orEmpty(),
            it.getBoolean("needsConsent", false))
    }

    internal fun saveStatus(context: Context, s: Status) {
        prefs(context).edit().putLong("finishedAt", s.finishedAt).putBoolean("ok", s.ok).putInt("files", s.files)
            .putInt("uploaded", s.uploaded).putInt("pending", s.pending).putString("error", s.error.take(300))
            .putBoolean("needsConsent", s.needsConsent).apply()
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

class DocumentsBackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private class OutOfTime : Exception()

    override suspend fun doWork(): Result {
        // Another run (nightly, "Back up now" or a continuation) is already copying: let it finish.
        if (!lock.tryLock()) return Result.success()
        try { return run() } finally { lock.unlock() }
    }

    private suspend fun run(): Result {
        val context = applicationContext
        val sources = DocumentsBackup.sources(context)
        if (sources.isEmpty()) {
            DocumentsBackup.saveStatus(context, DocumentsBackup.Status(System.currentTimeMillis(),
                error = "Feldman Documents with backup support is not installed."))
            return Result.success()
        }
        val account = DriveRepository.get(context).state.value.account
        if (account.isBlank()) {
            finish(sources, DocumentsBackup.Status(System.currentTimeMillis(),
                error = "Connect Google Drive in Scholix first.", needsConsent = true))
            return Result.success()
        }
        // WorkManager stops a worker after 10 minutes; stop sending at 8 and continue in a new run.
        val deadline = SystemClock.elapsedRealtime() + 8 * 60_000L
        var total = DocumentsBackup.Status(ok = true)
        var retry = false
        for (source in sources) {
            val result = try { backup(source, account, deadline) } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "Backup of ${source.packageName} failed", e)
                val consent = e is DriveNeedsConsent || e is DriveHttpError && e.status == 401
                retry = retry || !consent && DriveConnection.unavailable(e)
                DocumentsBackup.Status(System.currentTimeMillis(), ok = false,
                    error = if (consent) "Allow Google Drive backups in Scholix › Settings › Notes backup."
                        else DriveAuth.message(e), needsConsent = consent)
            }
            report(source, result)
            total = total.copy(ok = total.ok && result.ok, files = total.files + result.files,
                uploaded = total.uploaded + result.uploaded, pending = total.pending + result.pending,
                error = total.error.ifBlank { result.error }, needsConsent = total.needsConsent || result.needsConsent)
        }
        DocumentsBackup.saveStatus(context, total.copy(finishedAt = System.currentTimeMillis()))
        return when {
            retry && runAttemptCount < 3 -> Result.retry()
            total.ok && total.pending > 0 && outOfTime -> {
                DocumentsBackup.continueLater(context, inputData.getBoolean(DocumentsBackup.NIGHTLY_RUN, false))
                Result.success()
            }
            else -> Result.success()
        }
    }

    private var outOfTime = false

    private suspend fun backup(source: DocumentsBackup.Source, account: String, deadline: Long): DocumentsBackup.Status {
        val context = applicationContext
        val resolver = context.contentResolver
        val local = ArrayList<DocumentsBackupPlan.Local>()
        resolver.query(Uri.parse("content://${source.authority}/files"), null, null, null, null)?.use { c ->
            val p = c.getColumnIndexOrThrow("path"); val s = c.getColumnIndexOrThrow("size")
            val m = c.getColumnIndexOrThrow("modified")
            while (c.moveToNext()) local += DocumentsBackupPlan.Local(c.getString(p), c.getLong(s), c.getLong(m))
        } ?: throw java.io.IOException("Feldman Documents did not list its notes.")

        val manifest = DocumentsBackupManifest(File(context.noBackupFilesDir, "documents-backup/${source.packageName}.json"))
        val now = System.currentTimeMillis()
        val plan = DocumentsBackupPlan.toUpload(local, manifest.files, now)
        val api = DriveApi()
        var token = DriveAuth.token(context, account, edits = true)
        suspend fun <T> authorized(block: suspend (String) -> T): T = try { block(token) } catch (e: DriveHttpError) {
            if (e.status != 401) throw e
            DriveAuth.clear(context, token)
            token = DriveAuth.token(context, account, edits = true)
            block(token)
        }

        if (manifest.folder.isEmpty()) {
            manifest.root = authorized { api.folder(it, DocumentsBackup.ROOT_FOLDER) }
            manifest.folder = authorized { api.folder(it, "${Build.MODEL} · ${source.packageName}", manifest.root) }
            manifest.save()
        }

        var uploaded = 0
        var lastSave = SystemClock.elapsedRealtime()
        try {
            for ((index, file) in plan.withIndex()) {
                val left = deadline - SystemClock.elapsedRealtime()
                // A big recording started near the limit would be cut off and sent again from the start.
                if (left <= 0 || file.size > 20_000_000 && left < 3 * 60_000L) { outOfTime = true; throw OutOfTime() }
                setProgress(workDataOf("done" to index, "total" to plan.size))
                val existing = manifest.files[file.path]?.id
                val uri = Uri.parse("content://${source.authority}/file").buildUpon()
                    .appendQueryParameter("path", file.path).build()
                fun open(): java.io.InputStream = ParcelFileDescriptor.AutoCloseInputStream(
                    resolver.openFileDescriptor(uri, "r") ?: throw java.io.IOException("Feldman Documents did not open ${file.path}."))
                // appProperties allow only 124 UTF-8 bytes per entry; the Drive name already holds the path.
                val properties = mapOf("modified" to file.modified.toString())
                suspend fun send(id: String?) =
                    authorized { api.upload(it, id, file.path, manifest.folder, properties, file.size, ::open) }
                val result = try {
                    try { send(existing) } catch (e: DriveHttpError) {
                        // Only this file's Drive copy was deleted: upload it again as a new file.
                        if (e.status != 404 || existing == null) throw e
                        manifest.files.remove(file.path)
                        send(null)
                    }
                } catch (e: DriveHttpError) {
                    if (e.status == 400) { Log.w(TAG, "Drive refused ${file.path} (400); skipped"); continue }
                    if (e.status != 404) throw e
                    // The backup folder itself is gone: the next run starts a new folder from scratch.
                    manifest.reset(); manifest.save(); throw e
                } catch (e: java.io.IOException) {
                    if (e is DriveHttpError || DriveConnection.unavailable(e)) throw e
                    Log.i(TAG, "Skipped ${file.path} this time: ${e.message}")
                    continue
                }
                if (result.size != file.size || result.md5.isBlank() || !result.md5.equals(result.localMd5, ignoreCase = true))
                    throw java.io.IOException("Google Drive stored a different copy of ${file.path}.")
                manifest.files[file.path] = DocumentsBackupPlan.Saved(file.size, file.modified, result.id, result.md5)
                uploaded++
                if (SystemClock.elapsedRealtime() - lastSave > 15_000) { manifest.save(); lastSave = SystemClock.elapsedRealtime() }
            }
        } catch (_: OutOfTime) {
        } finally {
            manifest.save()
        }
        // Still to copy: changed files not reached in this run, plus files too recently changed to send yet.
        val pending = DocumentsBackupPlan.toUpload(local, manifest.files, Long.MAX_VALUE).size
        return DocumentsBackup.Status(System.currentTimeMillis(), ok = true, files = local.size,
            uploaded = uploaded, pending = pending)
    }

    /** Tells Documents the result, so its Settings can show when the notes were last backed up. */
    private fun report(source: DocumentsBackup.Source, s: DocumentsBackup.Status) {
        runCatching {
            applicationContext.contentResolver.call(Uri.parse("content://${source.authority}"), "report", null, Bundle().apply {
                putLong("finishedAt", s.finishedAt); putBoolean("ok", s.ok); putInt("files", s.files)
                putInt("uploaded", s.uploaded); putInt("pending", s.pending); putString("error", s.error)
                putString("destination", "Google Drive › ${DocumentsBackup.ROOT_FOLDER}")
            })
        }.onFailure { Log.w(TAG, "Could not report the backup result to ${source.packageName}", it) }
    }

    private fun finish(sources: List<DocumentsBackup.Source>, s: DocumentsBackup.Status) {
        DocumentsBackup.saveStatus(applicationContext, s)
        sources.forEach { report(it, s) }
    }

    companion object {
        private const val TAG = "ScholixNotesBackup"
        /** The nightly run, "Back up now" and a continuation must never upload the same file twice. */
        private val lock = Mutex()
    }
}
