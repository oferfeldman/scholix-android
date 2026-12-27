package com.feldman.scholix.lemida

import android.content.Context
import org.json.JSONObject
import java.net.URLDecoder
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** The setup key of an authenticator app (RFC 6238: SHA-1, six digits, 30 seconds, as Microsoft issues it). */
internal class LemidaCodeKey private constructor(val text: String, private val secret: ByteArray) {
    fun code(nowMillis: Long): String {
        val counter = step(nowMillis)
        val message = ByteArray(8) { (counter ushr (56 - 8 * it)).toByte() }
        val hash = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(secret, "HmacSHA1")) }.doFinal(message)
        val offset = hash.last().toInt() and 0xf
        val number = (0..3).fold(0) { value, index -> (value shl 8) or (hash[offset + index].toInt() and 0xff) } and Int.MAX_VALUE
        return String.format(Locale.ROOT, "%06d", number % 1_000_000)
    }
    override fun toString() = "LemidaCodeKey(redacted)"

    companion object {
        const val STEP_MILLIS = 30_000L
        private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        fun step(nowMillis: Long) = nowMillis / STEP_MILLIS

        /** The key as Microsoft shows it (spaces and case don't matter), or the otpauth address its QR code holds. */
        fun parse(input: String): LemidaCodeKey? {
            var value = input.trim()
            if (value.startsWith("otpauth://", true)) {
                if (!value.startsWith("otpauth://totp/", true)) return null
                val fields = value.substringAfter('?', "").split('&').associate {
                    it.substringBefore('=').lowercase(Locale.ROOT) to runCatching { URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }.getOrDefault("")
                }
                if (fields["algorithm"]?.equals("SHA1", true) == false || (fields["digits"] ?: "6") != "6" || (fields["period"] ?: "30") != "30") return null
                value = fields["secret"].orEmpty()
            }
            val clean = value.filterNot { it.isWhitespace() || it == '-' }.uppercase(Locale.ROOT).trimEnd('=')
            if (clean.length !in 16..128 || clean.any { it !in ALPHABET }) return null
            val bytes = java.io.ByteArrayOutputStream()
            var buffer = 0
            var bits = 0
            for (letter in clean) {
                buffer = ((buffer shl 5) or ALPHABET.indexOf(letter)) and 0xfff
                bits += 5
                if (bits >= 8) { bits -= 8; bytes.write((buffer shr bits) and 0xff) }
            }
            return LemidaCodeKey(clean, bytes.toByteArray())
        }
    }
}

/** Encrypted like the password: a device-only file outside backups. */
internal class LemidaCodeKeyStore(context: Context, private val fileName: String = "lemida_code_key.enc", prefsName: String = "lemida_app_code") {
    private val directory = context.noBackupFilesDir
    private val encrypted = LemidaCookieStore(context, fileName)
    private val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    /** The key for [email]; one saved before the account was known serves whichever account signs in. */
    fun load(email: String?): LemidaCodeKey? = runCatching {
        val json = JSONObject(encrypted.load() ?: return null)
        val owner = json.optString("email")
        if (owner.isNotEmpty() && email != null && !owner.equals(email, true)) return null
        LemidaCodeKey.parse(json.getString("key"))
    }.getOrNull()

    fun save(key: LemidaCodeKey, email: String?) {
        encrypted.save(JSONObject().put("email", email.orEmpty()).put("key", key.text).toString())
        prefs.edit().clear().commit()
    }

    fun remove() {
        android.util.AtomicFile(java.io.File(directory, fileName)).delete()
        prefs.edit().clear().commit()
    }

    /** Wrong codes can lock an account, so after a few without a sign-in the key is left alone until it is saved again. */
    fun usable() = prefs.getInt("unconfirmed", 0) < MAX_UNCONFIRMED
    fun submitted() { prefs.edit().putInt("unconfirmed", prefs.getInt("unconfirmed", 0) + 1).commit() }
    fun confirmed() { if (prefs.getInt("unconfirmed", 0) != 0) prefs.edit().remove("unconfirmed").commit() }

    /** What a sign-in needs, or null when there is no key it may use. */
    fun codes(email: String?): LemidaAppCodes? = load(email)?.takeIf { usable() }?.let { LemidaAppCodes(it, ::submitted) }

    private companion object { const val MAX_UNCONFIRMED = 3 }
}

/** Codes for one sign-in. Microsoft refuses a code twice, so each 30 seconds' code is submitted once in the whole app. */
internal class LemidaAppCodes(private val key: LemidaCodeKey, private val onSubmitted: () -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis) {
    private var offered = -1L

    fun current(): String? {
        val time = now()
        val step = LemidaCodeKey.step(time)
        if (synchronized(lock) { step == lastStep }) return null
        offered = step
        return key.code(time)
    }

    fun submitted() {
        synchronized(lock) { lastStep = offered }
        onSubmitted()
    }

    companion object {
        private val lock = Any()
        private var lastStep = -1L
        internal fun forgetLast() = synchronized(lock) { lastStep = -1L }
    }
}
