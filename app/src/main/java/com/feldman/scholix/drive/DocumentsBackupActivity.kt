package com.feldman.scholix.drive

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.feldman.motion.MotionScaffold
import com.feldman.motion.MotionTheme
import com.feldman.scholix.ui.components.SettingsTopBar
import com.google.android.gms.auth.api.identity.Identity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/** Opened from Scholix Settings, or from Feldman Documents › Settings › Backup. */
class DocumentsBackupActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { MotionTheme { DocumentsBackupPage(onBack = ::finish) } }
    }
}

@Composable
fun DocumentsBackupPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val drive = remember { DriveRepository.get(context) }
    val driveState by drive.state.collectAsState()
    var enabled by remember { mutableStateOf(DocumentsBackup.enabled(context)) }
    var status by remember { mutableStateOf(DocumentsBackup.status(context)) }
    var error by remember { mutableStateOf("") }
    var running by remember { mutableStateOf<String?>(null) }
    val sources = remember { DocumentsBackup.sources(context) }
    // After consent: either turn the nightly backup on, or run one now.
    var afterConsent by remember { mutableStateOf<() -> Unit>({}) }

    LaunchedEffect(Unit) {
        WorkManager.getInstance(context).getWorkInfosFlow(
            androidx.work.WorkQuery.fromUniqueWorkNames(DocumentsBackup.WORK_NAMES)
        ).collect { infos ->
            val active = infos.firstOrNull { it.state == WorkInfo.State.RUNNING }
            // The nightly job is always queued; only a waiting one-off run means "waiting for Wi-Fi".
            val queued = infos.any { it.state == WorkInfo.State.ENQUEUED && it.periodicityInfo == null }
            running = when {
                active != null -> {
                    val done = active.progress.getInt("done", -1); val total = active.progress.getInt("total", -1)
                    if (done >= 0 && total > 0) "Copying to Google Drive: $done of $total files" else "Backing up…"
                }
                queued -> "Waiting for Wi-Fi to back up"
                else -> null
            }
            status = DocumentsBackup.status(context)
        }
    }

    val authorization = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        try {
            val token = DriveAuth.complete(result.resultCode, result.data != null) {
                Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(result.data).accessToken
            }
            scope.launch {
                try {
                    if (drive.state.value.account.isBlank()) drive.connect(token)
                    afterConsent()
                } catch (e: Exception) { if (e is CancellationException) throw e; error = DriveAuth.message(e) }
            }
        } catch (e: Exception) { error = DriveAuth.message(e) }
    }

    /** Makes sure Scholix may create files in Drive, then runs [then]. */
    fun withConsent(then: () -> Unit) {
        error = ""
        afterConsent = then
        scope.launch {
            try {
                val account = drive.state.value.account.takeIf { it.isNotBlank() }
                val result = DriveAuth.authorize(context, account, edits = true)
                if (result.hasResolution()) {
                    authorization.launch(IntentSenderRequest.Builder(requireNotNull(result.pendingIntent).intentSender).build())
                } else {
                    if (account == null) drive.connect(result.accessToken ?: throw DriveNeedsConsent())
                    then()
                }
            } catch (e: Exception) { if (e is CancellationException) throw e; error = DriveAuth.message(e) }
        }
    }

    MotionScaffold(topBar = { SettingsTopBar("Notes backup", onBack) }) {
        Title("Google Drive")
        Section {
            SwitchItem(
                title = "Back up every night",
                description = "While the tablet is charging on Wi-Fi",
                checked = enabled,
                enabled = sources.isNotEmpty(),
                onCheckedChange = { on ->
                    if (!on) { DocumentsBackup.setEnabled(context, false); enabled = false }
                    else withConsent {
                        DocumentsBackup.setEnabled(context, true); enabled = true
                        if (status.finishedAt == 0L) DocumentsBackup.runNow(context)
                    }
                },
            )
        }
        Item {
            Row {
                Button(onClick = { withConsent { DocumentsBackup.runNow(context) } },
                    enabled = sources.isNotEmpty() && running == null) { Text("Back up now") }
                Spacer(Modifier.width(12.dp))
                if (running != null) OutlinedButton(onClick = { DocumentsBackup.stop(context) }) { Text("Stop") }
            }
        }
        Item {
            Text(when {
                sources.isEmpty() -> "Feldman Documents with backup support isn't installed on this device."
                running != null -> running!!
                else -> describe(status)
            })
        }
        if (error.isNotBlank()) Item { Text(error) }
        Item { Spacer(Modifier.height(8.dp)) }
        Item {
            Text(buildString {
                append("Copies your notes, studies, lecture recordings, handwriting profiles and assistant chats from ")
                append("Feldman Documents to Google Drive › ${DocumentsBackup.ROOT_FOLDER}")
                if (driveState.account.isNotBlank()) append(" (${driveState.account})")
                append(". Only new or changed files are copied. Google Drive keeps the earlier content of a changed file ")
                append("for 30 days. Nothing is ever deleted from Drive, even when you delete a note. ")
                append("Sign-ins, keys and browser data are not copied.")
            })
        }
    }
}

private fun describe(s: DocumentsBackup.Status): String {
    if (s.finishedAt == 0L) return "Not backed up yet."
    val time = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(s.finishedAt))
    return when {
        !s.ok -> "Last backup failed ($time): ${s.error.ifBlank { "unknown error" }}"
        s.pending > 0 -> "Last run $time: ${s.uploaded} files copied, ${s.pending} still to copy."
        else -> "Backed up $time · ${s.files} files in Google Drive."
    }
}
