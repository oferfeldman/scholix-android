package com.feldman.scholix.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.feldman.motion.MotionTheme
import com.feldman.scholix.api.PlatformStorage
import com.feldman.scholix.api.platforms.WebtopPlatform
import com.feldman.scholix.browser.ScholixBrowserActivity
import com.feldman.scholix.pages.GradesLoadingIndicator
import com.feldman.scholix.ui.components.SettingsTopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener
import java.util.UUID
import kotlin.coroutines.resume

/** Counts sign-ins finished on Webtop's page, so screens showing a Webtop error can reload. */
object WebtopSignIns {
    var completed by mutableIntStateOf(0)
        internal set
}

/** A sign-in Webtop's own page completed: its response's `data`, and which request produced it. */
internal data class WebtopPageLogin(val endpoint: String, val data: JSONObject) {
    val viaMoe: Boolean get() = endpoint.contains("moe", ignoreCase = true)
}

/**
 * How Scholix hosts Webtop's sign-in page. It mirrors what Webtop's Android app (1.04) does, which
 * is nothing more than a WebView around the same page:
 *
 *  - the page opens with `?device=1&platform=android`, which is how it knows it runs inside an app;
 *  - the app gives it a `MobileDevice` object and a device ID (the app uses its push token);
 *  - the page keeps "remember me" in its own storage and signs itself in again on the next visit
 *    with `user/loginByBio`, which has no CAPTCHA. Nothing is kept by the app itself.
 *
 * So each account gets its own WebView profile, which keeps that storage, and Scholix only reads
 * the result: the page's sign-in response and the session cookie.
 */
internal object WebtopShell {
    const val LOGIN_URL = "https://webtop.smartschool.co.il/account/login?device=1&platform=android"
    const val PAGE_HOST = "webtop.smartschool.co.il"
    const val SERVER_URL = "https://webtopserver.smartschool.co.il/server/api/"

    fun newProfileName(): String = "webtop-" + UUID.randomUUID()
    fun newDeviceId(): String = "scholix-" + UUID.randomUUID() + UUID.randomUUID().toString().replace("-", "")

    /**
     * Runs before the page's own scripts. Stands in for the app's `MobileDevice` object, and keeps
     * the response of whichever `user/…` request signs the page in.
     */
    fun shellScript(deviceId: String): String = """
        (function(){
          if (window.__scholixWebtop) return;
          var state = window.__scholixWebtop = { login: null, deviceId: ${JSONObject.quote(deviceId)} };
          if (typeof window.MobileDevice === 'undefined') {
            var noop = function(){};
            window.MobileDevice = {
              isBiometricDevice: function(){ return false; },
              getDeviceID: function(){ return state.deviceId; },
              biometricFingerprintPrompt: function(t){
                try { window.loginComponentReference.noBiometricOnDevice(t); } catch(e){}
              },
              loginUser: noop, logoutUser: noop, clearCache: noop, changeStatusBarColor: noop,
              displayNotification: noop, downloadFile: noop, readQR: noop, getBase64FromBlobData: noop
            };
          }
          function report(url, text){
            try {
              var m = /\/api\/user\/([A-Za-z0-9_]+)/.exec(String(url || ''));
              if (!m || !text) return;
              var r = JSON.parse(text);
              if (!r || r.status !== true || !r.data || typeof r.data !== 'object') return;
              var d = r.data;
              if (d.userId === undefined || d.userId === null || d.userId === '') return;
              if (r.message === 'get2FA' || d.mustChangePassword || d.isReseted) return;
              state.login = { endpoint: m[1], data: d };
            } catch(e){}
          }
          var open = XMLHttpRequest.prototype.open, send = XMLHttpRequest.prototype.send;
          XMLHttpRequest.prototype.open = function(method, url){
            this.__scholixUrl = url;
            return open.apply(this, arguments);
          };
          XMLHttpRequest.prototype.send = function(){
            var xhr = this;
            xhr.addEventListener('load', function(){
              try {
                var type = xhr.responseType;
                report(xhr.__scholixUrl, type === '' || type === 'text' ? xhr.responseText
                  : type === 'json' ? JSON.stringify(xhr.response) : null);
              } catch(e){}
            });
            return send.apply(this, arguments);
          };
          if (window.fetch) {
            var realFetch = window.fetch;
            window.fetch = function(input){
              var url = typeof input === 'string' ? input : (input && input.url);
              return realFetch.apply(this, arguments).then(function(response){
                try {
                  if (/\/api\/user\//.test(String(url || ''))) {
                    response.clone().text().then(function(t){ report(url, t); });
                  }
                } catch(e){}
                return response;
              });
            };
          }
        })();
    """.trimIndent()

