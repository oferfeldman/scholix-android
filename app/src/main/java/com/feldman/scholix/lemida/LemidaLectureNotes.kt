package com.feldman.scholix.lemida

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Sends a lecturer's file to Feldman Documents to write on during the lecture. Documents keeps
 * one note per file, so sending the same file again reopens the student's own notes on it.
 */
object LemidaLectureNotes {
    const val ACTION = "com.feldman.documents.action.LECTURE_NOTES"
    const val EXTRA = "com.feldman.documents.LECTURE_NOTES"
    const val CONTENT_EXTRA = "com.feldman.documents.LECTURE_CONTENT"

    /** The same file in the same account, whatever its title becomes. */
    fun key(account: String, material: LemidaMaterial): String = MessageDigest.getInstance("SHA-256")
        .digest("lemida|$account|${material.id}".toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    fun request(account: String, material: LemidaMaterial): String = JSONObject().put("version", 1)
        .put("key", key(account, material)).put("title", material.title.take(500))
        .put("course", material.course.take(500)).put("section", material.section.take(500)).toString()

    /** The note Documents answered with, or null for anything else. */
    fun noteId(receipt: String?): String? = runCatching {
        JSONObject(requireNotNull(receipt)).takeIf { it.getInt("version") == 1 }?.getString("noteId")
            ?.takeIf { it.matches(Regex("[A-Za-z0-9-]{1,80}")) }
    }.getOrNull()

    internal fun written(context: Context, key: String) =
        context.getSharedPreferences("lemida-lecture-notes", Context.MODE_PRIVATE).contains(key)

    internal fun remember(context: Context, key: String, noteId: String) {
        context.getSharedPreferences("lemida-lecture-notes", Context.MODE_PRIVATE).edit().putString(key, noteId).apply()
    }
}

/** "Write on it" for a downloaded course file, or null when no installed Documents can take it. */
class LectureNotesAction(val label: String, val run: () -> Unit)

@Composable
internal fun rememberLectureNotesAction(file: File, material: LemidaMaterial?, account: String,
                                        onError: (String) -> Unit): LectureNotesAction? {
    val context = LocalContext.current
    material ?: return null
    val key = remember(account, material.id) { LemidaLectureNotes.key(account, material) }
    var written by remember(key) { mutableStateOf(LemidaLectureNotes.written(context, key)) }
    val documents = remember {
        context.packageManager.queryIntentActivities(Intent(LemidaLectureNotes.ACTION), PackageManager.MATCH_DEFAULT_ONLY)
            .filter { it.activityInfo.exported }
            // The user's own Documents first when both builds are installed.
            .sortedByDescending { it.activityInfo.packageName.endsWith(".haptics") }
            .firstOrNull()?.activityInfo
    } ?: return null
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) LemidaLectureNotes.noteId(result.data?.getStringExtra(LemidaLectureNotes.EXTRA))?.let {
            LemidaLectureNotes.remember(context, key, it)
            written = true
        }
    }
    return LectureNotesAction(if (written) "My notes" else "Write on it") {
        runCatching {
            // A copy of its own, so closing this reader (which deletes its file) can't pull the
            // page from under Documents while it is still reading.
            val directory = File(context.cacheDir, "lecture-notes").apply { mkdirs() }
            directory.listFiles()?.sortedByDescending { it.lastModified() }?.drop(2)?.forEach { it.delete() }
            val copy = File(directory, "${key.take(16)}-${System.currentTimeMillis()}.pdf")
            file.copyTo(copy)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", copy)
            launcher.launch(Intent(LemidaLectureNotes.ACTION).setClassName(documents.packageName, documents.name)
                .putExtra(LemidaLectureNotes.EXTRA, LemidaLectureNotes.request(account, material))
                .putExtra(LemidaLectureNotes.CONTENT_EXTRA, uri.toString())
                .apply {
                    clipData = android.content.ClipData.newRawUri(material.title, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                })
        }.onFailure { onError("Update Feldman Documents to write on course files.") }
    }
}
