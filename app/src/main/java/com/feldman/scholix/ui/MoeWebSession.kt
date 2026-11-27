package com.feldman.scholix.ui

import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebStorage

/**
 * The hidden Ministry of Education sign-ins (Webtop, the students' portal, Shahaf and
 * Classroom) need a clean MoE session, but every WebView in the app shares one cookie jar.
 * Wiping the whole jar also signed the user out of Microsoft and Lemida, so the next Lemida
 * sign-in needed the password and a text code again. This resets only the MoE side:
 * cookies and storage of the education sites, never Microsoft, Google or a university.
 */
internal object MoeWebSession {
    private const val PREFS = "moe_web_session"
    private const val HOSTS = "hosts"

    /** Hosts the MoE sign-ins are known to use; hosts seen during a sign-in are added. */
    private val knownHosts = setOf(
        "lgn.edu.gov.il", "my.edu.gov.il", "students.education.gov.il", "apps2.education.gov.il",
        "webtop.smartschool.co.il", "webtopserver.smartschool.co.il", "www.webtop.co.il",
        "timetable.shahaf.info",
    )
    private val moeSuffixes = listOf("edu.gov.il", "education.gov.il", "smartschool.co.il", "webtop.co.il", "shahaf.info")

    /** Education-site hosts only, so a reset can never reach another provider's session. */
    fun isMoeHost(host: String?): Boolean {
        val h = host?.lowercase()?.trimEnd('.') ?: return false
        return moeSuffixes.any { h == it || h.endsWith(".$it") }
    }

    /** Records an education host a sign-in passed through, for the next reset. */
    fun remember(context: Context, url: String?) {
        val host = runCatching { Uri.parse(url).host }.getOrNull()?.lowercase() ?: return
        if (!isMoeHost(host) || host in knownHosts) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val seen = prefs.getStringSet(HOSTS, emptySet()).orEmpty()
        if (host !in seen && seen.size < 64) prefs.edit().putStringSet(HOSTS, seen + host).apply()
    }

    fun hosts(context: Context): Set<String> = knownHosts +
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(HOSTS, emptySet()).orEmpty().filter(::isMoeHost)

    /** Cookie names in a CookieManager.getCookie header. */
    fun cookieNames(header: String?): List<String> = header.orEmpty().split(';')
        .map { it.trim().substringBefore('=').trim() }.filter { it.isNotEmpty() }.distinct()

    /**
     * Expiring Set-Cookie values for [name] as seen from [host]: the host-only cookie and a
     * domain cookie on each education parent domain (never a bare public suffix like gov.il).
     */
    fun expiries(name: String, host: String): List<String> {
        val labels = host.lowercase().split('.')
        val parents = (1 until labels.size - 1).map { labels.drop(it).joinToString(".") }.filter { parent ->
            moeSuffixes.any { parent == it || parent.endsWith(".$it") }
        }
        val expired = "$name=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/"
        return listOf(expired, "$expired; Secure") + (listOf(host) + parents).flatMap {
            listOf("$expired; Domain=.$it", "$expired; Domain=.$it; Secure")
        }
    }

    /** Clears the education sites' cookies and storage, then calls [done] on the main thread. */
    fun reset(context: Context, done: () -> Unit) {
        val cm = CookieManager.getInstance()
        val storage = WebStorage.getInstance()
        val hosts = hosts(context)
        val pending = hosts.flatMap { host ->
            val url = "https://$host/"
            runCatching { storage.deleteOrigin("https://$host") }
            cookieNames(cm.getCookie(url)).flatMap { name -> expiries(name, host).map { url to it } }
        }
        if (pending.isEmpty()) { done(); return }
        var left = pending.size
        pending.forEach { (url, value) ->
            cm.setCookie(url, value) {
                left--
                if (left == 0) { cm.flush(); done() }
            }
        }
    }
}
