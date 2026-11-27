package com.feldman.scholix.lemida

import android.content.Context

/** Selected Microsoft identity stays on-device, outside backups and homework exports. */
internal class LemidaSignInStore(context: Context, fileName: String = "lemida_account.enc", prefsName: String = "lemida_sign_in") {
    private val account = LemidaCookieStore(context, fileName)
    private val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
    fun email(): String? = account.load()?.takeIf { Regex("[^\\s@]+@[^\\s@]+\\.[^\\s@]+").matches(it) }
    fun remember(email: String) {
        require(Regex("[^\\s@]+@[^\\s@]+\\.[^\\s@]+").matches(email))
        account.save(email)
    }
    fun enabled() = prefs.getBoolean("automatic", true)
    fun setEnabled(enabled: Boolean) { prefs.edit().putBoolean("automatic", enabled).apply() }
    fun canRecover() = enabled() && email() != null
    /**
     * One persistent reservation covers simultaneous foreground/background attempts. An
     * automatic background attempt waits 15 minutes after any text; the visible sign-in only
     * waits a minute after its own last text, so an unseen background request can never stop
     * the user from getting a code while they are looking at the sign-in.
     */
    fun reserveSms(now: Long = System.currentTimeMillis(), interactive: Boolean = false): Boolean = synchronized(lock) {
        val any = prefs.getLong("sms_requested", 0L)
        val own = prefs.getLong("sms_requested_interactive", 0L)
        if (!smsAllowed(now, any, own, interactive)) return@synchronized false
        prefs.edit().putLong("sms_requested", now).apply { if (interactive) putLong("sms_requested_interactive", now) }.commit()
    }
    companion object {
        private val lock = Any()
        internal fun smsAllowed(now: Long, lastAny: Long, lastInteractive: Long, interactive: Boolean): Boolean {
            fun within(previous: Long, window: Long) = previous != 0L && (now < previous || now - previous < window)
            return if (interactive) !within(lastInteractive, 60_000L) else !within(lastAny, 15 * 60_000L)
        }
    }
}
