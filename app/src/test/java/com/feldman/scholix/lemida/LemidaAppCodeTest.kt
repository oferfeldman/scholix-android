package com.feldman.scholix.lemida

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class LemidaAppCodeTest {
    // The published RFC 6238 test secret, "12345678901234567890"; never a real key.
    private val rfc = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"
    private val key = LemidaCodeKey.parse(rfc)!!

    @Before fun fresh() = LemidaAppCodes.forgetLast()

    @Test fun makesThePublishedCodes() {
        mapOf(59L to "287082", 1111111109L to "081804", 1111111111L to "050471", 1234567890L to "005924",
            2000000000L to "279037", 20000000000L to "353130").forEach { (seconds, code) -> assertEquals(code, key.code(seconds * 1000)) }
    }

    @Test fun readsTheKeyAsShownOrFromItsAddressAndNothingElse() {
        assertEquals(rfc, LemidaCodeKey.parse(" gezd gnbv gy3t qojq gezd gnbv gy3t qojq ")!!.text)
        assertEquals("287082", LemidaCodeKey.parse("otpauth://totp/BIU%3Aa%40example.edu?secret=$rfc&issuer=Microsoft")!!.code(59_000))
        listOf("", "123456", "GEZDGNBV", "https://example.com/?secret=$rfc", "otpauth://hotp/a?secret=$rfc",
            "otpauth://totp/a?secret=$rfc&digits=8", "otpauth://totp/a?secret=$rfc&algorithm=SHA256", rfc + "1").forEach {
            assertNull(it, LemidaCodeKey.parse(it))
        }
        assertFalse(key.toString().contains(rfc))
    }

    @Test fun oneCodeIsNeverSubmittedTwiceEvenByAnotherSignIn() {
        var now = 59_000L
        val first = LemidaAppCodes(key, now = { now })
        assertEquals("287082", first.current())
        first.submitted()
        val second = LemidaAppCodes(key, now = { now })
        assertNull(second.current())
        now += 30_000
        assertNotNull(second.current())
    }

    private class Fixture(codes: LemidaAppCodes?) {
        val mfa = LemidaMfaState()
        var time = 1_000L
        val calls = mutableListOf<Pair<String, (String?) -> Unit>>()
        val statuses = mutableListOf<String>()
        var rejected = 0
        val poll = LemidaMfaPoll(mfa, { time }, { true }, { "https://login.microsoftonline.com/fixture" }, { true },
            { script, callback -> calls += script to callback }, { }, { statuses += it },
            appCodes = { codes }, appRejected = { rejected++ })
        /** One poll whose page inspection answers [state]. */
        fun page(state: String) { poll.poll(); calls.last().second(JSONObject.quote(state)) }
        fun answer(value: String) = calls.last().second(value)
    }

    @Test fun choosesTheAppCodeFillsItOnceAndReportsARefusal() {
        var submissions = 0
        val f = Fixture(LemidaAppCodes(key, { submissions++ }) { 59_000 })
        f.page("app"); f.answer("true")
        assertTrue(f.mfa.appSelected)
        assertFalse("no text is asked for", f.mfa.smsSelected)
        f.page("app-otp")
        assertTrue("287082" in f.calls.last().first)
        assertEquals("filled in, not yet submitted", 0, submissions)
        f.answer("true"); f.answer("true")
        assertEquals(1, submissions)
        val asked = f.calls.size
        f.time += 5_000; f.page("app-otp")
        assertEquals(0, f.rejected)
        f.time += 6_000; f.page("app-otp"); f.page("app-otp")
        assertEquals(1, f.rejected)
        assertEquals("only the page was looked at", asked + 3, f.calls.size)
        assertTrue(f.statuses.last().contains("did not accept"))
    }

    @Test fun aLostClickIsRetriedAndATextStillWorksAfterwards() {
        val f = Fixture(LemidaAppCodes(key) { 59_000 })
        f.page("app"); f.answer("false")
        assertFalse(f.mfa.appSelected)
        f.page("app"); f.answer("true")
        f.page("otp") // The user chose a text by hand instead.
        assertTrue(f.mfa.acceptCode("Microsoft verification code 123456", "Microsoft", f.time))
        f.page("otp")
        assertTrue("123456" in f.calls.last().first)
    }

    @Test fun withoutAKeyThePageScriptNeverLooksForAnAppCode() {
        val f = Fixture(null)
        f.poll.poll()
        assertFalse("if (true" in f.calls.single().first)
        f.answer(JSONObject.quote("app-otp"))
        assertEquals(1, f.calls.size)
        assertNull(f.mfa.appSubmittedAt)
    }
}