    /**
     * Asked of the page twice a second. Hands the page its device ID once per page load, when its
     * sign-in screen is up (the Android app does this when a page finishes loading), ticks "remember
     * me" once so the page can renew the session by itself later, and returns what the page has
     * signed in as, if anything.
     */
    val PROBE = """
        (function(){
          try {
            var s = window.__scholixWebtop;
            if (!s) return JSON.stringify({ hooked: false });
            var ref = window.loginComponentReference;
            if (ref && ref.setRegistrationID && !s.registered) {
              s.registered = true;
              try { ref.setRegistrationID('android', s.deviceId); } catch(e){ s.registered = false; }
            }
            if (!s.rememberTicked) {
              var box = document.querySelector('.rememberMeMargin input[type=checkbox]');
              if (box) { s.rememberTicked = true; if (!box.checked) box.click(); }
            }
            return JSON.stringify({ hooked: true, path: location.pathname, login: s.login });
          } catch(e){ return JSON.stringify({ hooked: false }); }
        })()
    """.trimIndent()

    /** Reads [PROBE]'s answer as WebView hands it back: a JSON string holding JSON. */
    fun parseProbe(raw: String?): Probe? {
        val json = runCatching {
            when (val value = JSONTokener(raw ?: return null).nextValue()) {
                is String -> JSONObject(value)
                is JSONObject -> value
                else -> return null
            }
        }.getOrNull() ?: return null
        if (!json.optBoolean("hooked")) return Probe(hooked = false, path = "", login = null)
        val login = json.optJSONObject("login")?.let { found ->
            val data = found.optJSONObject("data") ?: return@let null
            if (data.optString("userId").isBlank()) null
            else WebtopPageLogin(found.optString("endpoint"), data)
        }
        return Probe(hooked = true, path = json.optString("path"), login = login)
    }

    data class Probe(val hooked: Boolean, val path: String, val login: WebtopPageLogin?) {
        /** Past the sign-in pages, e.g. the dashboard, with no sign-in response seen on the way. */
        val signedInPage: Boolean get() = hooked && path.isNotBlank() && path != "/" &&
            !path.startsWith("/account", ignoreCase = true) && !path.startsWith("/error", ignoreCase = true)
    }

    fun hasSession(cookieHeader: String?): Boolean =
        cookieHeader != null && Regex("""(^|;\s*)webToken=[^;\s]+""").containsMatchIn(cookieHeader)

    fun hasDeviceCookie(cookieHeader: String?): Boolean =
        cookieHeader != null && Regex("""(^|;\s*)deviceId=[^;\s]+""").containsMatchIn(cookieHeader)
}

/**
 * Sign in to Webtop on Webtop's own page, inside Scholix, and keep the result in the account.
 * Anything the page asks for (its "I'm not a robot" check, a code, the Ministry sign-in) happens
 * here; when the page has signed in, this screen saves the session and closes.
 */
