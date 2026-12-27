package com.feldman.scholix.lemida

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.Build
import android.os.SystemClock
import android.provider.Telephony
import android.webkit.WebView
import androidx.core.content.ContextCompat
import com.feldman.scholix.sms.ForwardedSmsWatcher

/** An owned, invisible WebView can recover a remembered account without an Activity. */
internal class LemidaBackgroundSignIn(
    private val context: Context,
    private val view: WebView,
    private val account: String,
    private val credentials: LemidaCredentials?,
    private val alive: () -> Boolean,
    private val manual: () -> Unit,
    private val reserveSms: () -> Boolean = { LemidaSignInStore(context).reserveSms() },
    private val ready: () -> Boolean = { true },
    private val appCodes: LemidaAppCodes? = null,
) : AutoCloseable {
    private val handler = Handler(Looper.getMainLooper())
    private val mfa = LemidaMfaState()
    private var closed = false
    private fun active() = !closed && alive()
    // Without a readable text (no SMS permission, or Android 17 withholding codes), never send
    // one automatically: the user would get a code nothing can fill in.
    private val receivesSms = receivesSms(context)
    // A tablet has no texts of its own; Seamless can hand over the phone's, also in the background.
    private val forwarded = ForwardedSmsWatcher(context) { acceptSms(it.body, it.sender) }.takeIf { ForwardedSmsWatcher.direct(context) }
    private val canReceive = receivesSms || forwarded != null
    private val mfaPoll = LemidaMfaPoll(mfa, { SystemClock.elapsedRealtime() }, { active() && ready() }, { view.url },
        { active() }, { script, callback -> view.evaluateJavascript(script, callback) },
        { callback -> handler.postDelayed({ callback() }, 5_000) }, {},
        requestSms = { (canReceive && reserveSms()).also { if (!it) manual() } }, appCodes = { appCodes }, appRejected = manual)
    private val credentialPoll = LemidaCredentialPoll(
        { credentials?.let { it.email to it.password } }, { active() && ready() }, { view.url },
        { script, callback -> view.evaluateJavascript(script, callback) },
        { callback -> handler.postDelayed({ callback() }, 5_000) }, manual,
        {}, { mfaPoll.poll() }, preferredAccount = { account }, requiresInteraction = manual)
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!active() || intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
            val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
            acceptSms(messages.joinToString("") { it.messageBody.orEmpty() },
                messages.firstOrNull()?.displayOriginatingAddress.orEmpty())
        }
    }
    private val poll = object : Runnable {
        override fun run() {
            if (!active()) return
            handler.postDelayed(this, 750)
            if (ready()) credentialPoll.poll()
        }
    }
    init {
        if (receivesSms) ContextCompat.registerReceiver(context, receiver, IntentFilter(Telephony.Sms.Intents.SMS_RECEIVED_ACTION),
            Manifest.permission.BROADCAST_SMS, null, ContextCompat.RECEIVER_EXPORTED)
        forwarded?.start()
        handler.postDelayed(poll, 750)
    }
    fun documentChanged() { credentialPoll.invalidate(); mfaPoll.invalidate() }
    internal fun acceptSms(body: String, sender: String): Boolean = active() && mfa.acceptCode(body, sender, SystemClock.elapsedRealtime())
    override fun close() {
        if (closed) return
        closed = true
        handler.removeCallbacksAndMessages(null)
        if (receivesSms) context.unregisterReceiver(receiver)
        forwarded?.stop()
        mfa.discardCode()
    }
    companion object {
        /**
         * Whether a Microsoft text can reach Scholix's own SMS receiver. Android 17 holds texts
         * containing a one-time code back from apps targeting it for three hours, so there only
         * the SMS User Consent sheet (visible sign-in) or a Seamless-forwarded text can fill it.
         */
        fun receivesSms(context: Context) =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED &&
                !otpWithheld(Build.VERSION.SDK_INT, context.applicationInfo.targetSdkVersion)
        internal fun otpWithheld(sdk: Int, targetSdk: Int) = sdk >= 37 && targetSdk >= 37
    }
}
