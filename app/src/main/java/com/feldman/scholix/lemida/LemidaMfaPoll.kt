package com.feldman.scholix.lemida

import org.json.JSONTokener

/** One pending browser sequence spans picker inspection, code preparation and submission. */
internal class LemidaMfaPoll(
    private val mfa: LemidaMfaState,
    private val now: () -> Long,
    private val alive: () -> Boolean,
    private val url: () -> String?,
    private val prepareReception: () -> Boolean,
    private val evaluate: (String, (String?) -> Unit) -> Unit,
    private val scheduleTimeout: (() -> Unit) -> Unit,
    private val status: (String) -> Unit,
    private val requestSms: () -> Boolean = { true },
    private val appCodes: () -> LemidaAppCodes? = { null },
    private val appRejected: () -> Unit = {},
) {
    private val probe = LemidaLoginProbe()
    private var rejectionReported = false
    fun invalidate() = probe.invalidate()

    fun poll() {
        if (!alive()) return
        val request = probe.start() ?: return
        val document = url()
        fun current() = alive() && probe.isCurrent(request) && url() == document
        fun finish() { probe.complete(request) }
        scheduleTimeout { probe.abandon(request) }
        evaluate(LemidaSms.selectScript(mfa.alternativeClicked, mfa.smsSelected, appCodes() != null || mfa.appSelected, mfa.appSelected)) selected@{ raw ->
            if (!current()) return@selected
            when (runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull()) {
                "alternative" -> {
                    if (!mfa.prepareAlternative()) { finish(); return@selected }
                    evaluate(LemidaSms.chooseScript("alternative")) {
                        // "false" means nothing was clicked (the link vanished), so the step is returned.
                        if (it == "false") mfa.undoAlternative()
                        if (current()) finish()
                    }
                }
                "app" -> {
                    if (!mfa.prepareApp()) { finish(); return@selected }
                    status("Using Scholix's own verification code…")
                    evaluate(LemidaSms.chooseScript("app")) {
                        if (it == "false") mfa.undoApp()
                        if (current()) finish()
                    }
                }
                "app-otp" -> {
                    val submittedAt = mfa.appSubmittedAt
                    if (submittedAt != null) {
                        // The field is still there well after the code went in: Microsoft did not take it.
                        if (!rejectionReported && now() - submittedAt > 10_000) {
                            rejectionReported = true
                            status("Microsoft did not accept Scholix's code. Check that this device's clock is automatic and the code key is right, or sign in another way here.")
                            appRejected()
                        }
                        finish(); return@selected
                    }
                    val codes = appCodes()
                    val code = codes?.current()
                    if (codes == null || code == null) { finish(); return@selected }
                    evaluate(LemidaSms.prepareCodeScript(code)) ready@{ ready ->
                        if (!current()) return@ready
                        if (ready != "true" || !mfa.submitApp(now())) { finish(); return@ready }
                        codes.submitted()
                        evaluate(LemidaSms.submitScript(code)) {
                            if (current()) {
                                if (it == "true") status("Verification code submitted. Completing sign-in…")
                                else if (it == "false") status("The verification page changed. Enter the code in the browser to continue.")
                                finish()
                            }
                        }
                    }
                }
                "sms" -> {
                    if (!prepareReception() || mfa.smsSelected) { finish(); return@selected }
                    // A code was requested minutes ago (an earlier attempt). Never send another one
                    // automatically, but say so: a silent refusal looked like a stuck sign-in.
                    if (!requestSms()) {
                        status("A verification text was just sent. Tap \"Text\" to send another; Scholix fills in the code.")
                        finish(); return@selected
                    }
                    if (!mfa.prepareSms(now())) { finish(); return@selected }
                    status("SMS requested. Waiting for the Microsoft verification code…")
                    evaluate(LemidaSms.chooseScript("sms")) {
                        if (current()) {
                            if (it == "false") status("The verification page changed. Select SMS in the browser to continue.")
                            finish()
                        }
                    }
                }
                "otp", "otp-waiting" -> {
                    mfa.observeOtp(now())
                    prepareReception()
                    val code = mfa.pendingCode(now())
                    if (code == null) { finish(); return@selected }
                    evaluate(LemidaSms.prepareCodeScript(code)) ready@{ ready ->
                        if (!current()) return@ready
                        if (ready != "true" || mfa.pendingCode(now()) != code) { finish(); return@ready }
                        val toSubmit = mfa.consumeCode(now())
                        if (toSubmit == null) { finish(); return@ready }
                        evaluate(LemidaSms.submitScript(toSubmit)) {
                            if (current()) {
                                if (it == "true") status("Microsoft SMS code submitted. Completing sign-in…")
                                else if (it == "false") status("The verification page changed. Enter the code in the browser to continue.")
                                finish()
                            }
                        }
                    }
                }
                else -> finish()
            }
        }
    }
}
