package com.feldman.scholix.api.platforms

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebtopBrowserLoginTest {
    private val profile = """{"userId":"student","classCode":10,"classNumber":5,"institutionCode":123456,"firstName":"Test","lastName":"Student"}"""
    private val pageCookies = "deviceType=android; webToken=from-page; deviceId=scholix-device"

    /** Answers every request with [body] and records what was sent. */
    private fun client(requests: MutableList<Request>, code: Int = 200, body: String = "{}"): OkHttpClient =
        OkHttpClient.Builder().addInterceptor { chain ->
            requests += chain.request()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
                .body(body.toResponseBody()).build()
        }.build()

    @Test fun webtopRequestsCarryABrowserUserAgent() {
        val requests = mutableListOf<Request>()
        WebtopPlatform(client(requests, body = """{"status":false}""")).apply {
            setUsername("normal-user")
            setPassword("fixture-password")
            loginMethod = "password"
        }.refreshCookies()
        assertEquals("LoginByUserNameAndPassword", requests.single().url.encodedPath.substringAfterLast('/'))
        // OkHttp's own agent is what Webtop's firewall answers with "403 Request blocked".
        assertEquals(WebtopHttp.userAgent, requests.single().header("User-Agent"))
        assertTrue(requests.single().header("User-Agent")!!.startsWith("Mozilla/5.0"))
    }

    @Test fun browserAgentIsOnlyAddedToWebtopHostsAndNeverReplacesOne() {
        val requests = mutableListOf<Request>()
        val client = with(WebtopHttp) { client(requests).withWebtopIdentity() }
        assertEquals(client, with(WebtopHttp) { client.withWebtopIdentity() })
        client.newCall(Request.Builder().url("https://webtopserver.smartschool.co.il/server/api/x").build()).execute().close()
        client.newCall(Request.Builder().url("https://www.webtop.co.il/x").build()).execute().close()
        client.newCall(Request.Builder().url("https://lgn.edu.gov.il/x").build()).execute().close()
        client.newCall(Request.Builder().url("https://notsmartschool.co.il/x").build()).execute().close()
        client.newCall(Request.Builder().url("https://webtop.smartschool.co.il/x").header("User-Agent", "named").build()).execute().close()
        assertEquals(listOf(WebtopHttp.userAgent, WebtopHttp.userAgent, null, null, "named"), requests.map { it.header("User-Agent") })
    }

    @Test fun firewallBlockIsReportedAsABlockNotAsWrongCredentials() {
        val platform = WebtopPlatform(client(mutableListOf(), code = 403, body = "<!DOCTYPE HTML><H1>403 ERROR</H1>Request blocked.")).apply {
            setUsername("normal-user")
            setPassword("fixture-password")
            loginMethod = "password"
        }
        assertFalse(platform.refreshCookies())
        assertTrue(platform.loginError!!.contains("blocked"))
        assertTrue(platform.loginError!!.contains("Sign in on Webtop"))
    }

    @Test fun captchaDemandSendsTheUserToWebtopsOwnPage() {
        val platform = WebtopPlatform(client(mutableListOf(), body = """{"status":false,"errorDescription":"CaptchaRequired"}""")).apply {
            setUsername("normal-user")
            setPassword("fixture-password")
            loginMethod = "password"
        }
        assertFalse(platform.refreshCookies())
        assertTrue(platform.loginError!!.contains("not a robot"))
        assertTrue(platform.loginError!!.contains("Sign in on Webtop"))
        assertTrue(WebtopPlatform.passwordLoginProblem(null).contains("username or password"))
    }

    @Test fun pageSignInKeepsRenewingWithTheSavedPassword() {
        val platform = WebtopPlatform().apply {
            setUsername("normal-user")
            setPassword("fixture-password")
            loginMethod = "password"
        }
        assertTrue(platform.adoptBrowserLogin(JSONObject(profile), pageCookies, viaMoe = false))
        assertTrue(platform.isLoggedIn())
        assertEquals("password", platform.loginMethod)
        assertEquals(pageCookies, platform.cookies)
        assertEquals("student", platform.studentId)
        assertEquals("10|5", platform.studentClass)
        assertFalse(platform.signsInOnWebtopOnly())
    }

    @Test fun ministryPageSignInKeepsTheMinistryAccount() {
        val platform = WebtopPlatform().apply {
            setUsername("moeuser")
            setPassword("moe-password")
            loginMethod = "moe"
        }
        assertTrue(platform.adoptBrowserLogin(JSONObject(profile), pageCookies, viaMoe = true))
        assertEquals("moe", platform.loginMethod)
        assertTrue(platform.isMoe())
    }

    @Test fun savedCredentialsAreNotReusedForADifferentSignInRoute() {
        // Ministry credentials must never be replayed against Webtop's password sign-in.
        val platform = WebtopPlatform().apply {
            setUsername("moeuser")
            setPassword("moe-password")
            loginMethod = "moe"
        }
        assertTrue(platform.adoptBrowserLogin(JSONObject(profile), pageCookies, viaMoe = false))
        assertTrue(platform.signsInOnWebtopOnly())
        assertFalse(platform.isMoe())
        assertFalse(platform.needsInteractiveRelogin())
    }

    @Test fun accountAddedOnWebtopsPageRenewsOnlyThere() {
        val requests = mutableListOf<Request>()
        val platform = WebtopPlatform(client(requests))
        assertTrue(platform.adoptBrowserLogin(JSONObject(profile), pageCookies, viaMoe = false))
        assertTrue(platform.signsInOnWebtopOnly())
        assertTrue(platform.canRestoreSession)
        assertEquals("Test Student", platform.getName())

        assertFalse(platform.refreshCookies())
        assertTrue("no saved credentials, so nothing may be sent", requests.isEmpty())
        assertFalse(platform.isLoggedIn())
        assertEquals(WebtopPlatform.WEBTOP_SESSION_ENDED, platform.loginError)

        // The page signs itself in again; a later visit that needed no sign-in brings only cookies.
        assertTrue(platform.adoptBrowserCookies("webToken=renewed-by-page"))
        assertTrue(platform.isLoggedIn())
        assertNull(platform.loginError)
        assertEquals("webToken=renewed-by-page", platform.cookies)
    }

    @Test fun pageSignInWithoutASessionCookieIsRejected() {
        val platform = WebtopPlatform()
        assertFalse(platform.adoptBrowserLogin(JSONObject(profile), "deviceType=android; webToken=", viaMoe = false))
        assertFalse(platform.adoptBrowserLogin(JSONObject(profile), "notwebToken=x", viaMoe = false))
        assertFalse(platform.isLoggedIn())
        assertFalse("cookies alone cannot create an account", WebtopPlatform().adoptBrowserCookies(pageCookies))
    }

    @Test fun browserProfileAndDeviceIdSurviveSaving() {
        val platform = WebtopPlatform().apply {
            adoptBrowserLogin(JSONObject(profile), pageCookies, viaMoe = true)
            browserProfile = "webtop-profile"
            deviceId = "scholix-device"
        }
        val restored = WebtopPlatform.fromJson(platform.toJson())
        assertEquals("webtop-profile", restored.browserProfile)
        assertEquals("scholix-device", restored.deviceId)
        assertTrue(restored.signsInOnWebtopOnly())
        assertEquals(pageCookies, restored.cookies)
        assertNull(WebtopPlatform.fromJson(WebtopPlatform().toJson()).browserProfile)
    }
}