class WebtopSignInActivity : ComponentActivity() {
    private var web: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val accountId = intent.getStringExtra(EXTRA_ACCOUNT)
        val profile = intent.getStringExtra(EXTRA_PROFILE) ?: run { finish(); return }
        val deviceId = intent.getStringExtra(EXTRA_DEVICE) ?: run { finish(); return }
        val multiProfile = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
        val cookies = ScholixBrowserActivity.cookieManager(profile)
        enableEdgeToEdge()
        setContent {
            MotionTheme {
                var progress by remember { mutableStateOf(0) }
                var canGoBack by remember { mutableStateOf(false) }
                var saving by remember { mutableStateOf(false) }
                BackHandler(canGoBack && !saving) { web?.goBack() }
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize()) {
                        SettingsTopBar("Webtop", onBack = { finish() }, actions = {
                            IconButton(onClick = { web?.reload() }) { Icon(Icons.Default.Refresh, "Reload") }
                        })
                        if (progress in 1..99) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                        Box(Modifier.weight(1f).fillMaxWidth().navigationBarsPadding()) {
                            AndroidView(modifier = Modifier.fillMaxSize(), factory = { context ->
                                WebView(context).apply {
                                    if (multiProfile) WebViewCompat.setProfile(this, profile)
                                    web = this
                                    // Without fixed layout parameters WebView sizes itself to its content
                                    // and gives the page a viewport 0 px high. Webtop's page is "height:
                                    // 100%", so its whole sign-in form was clipped away.
                                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT)
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.allowFileAccess = false
                                    settings.allowContentAccess = false
                                    cookies.setAcceptCookie(true)
                                    // The page's "I'm not a robot" check runs in a Cloudflare frame.
                                    cookies.setAcceptThirdPartyCookies(this, true)
                                    val script = WebtopShell.shellScript(deviceId)
                                    val atDocumentStart = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
                                    if (atDocumentStart) {
                                        WebViewCompat.addDocumentStartJavaScript(this, script, setOf("https://${WebtopShell.PAGE_HOST}"))
                                    }
                                    webViewClient = object : WebViewClient() {
                                        override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                                            if (!atDocumentStart && url?.toUri()?.host == WebtopShell.PAGE_HOST) view.evaluateJavascript(script, null)
                                        }
                                        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                                            canGoBack = view.canGoBack()
                                        }
                                    }
                                    webChromeClient = object : WebChromeClient() {
                                        override fun onProgressChanged(view: WebView, newProgress: Int) { progress = newProgress }
                                    }
                                    if (savedInstanceState == null || restoreState(savedInstanceState) == null) loadUrl(WebtopShell.LOGIN_URL)
                                }
                            })
                            if (saving) Surface(Modifier.fillMaxSize()) { GradesLoadingIndicator(Modifier.fillMaxSize()) }
                        }
                    }
                }

                LaunchedEffect(Unit) {
                    var signedInPageSince = 0L
                    while (true) {
                        delay(PROBE_EVERY_MS)
                        val view = web ?: continue
                        if (view.url?.toUri()?.host != WebtopShell.PAGE_HOST) { signedInPageSince = 0L; continue }
                        val probe = WebtopShell.parseProbe(evaluate(view, WebtopShell.PROBE)) ?: continue
                        val sessionCookies = cookies.getCookie(WebtopShell.SERVER_URL)
                        if (!WebtopShell.hasSession(sessionCookies)) { signedInPageSince = 0L; continue }
                        val login = probe.login
                        if (login == null) {
                            // The page was still signed in and went straight past its sign-in screen.
                            if (!probe.signedInPage || accountId == null) { signedInPageSince = 0L; continue }
                            if (signedInPageSince == 0L) signedInPageSince = System.currentTimeMillis()
                            if (System.currentTimeMillis() - signedInPageSince < SETTLE_MS) continue
                        }
                        saving = true
                        // After signing in, the page registers its device ID with Webtop. Its own
                        // "remember me" depends on that, so let it land before the page is closed.
                        withTimeoutOrNull(SETTLE_MS) {
                            while (!WebtopShell.hasDeviceCookie(cookies.getCookie("https://${WebtopShell.PAGE_HOST}/"))) delay(250)
                        }
                        cookies.flush()
                        val saved = withContext(Dispatchers.IO) {
                            PlatformStorage.saveWebtopBrowserLogin(applicationContext, accountId, login?.data,
                                login?.viaMoe == true, cookies.getCookie(WebtopShell.SERVER_URL).orEmpty(), profile, deviceId)
                        }
                        if (saved != null) {
                            Log.i(TAG, "Webtop page signed in via ${login?.endpoint ?: "its saved session"}")
                            WebtopSignIns.completed++
                            setResult(Activity.RESULT_OK)
                            finish()
                            return@LaunchedEffect
                        }
                        Log.w(TAG, "Webtop page signed in, but the session could not be saved")
                        Toast.makeText(this@WebtopSignInActivity, "Signed in to Webtop, but Scholix could not save the session. Try again.",
                            Toast.LENGTH_LONG).show()
                        finish()
                        return@LaunchedEffect
                    }
                }
            }
        }
    }

    private suspend fun evaluate(view: WebView, js: String): String? = withTimeoutOrNull(3_000) {
        suspendCancellableCoroutine { continuation ->
            try { view.evaluateJavascript(js) { value -> if (continuation.isActive) continuation.resume(value) } }
            catch (_: Exception) { if (continuation.isActive) continuation.resume(null) }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web?.saveState(outState)
    }

    override fun onPause() {
        web?.onPause()
        intent.getStringExtra(EXTRA_PROFILE)?.let { ScholixBrowserActivity.cookieManager(it).flush() }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        web?.onResume()
    }

    override fun onDestroy() {
        web?.destroy()
        web = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "WebtopSignIn"
        private const val EXTRA_ACCOUNT = "com.feldman.scholix.webtop.ACCOUNT"
        private const val EXTRA_PROFILE = "com.feldman.scholix.webtop.PROFILE"
        private const val EXTRA_DEVICE = "com.feldman.scholix.webtop.DEVICE"
        private const val PROBE_EVERY_MS = 500L
        private const val SETTLE_MS = 4_000L

        /**
         * [account] is the account to sign in again, or null to add a new one. An account keeps the
         * WebView profile and device ID it first signed in with, since the page's "remember me" is
         * tied to both.
         */
        fun intent(context: Context, account: WebtopPlatform?): Intent =
            Intent(context, WebtopSignInActivity::class.java)
                .putExtra(EXTRA_ACCOUNT, account?.id)
                .putExtra(EXTRA_PROFILE, account?.browserProfile ?: account?.let { "webtop-" + it.id }
                    ?: WebtopShell.newProfileName())
                .putExtra(EXTRA_DEVICE, account?.deviceId ?: WebtopShell.newDeviceId())
                .apply { if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
    }
}
