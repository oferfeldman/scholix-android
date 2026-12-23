package com.feldman.scholix.sms

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * A verification text that arrived on the user's phone and was forwarded here by Seamless
 * ("Send codes to my devices"). Seamless puts only the code in the clipboard text and the
 * message's sender and body in the clip's description, so sign-in flows can apply the same
 * provider checks they use for an SMS received on this device. Nothing is stored.
 */
internal data class ForwardedSms(val body: String, val sender: String, val code: String, val receivedAt: Long)

internal object ForwardedSmsClip {
    private const val LABEL = "Seamless code"
    private const val EXTRA = "com.seamless.ONE_TIME_CODE"
    private const val EXTRA_SENDER = "com.seamless.ONE_TIME_CODE_SENDER"
    private const val EXTRA_MESSAGE = "com.seamless.ONE_TIME_CODE_MESSAGE"

    fun read(clip: ClipData?): ForwardedSms? {
        val description = clip?.description ?: return null
        val extras = description.extras ?: return null
        if (description.label?.toString() != LABEL || !extras.getBoolean(EXTRA, false) || clip.itemCount != 1) return null
        val code = clip.getItemAt(0).text?.toString()?.trim().orEmpty()
        val body = extras.getString(EXTRA_MESSAGE).orEmpty()
        if (code.isEmpty() || body.isEmpty()) return null
        return from(body, extras.getString(EXTRA_SENDER).orEmpty(), code,
            receivedAt(description.timestamp, System.currentTimeMillis(), SystemClock.elapsedRealtime()))
    }

    /** The clipboard stamps wall-clock time; sign-ins count in elapsedRealtime, so a code's age is converted. */
    internal fun receivedAt(stamp: Long, wallNow: Long, elapsedNow: Long): Long =
        if (stamp <= 0) elapsedNow else elapsedNow - (wallNow - stamp).coerceAtLeast(0)

    /** The forwarded code must be one the message itself contains. */
    fun from(body: String, sender: String, code: String, receivedAt: Long): ForwardedSms? =
        if (code.length in 4..10 && body.replace(Regex("[ -]"), "").contains(code)) ForwardedSms(body, sender, code, receivedAt) else null
}

/**
 * Watches for forwarded texts while a sign-in is waiting for a code. Seamless 0.6.35 and later hands
 * the code over directly, which also works behind a dialog, in split screen and in the background.
 * The clipboard is the way with an older Seamless; Android only lets the focused app read it, so
 * call [check] again when the window gets focus.
 */
internal class ForwardedSmsWatcher(context: Context, private val onSms: (ForwardedSms) -> Unit) :
    ClipboardManager.OnPrimaryClipChangedListener {
    private val app = context.applicationContext
    private val clipboard = app.getSystemService(ClipboardManager::class.java)
    @Volatile private var since = Long.MAX_VALUE
    private val delivered = DeliveredCodes()
    private var registered = false
    private var routed = false
    private val direct = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != ACTION) return
            ForwardedSmsClip.from(intent.getStringExtra("message").orEmpty(), intent.getStringExtra("sender").orEmpty(),
                intent.getStringExtra("code").orEmpty(), SystemClock.elapsedRealtime())?.let(::offer)
        }
    }

    /** Accept texts forwarded at or after [requestedAt] (SystemClock.elapsedRealtime). */
    fun start(requestedAt: Long = SystemClock.elapsedRealtime()) {
        since = requestedAt
        if (!routed) { routed = true; TailscaleRoute.of(app).acquire() }
        runCatching { clipboard?.addPrimaryClipChangedListener(this) }
        // Only an app holding Seamless's signature permission can send this.
        if (!registered) registered = runCatching {
            ContextCompat.registerReceiver(app, direct, IntentFilter(ACTION), PERMISSION, null, ContextCompat.RECEIVER_EXPORTED)
        }.isSuccess
        check()
    }

    fun stop() {
        since = Long.MAX_VALUE
        if (routed) { routed = false; TailscaleRoute.of(app).release() }
        runCatching { clipboard?.removePrimaryClipChangedListener(this) }
        if (registered) { registered = false; runCatching { app.unregisterReceiver(direct) } }
    }

    override fun onPrimaryClipChanged() = check()

    fun check() {
        ForwardedSmsClip.read(runCatching { clipboard?.primaryClip }.getOrNull())?.let(::offer)
    }

    private fun offer(sms: ForwardedSms) {
        if (delivered.accept(sms, since)) onSms(sms)
    }

    companion object {
        const val ACTION = "com.seamless.action.ONE_TIME_CODE"
        const val PERMISSION = "com.seamless.permission.DELIVER_CODES"

        /** Whether the Seamless on this device can hand a code to an app that isn't in focus. */
        fun direct(context: Context) =
            context.packageManager.checkPermission(PERMISSION, "com.seamless") == PackageManager.PERMISSION_GRANTED
    }
}

/** One text reaches a sign-in once, although it comes both directly and through the clipboard. */
internal class DeliveredCodes {
    private var last: ForwardedSms? = null

    @Synchronized fun accept(sms: ForwardedSms, since: Long): Boolean {
        if (sms.receivedAt < since) return false
        last?.let { if (it.code == sms.code && it.body == sms.body && kotlin.math.abs(sms.receivedAt - it.receivedAt) < SAME_TEXT_MILLIS) return false }
        last = sms
        return true
    }

    private companion object { const val SAME_TEXT_MILLIS = 3 * 60_000L }
}

/** Compose form: watches while [requestedAt] is set (not 0); [onSms] receives each forwarded text once. */
@Composable
internal fun ForwardedSmsEffect(requestedAt: Long, onSms: (ForwardedSms) -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val deliver by rememberUpdatedState(onSms)
    DisposableEffect(context, view, lifecycle, requestedAt) {
        if (requestedAt == 0L) return@DisposableEffect onDispose { }
        val watcher = ForwardedSmsWatcher(context) { deliver(it) }
        watcher.start(requestedAt)
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) watcher.check() }
        lifecycle.addObserver(observer)
        // A resumed window often has no focus yet, and without focus the clipboard reads as empty.
        val focus = android.view.ViewTreeObserver.OnWindowFocusChangeListener { if (it) watcher.check() }
        view.viewTreeObserver.addOnWindowFocusChangeListener(focus)
        onDispose {
            view.viewTreeObserver.removeOnWindowFocusChangeListener(focus)
            lifecycle.removeObserver(observer)
            watcher.stop()
        }
    }
}
