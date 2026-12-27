package com.feldman.scholix.lemida

import com.feldman.scholix.sms.ForwardedSmsWatcher
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Telephony
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.widget.LinearLayout
import android.widget.Button
import android.widget.TextView
import android.widget.EditText
import android.app.AlertDialog
import android.text.InputType
import android.view.View
import androidx.core.content.ContextCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject
import org.json.JSONTokener
import kotlinx.coroutines.*
import com.google.android.gms.auth.api.phone.SmsRetriever
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status

/** Visible Microsoft login, including SMS, Authenticator, and CAPTCHA. */
class LemidaLoginActivity : ComponentActivity() {
    private lateinit var browser: WebView
    private val signInProbe = LemidaLoginProbe()
    private var syncing = false
    private val reconnectPaths = mutableSetOf<String>()
    private val loginScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val handler = Handler(Looper.getMainLooper())
    private val mfa = LemidaMfaState()
    private val smsConsent = LemidaSmsConsentState()
    private var credentials: LemidaCredentials? = null
    private var appCodes: LemidaAppCodes? = null
    private var preferredEmail: String? = null
    private var credentialsLoading = true
    private var detailsRequested = false
    private var detailsDialog: AlertDialog? = null
    /** A password the user typed on Microsoft's page this time, kept in memory only. */
    private var typedSignIn: LemidaCredentials? = null
    private val credentialPolling = LemidaCredentialPoll(
        credentials = { credentials?.let { it.email to it.password } },
        alive = { !isFinishing && !isDestroyed && !syncing && !credentialsLoading && detailsDialog == null && retry.visibility != View.VISIBLE },
        url = { browser.url },
        evaluate = { script, callback -> browser.evaluateJavascript(script) { callback(it) } },
        scheduleTimeout = { callback -> handler.postDelayed({ callback() }, 5_000) },
        missing = { if (!detailsRequested) { detailsRequested = true; editSignInDetails() } },
        status = { status.text = it },
        continueMfa = {
            if (appCodes != null || directSmsGranted() || smsConsent.ready(SystemClock.elapsedRealtime())) mfaPolling.poll()
        },
        preferredAccount = { preferredEmail ?: credentials?.email },
        rememberAccount = { email ->
            preferredEmail = email
            loginScope.launch(Dispatchers.IO) { LemidaSignInStore(this@LemidaLoginActivity).remember(email) }
        },
    )
    private val mfaPolling = LemidaMfaPoll(mfa,
        now = { SystemClock.elapsedRealtime() },
        alive = { !isFinishing && !isDestroyed && !syncing && retry.visibility != android.view.View.VISIBLE },
        url = { browser.url }, prepareReception = { prepareSmsReception() },
        evaluate = { script, callback -> browser.evaluateJavascript(script) { callback(it) } },
        scheduleTimeout = { callback -> handler.postDelayed({ callback() }, 5_000) },
        status = { status.text = it },
        requestSms = { LemidaSignInStore(this).reserveSms(interactive = true) },
        appCodes = { appCodes },
    )
    private lateinit var status: TextView
    private lateinit var retry: Button
    private var receiverRegistered = false
    private var consentRegistered = false
    private var consentLaunched = false
    private fun currentChallenge() = mfa.active(SystemClock.elapsedRealtime())
    // A Microsoft text forwarded from the user's phone by Seamless passes the same checks as an SMS here.
    private val forwardedSms by lazy {
        ForwardedSmsWatcher(this) { sms ->
            mfa.acceptForwarded(sms.body, sms.sender, SystemClock.elapsedRealtime())
        }
    }
    private fun showPageFailure(message: String) {
        if (isFinishing || isDestroyed || syncing) return
        signInProbe.invalidate()
        mfaPolling.invalidate()
        credentialPolling.invalidate()
        status.text = message
        retry.visibility = android.view.View.VISIBLE
    }
    // On Android 17 a granted RECEIVE_SMS no longer delivers code texts, so consent is used instead.
    private fun directSmsGranted() = LemidaBackgroundSignIn.receivesSms(this)
    private fun startSmsConsent() {
        val request = smsConsent.start(SystemClock.elapsedRealtime())
        runCatching {
            SmsRetriever.getClient(this).startSmsUserConsent(null).addOnCompleteListener { result ->
                if (!isFinishing && !isDestroyed)
                    smsConsent.complete(request, result.isSuccessful, SystemClock.elapsedRealtime())
            }
        }.onFailure { smsConsent.complete(request, false, SystemClock.elapsedRealtime()) }
    }
    private fun prepareSmsReception(): Boolean {
        if (directSmsGranted()) return true
        val now = SystemClock.elapsedRealtime()
        if (!smsConsent.ready(now)) return false
        if (smsConsent.prepareChallenge(now)) {
            startSmsConsent()
            return false // Reinspect the picker after listener startup; never click a stale choice.
        }
        return true
    }
    private val consentLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val accepted = currentChallenge() && result.resultCode == RESULT_OK &&
            mfa.acceptCode(result.data?.getStringExtra(SmsRetriever.EXTRA_SMS_MESSAGE).orEmpty(), "", SystemClock.elapsedRealtime())
        consentLaunched = false
        // A shared text that was not the Microsoft code (or a dismissed sheet) keeps listening
        // for the real one while the challenge lasts; Google's listener ends after one message.
        if (!accepted && currentChallenge() && !mfa.hasPending && !isFinishing && !isDestroyed) startSmsConsent()
        if (!mfa.hasPending && !mfa.submitted && !syncing && !isFinishing)
            status.text = "Enter the Microsoft verification code in the browser to continue."
    }
    private val consentReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != SmsRetriever.SMS_RETRIEVED_ACTION || !currentChallenge() || consentLaunched || mfa.hasPending || mfa.submitted) return
            val result = intent.extras?.get(SmsRetriever.EXTRA_STATUS) as? Status ?: return
            if (result.statusCode == CommonStatusCodes.SUCCESS) {
                val consent = intent.extras?.getParcelable<Intent>(SmsRetriever.EXTRA_CONSENT_INTENT) ?: return
                consentLaunched = true
                runCatching { consentLauncher.launch(consent) }.onFailure {
                    status.text = "Enter the Microsoft verification code in the browser to continue."
                }
            }
        }
    }
    private val smsReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION ||
                !currentChallenge()) return
            val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
            mfa.acceptCode(messages.joinToString("") { it.messageBody.orEmpty() },
                messages.firstOrNull()?.displayOriginatingAddress.orEmpty(), SystemClock.elapsedRealtime())
        }
    }
    private val poll = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            // Schedule independently: navigation can lose the current JavaScript callback.
            handler.postDelayed(this, 750)
            if (retry.visibility == android.view.View.VISIBLE || syncing) return
            credentialPolling.poll()
        }
    }

    private fun watchTypedPassword() {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        val origins = setOf(MICROSOFT)
        runCatching {
            WebViewCompat.addWebMessageListener(browser, "ScholixSignIn", origins) { _, message, origin, isMainFrame, _ ->
                if (!isMainFrame || origin.toString().trimEnd('/') != MICROSOFT) return@addWebMessageListener
                val json = runCatching { JSONObject(message.data.orEmpty()) }.getOrNull() ?: return@addWebMessageListener
                typedSignIn = runCatching { LemidaCredentials(json.optString("email").trim(), json.optString("password")) }.getOrNull()
            }
            WebViewCompat.addDocumentStartJavaScript(browser, LemidaCredentialScript.captureTyped(), origins)
        }
    }

    /** After a successful sign-in with a newly typed password, ask once before keeping it. */
    private fun offerToRemember(then: () -> Unit) {
        val typed = typedSignIn ?: return then()
        typedSignIn = null
        val saved = credentials
        if (saved != null && saved.email.equals(typed.email, true) && saved.password == typed.password) return then()
        val dialog = AlertDialog.Builder(this).setTitle("Remember your password?")
            .setMessage("When Microsoft asks for the password of ${typed.email} again, Scholix can enter it for you. It stays encrypted on this device and is never backed up.")
            .setCancelable(false)
            .setNegativeButton("Not now") { _, _ -> then() }
            .setPositiveButton("Remember") { _, _ ->
                loginScope.launch {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            LemidaCredentialStore(this@LemidaLoginActivity).save(typed)
                            LemidaSignInStore(this@LemidaLoginActivity).remember(typed.email)
                        }
                    }
                    then()
                }
            }.create()
        dialog.show()
        dialog.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
    }

    private fun editSignInDetails() {
        if (detailsDialog != null || isFinishing || isDestroyed) return
        credentialPolling.invalidate()
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 12, 24, 12)
        }
        form.addView(TextView(this).apply {
            text = "Your email identifies the remembered Microsoft account to tap automatically. A password is optional, for when Microsoft asks for it again. Details stay encrypted on this phone."
        })
        val email = EditText(this).apply {
            hint = "University Microsoft email"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            setAutofillHints(View.AUTOFILL_HINT_USERNAME, View.AUTOFILL_HINT_EMAIL_ADDRESS)
            setText(preferredEmail ?: credentials?.email.orEmpty())
            isSingleLine = true
        }
        val password = EditText(this).apply {
            hint = "University password (optional)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setAutofillHints(View.AUTOFILL_HINT_PASSWORD)
            isSingleLine = true
        }
        form.addView(email)
        form.addView(password)
        val dialog = AlertDialog.Builder(this).setTitle("Automatic Lemida sign-in")
            .setView(form).setNegativeButton("Cancel", null).setPositiveButton("Save and sign in", null)
            .setNeutralButton("Verification codes", null).create()
        var savedDetails = false
        detailsDialog = dialog
        dialog.setOnDismissListener {
            password.text?.clear(); detailsDialog = null
            if (browser.url.isNullOrBlank() && !savedDetails) finish()
        }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                editCodeKey { email.text.toString().trim().ifEmpty { null } }
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val selectedEmail = email.text.toString().trim()
                if (!Regex("[^\\s@]+@[^\\s@]+\\.[^\\s@]+").matches(selectedEmail)) {
                    email.error = "Enter your full university Microsoft email"
                    return@setOnClickListener
                }
                val entered = password.text.toString().takeIf { it.isNotEmpty() }?.let { LemidaCredentials(selectedEmail, it) }
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
                loginScope.launch {
                    val saved = withContext(Dispatchers.IO) {
                        runCatching {
                            LemidaSignInStore(this@LemidaLoginActivity).apply { remember(selectedEmail); setEnabled(true) }
                            if (entered != null) LemidaCredentialStore(this@LemidaLoginActivity).save(entered)
                        }.isSuccess
                    }
                    if (saved) {
                        savedDetails = true
                        preferredEmail = selectedEmail
                        credentials = entered ?: credentials?.takeIf { it.email.equals(selectedEmail, true) }
                        credentialPolling.detailsChanged()
                        status.text = "Sign-in details saved on this phone. Continuing automatically…"
                        if (browser.url.isNullOrBlank()) browser.loadUrl("${LemidaParser.BASE}/my/")
                        dialog.dismiss()
                    } else {
                        status.text = "Sign-in details could not be saved. Try again or continue in the browser."
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                    }
                }
            }
        }
        dialog.show()
        dialog.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        email.requestFocus()
    }
    /** Makes Scholix one of the account's authenticator apps. The key stays encrypted on this device. */
    private fun editCodeKey(account: () -> String?) {
        val store = LemidaCodeKeyStore(this)
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 12, 24, 12) }
        val input = EditText(this).apply {
            hint = "Secret key"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            isSingleLine = true
        }
        val shown = TextView(this).apply { textSize = 28f; setPadding(0, 20, 0, 20) }
        form.addView(TextView(this).apply {
            text = "Scholix can make Microsoft's sign-in codes itself, without a text or your phone.\n\n" +
                "1. On mysignins.microsoft.com/security-info choose Add sign-in method, Microsoft Authenticator, then \"Set up a different authentication app\".\n" +
                "2. Choose \"Can't scan image?\" and paste the secret key here.\n" +
                "3. Tap Save, then type the code shown below on Microsoft's page.\n\n" +
                "Anyone who can open Scholix on this device could then sign in as you. You can delete it on the same Microsoft page."
        })
        form.addView(input)
        form.addView(shown)
        val dialog = AlertDialog.Builder(this).setTitle("Verification codes")
            .setView(android.widget.ScrollView(this).apply { addView(form) })
            .setNegativeButton("Close", null).setNeutralButton("Remove", null).setPositiveButton("Save", null).create()
        var saved: LemidaCodeKey? = null
        val tick = object : Runnable {
            override fun run() {
                if (!dialog.isShowing) return
                handler.postDelayed(this, 500)
                val typed = input.text.toString()
                val key = if (typed.isBlank()) saved else LemidaCodeKey.parse(typed)
                val now = System.currentTimeMillis()
                shown.textSize = if (key == null) 16f else 28f
                shown.text = when {
                    key != null -> key.code(now).chunked(3).joinToString(" ") + "   " + (30 - now / 1000 % 30) + " s"
                    typed.isBlank() -> "No key saved on this device."
                    else -> "This is not a complete key yet."
                }
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = typed.isNotBlank() && key != null
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled = saved != null
            }
        }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val key = LemidaCodeKey.parse(input.text.toString()) ?: return@setOnClickListener
                loginScope.launch {
                    val kept = withContext(Dispatchers.IO) { runCatching { store.save(key, account()) }.isSuccess }
                    if (!kept) { input.error = "The key could not be saved. Try again."; return@launch }
                    saved = key
                    appCodes = withContext(Dispatchers.IO) { store.codes(account()) }
                    input.text?.clear()
                    forgetCopiedKey(key)
                    android.widget.Toast.makeText(this@LemidaLoginActivity, "Key saved. Type this code on Microsoft's page.", android.widget.Toast.LENGTH_LONG).show()
                }
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                loginScope.launch {
                    withContext(Dispatchers.IO) { store.remove() }
                    saved = null; appCodes = null
                }
            }
            loginScope.launch {
                saved = withContext(Dispatchers.IO) { store.load(account()) }
                tick.run()
            }
        }
        dialog.setOnDismissListener { handler.removeCallbacks(tick); input.text?.clear() }
        dialog.show()
        dialog.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
    }

    private fun forgetCopiedKey(key: LemidaCodeKey) {
        val clipboard = getSystemService(android.content.ClipboardManager::class.java) ?: return
        val copied = runCatching { clipboard.primaryClip?.getItemAt(0)?.text?.toString() }.getOrNull() ?: return
        if (LemidaCodeKey.parse(copied)?.text == key.text) runCatching { clipboard.clearPrimaryClip() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(layout) { view, insets ->
            val bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                androidx.core.view.WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        status = TextView(this).apply {
            text = "Sign in to Lemida. SMS verification will be selected and filled automatically. Complete any CAPTCHA here."
            setPadding(20, 20, 20, 20)
        }
        layout.addView(status)
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(Button(this).apply { text = "Cancel"; setOnClickListener { finish() } })
        actions.addView(Button(this).apply { text = "Sign-in details"; setOnClickListener { editSignInDetails() } })
        retry = Button(this).apply {
            text = "Retry"
            visibility = android.view.View.GONE
            setOnClickListener {
                visibility = android.view.View.GONE
                signInProbe.invalidate()
                mfaPolling.invalidate()
                credentialPolling.invalidate()
                reconnectPaths.clear() // A deliberate Retry gets a new bounded portal/provider attempt.
                status.text = "Retrying Lemida sign-in…"
                browser.loadUrl("${LemidaParser.BASE}/my/")
            }
        }
        actions.addView(retry)
        layout.addView(actions)
        browser = WebView(this)
        browser.settings.javaScriptEnabled = true
        browser.settings.domStorageEnabled = true
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(browser, true)
        LemidaRepository(this).setUserAgent(browser.settings.userAgentString)
        watchTypedPassword()
        browser.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                signInProbe.invalidate()
                mfaPolling.invalidate()
                credentialPolling.invalidate()
                if (!isFinishing && !isDestroyed && !syncing && retry.visibility == android.view.View.VISIBLE) {
                    retry.visibility = android.view.View.GONE
                    status.text = "Loading Lemida sign-in…"
                }
            }
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame)
                    showPageFailure("Sign-in could not load. Check your connection, then tap Retry.")
            }
            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (request.isForMainFrame && response.statusCode >= 400)
                    showPageFailure("Sign-in returned HTTP ${response.statusCode}. Tap Retry to try again.")
            }
            override fun onPageFinished(view: WebView, url: String) {
                if (isFinishing || isDestroyed || android.net.Uri.parse(url).host != "lemida.biu.ac.il" || view.url != url || syncing) return
                val request = signInProbe.start() ?: return
                view.evaluateJavascript(LemidaRequestScript.signedIn(url)) { value ->
                    if (isFinishing || isDestroyed || !signInProbe.complete(request)) return@evaluateJavascript
                    if (view.url != url || syncing) return@evaluateJavascript
                    if (value != "true" && reconnectPaths.size < 2) {
                        view.evaluateJavascript(LemidaRequestScript.document(url)) entry@{ raw ->
                            if (isFinishing || isDestroyed || syncing || !signInProbe.isCurrent(request) ||
                                reconnectPaths.size >= 2 || view.url != url ||
                                view.webViewClient !== this) return@entry
                            val html = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull() ?: return@entry
                            val entry = LemidaParser.reconnectUrl(html) ?: return@entry
                            if (!reconnectPaths.add(android.net.Uri.parse(entry).path.orEmpty())) return@entry
                            view.loadUrl(entry)
                        }
                    }
                    if (value == "true" && !isFinishing) {
                        CookieManager.getInstance().flush()
                        val cookie = CookieManager.getInstance().getCookie("${LemidaParser.BASE}/my/")
                        if (cookie.isNullOrBlank()) {
                            status.text = "Sign-in returned without a Moodle session. Please retry."
                            retry.visibility = android.view.View.VISIBLE
                            return@evaluateJavascript
                        }
                        syncing = true
                        retry.visibility = android.view.View.GONE
                        status.text = "Signed in. Loading your assignments before closing…"
                        loginScope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    LemidaCookieStore(this@LemidaLoginActivity).save(cookie)
                                    LemidaCodeKeyStore(this@LemidaLoginActivity).confirmed()
                                }
                                val repo = LemidaRepository(this@LemidaLoginActivity)
                                repo.sync(browser)
                                repo.setEnabled(true)
                                LemidaSyncWorker.schedule(this@LemidaLoginActivity)
                                setResult(RESULT_OK)
                                status.text = "Signed in."
                                offerToRemember { finish() }
                            } catch (e: CancellationException) { throw e
                            } catch (e: Exception) {
                                status.text = "Sign-in was detected, but assignments could not load: ${e.message}. Complete any browser check, then retry."
                                syncing = false
                                retry.visibility = android.view.View.VISIBLE
                            }
                        }
                    }
                }
            }
        }
        layout.addView(browser, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(layout)
        loginScope.launch {
            withContext(Dispatchers.IO) {
                preferredEmail = LemidaSignInStore(this@LemidaLoginActivity).email()
                appCodes = LemidaCodeKeyStore(this@LemidaLoginActivity).codes(preferredEmail)
                credentials = LemidaCredentialStore(this@LemidaLoginActivity).load()?.takeIf { preferredEmail == null || it.email.equals(preferredEmail, true) }
            }
            credentialsLoading = false
            if (appCodes != null) status.text = "Signing in to Lemida with Scholix's own verification code. Complete any CAPTCHA here."
            if (intent.getBooleanExtra("edit_sign_in_details", false)) editSignInDetails()
        }
        ContextCompat.registerReceiver(this, consentReceiver, IntentFilter(SmsRetriever.SMS_RETRIEVED_ACTION),
            SmsRetriever.SEND_PERMISSION, null, ContextCompat.RECEIVER_EXPORTED)
        consentRegistered = true
        forwardedSms.start()
        val supportsSms = packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions.orEmpty().contains(Manifest.permission.RECEIVE_SMS)
        if (supportsSms) {
            ContextCompat.registerReceiver(this, smsReceiver,
                IntentFilter(Telephony.Sms.Intents.SMS_RECEIVED_ACTION), Manifest.permission.BROADCAST_SMS,
                null, ContextCompat.RECEIVER_EXPORTED)
            receiverRegistered = true
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECEIVE_SMS) != PackageManager.PERMISSION_GRANTED &&
                !LemidaBackgroundSignIn.otpWithheld(android.os.Build.VERSION.SDK_INT, applicationInfo.targetSdkVersion))
                requestPermissions(arrayOf(Manifest.permission.RECEIVE_SMS), 73122)
        } else {
            status.text = "SMS will be selected automatically. Android may ask to share the verification message; you can also enter the code here."
        }
        if (!directSmsGranted()) {
            // Start listening before the picker can request an SMS; failure keeps manual entry available.
            startSmsConsent()
        }
        if (!intent.getBooleanExtra("edit_sign_in_details", false)) browser.loadUrl("${LemidaParser.BASE}/my/")
        handler.postDelayed(poll, 750)
    }
    override fun onResume() {
        super.onResume()
        forwardedSms.check()
    }

    // In onResume the window usually has no focus yet, and the clipboard then reads as empty.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) forwardedSms.check()
    }

    override fun onDestroy() {
        typedSignIn = null
        forwardedSms.stop()
        detailsDialog?.dismiss()
        credentials = null
        handler.removeCallbacksAndMessages(null)
        loginScope.cancel()
        if (receiverRegistered) unregisterReceiver(smsReceiver)
        if (consentRegistered) unregisterReceiver(consentReceiver)
        mfa.discardCode()
        browser.stopLoading()
        browser.destroy()
        super.onDestroy()
    }
    private companion object { const val MICROSOFT = "https://login.microsoftonline.com" }
}
