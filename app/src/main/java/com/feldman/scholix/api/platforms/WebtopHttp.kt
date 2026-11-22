package com.feldman.scholix.api.platforms

import okhttp3.Interceptor
import okhttp3.OkHttpClient

/**
 * Webtop sits behind a CloudFront firewall that answers "403 Request blocked" (an HTML page, not
 * JSON) to any request whose User-Agent is not a browser's. Checked against the live server on
 * 2026-11-22: `okhttp/…`, `curl/…`, `python-requests/…`, a made-up name and a missing header were
 * all blocked; Chrome's, Android's own and the official Webtop app's agents were served.
 *
 * Scholix's requests used OkHttp's default agent, so every call failed that way, with or without a
 * valid session. They now carry the agent of the WebView that signs in to Webtop on this device.
 */
internal object WebtopHttp {
    /** Used until the app has read the device's own WebView agent, and in JVM tests. */
    const val FALLBACK_USER_AGENT = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    /** What the official Webtop app appends to its WebView's agent. */
    const val APP_SHELL_SUFFIX = " Webtop/ (Build -1)"

    @Volatile
    var userAgent: String = FALLBACK_USER_AGENT
        set(value) { if (value.isNotBlank()) field = value }

    fun isWebtopHost(host: String): Boolean =
        host == "smartschool.co.il" || host.endsWith(".smartschool.co.il") ||
            host == "webtop.co.il" || host.endsWith(".webtop.co.il")

    /** Adds the browser agent to Webtop requests that do not name one themselves. */
    val browserIdentity = Interceptor { chain ->
        val request = chain.request()
        chain.proceed(
            if (request.header("User-Agent") == null && isWebtopHost(request.url.host))
                request.newBuilder().header("User-Agent", userAgent).build()
            else request
        )
    }

    /** First in line, so interceptors that follow it see the request as it is sent. */
    fun OkHttpClient.withWebtopIdentity(): OkHttpClient =
        if (browserIdentity in interceptors) this
        else newBuilder().apply { interceptors().add(0, browserIdentity) }.build()
}
