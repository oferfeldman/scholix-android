package com.feldman.scholix.ui

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebtopShellTest {
    /** WebView returns a script's string result as a JSON string literal. */
    private fun fromWebView(json: String): String = JSONObject.quote(json)

    @Test fun readsThePagesSignIn() {
        val probe = WebtopShell.parseProbe(fromWebView(
            """{"hooked":true,"path":"/dashboard","login":{"endpoint":"LoginByUserNameAndPassword","data":{"userId":12345,"institutionCode":123456}}}"""))!!
        assertEquals("LoginByUserNameAndPassword", probe.login!!.endpoint)
        assertEquals("12345", probe.login!!.data.optString("userId"))
        assertFalse(probe.login!!.viaMoe)
    }

    @Test fun recognisesMinistryAndRememberedSignIns() {
        fun endpoint(name: String) = WebtopShell.parseProbe(fromWebView(
            """{"hooked":true,"path":"/account/loginMoe","login":{"endpoint":"$name","data":{"userId":"id"}}}"""))!!.login!!
        assertTrue(endpoint("LoginMoe").viaMoe)
        assertTrue(endpoint("loadRememberMeMoe").viaMoe)
        assertFalse(endpoint("loginByBio").viaMoe)
    }

    @Test fun waitsWhileThePageHasNotSignedIn() {
        val waiting = WebtopShell.parseProbe(fromWebView("""{"hooked":true,"path":"/account/login","login":null}"""))!!
        assertNull(waiting.login)
        assertFalse(waiting.signedInPage)
        assertNull(WebtopShell.parseProbe(fromWebView(
            """{"hooked":true,"path":"/account/login","login":{"endpoint":"LoginByUserNameAndPassword","data":{"userId":""}}}"""))!!.login)
        assertFalse(WebtopShell.parseProbe(fromWebView("""{"hooked":false}"""))!!.hooked)
        assertNull(WebtopShell.parseProbe("null"))
        assertNull(WebtopShell.parseProbe(null))
        assertNull(WebtopShell.parseProbe("not json"))
    }

    @Test fun aPageAlreadyPastSignInCountsAsSignedIn() {
        fun at(path: String) = WebtopShell.parseProbe(fromWebView("""{"hooked":true,"path":"$path","login":null}"""))!!.signedInPage
        assertTrue(at("/dashboard"))
        assertTrue(at("/pupilCard"))
        assertFalse(at("/account/login"))
        assertFalse(at("/Account/2fa"))
        assertFalse(at("/error/notAllowed"))
        assertFalse(at("/"))
    }

    @Test fun readsTheSessionAndDeviceCookies() {
        assertTrue(WebtopShell.hasSession("deviceType=android; webToken=abc"))
        assertFalse(WebtopShell.hasSession("deviceType=android; webToken="))
        assertFalse(WebtopShell.hasSession("otherwebToken=abc"))
        assertFalse(WebtopShell.hasSession(null))
        assertTrue(WebtopShell.hasDeviceCookie("webToken=abc; deviceId=scholix-1"))
        assertFalse(WebtopShell.hasDeviceCookie("webToken=abc; deviceType=android"))
    }

    @Test fun everyAccountGetsItsOwnProfileAndDevice() {
        assertNotEquals(WebtopShell.newProfileName(), WebtopShell.newProfileName())
        assertNotEquals(WebtopShell.newDeviceId(), WebtopShell.newDeviceId())
        // The device ID goes into the page's script as a JavaScript string.
        assertTrue(WebtopShell.shellScript("a\"b").contains("deviceId: \"a\\\"b\""))
        assertTrue(WebtopShell.LOGIN_URL.endsWith("?device=1&platform=android"))
    }
}
