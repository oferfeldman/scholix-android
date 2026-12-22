package com.feldman.scholix.sms

import com.feldman.scholix.api.platforms.inbarAutomaticSmsCode
import com.feldman.scholix.lemida.LemidaSms
import com.feldman.scholix.lockerim.lockerimSmsCode
import org.junit.Assert.*
import org.junit.Test

class ForwardedSmsTest {
    @Test fun forwardedCodeMustAppearInTheForwardedMessage() {
        assertNotNull(ForwardedSmsClip.from("Use 482913 as Microsoft account security code", "Microsoft", "482913", 10))
        assertNotNull(ForwardedSmsClip.from("Your login code: 123-456", "Bank", "123456", 10))
        assertNull(ForwardedSmsClip.from("Use 482913 as Microsoft account security code", "Microsoft", "999999", 10))
        assertNull(ForwardedSmsClip.from("Use 12 as code", "x", "12", 10))
    }

    @Test fun providersApplyTheirOwnSenderChecksToForwardedTexts() {
        val microsoft = ForwardedSmsClip.from("Use 482913 as Microsoft account verification code", "Microsoft", "482913", 10)!!
        assertEquals("482913", LemidaSms.code(microsoft.body, microsoft.sender))
        val other = ForwardedSmsClip.from("Your verification code is 482913", "Some shop", "482913", 10)!!
        assertNull(LemidaSms.code(other.body, other.sender))
        assertNull(lockerimSmsCode(other.body, other.sender))
        assertNull(inbarAutomaticSmsCode(other.body, other.sender))
        val lockerim = ForwardedSmsClip.from("קוד האימות שלך ללוקרים: 4821", "Lockerim", "4821", 10)!!
        assertEquals("4821", lockerimSmsCode(lockerim.body, lockerim.sender))
    }

    @Test fun onlyTextsForwardedAfterTheRequestAreDeliveredOnce() {
        fun text(code: String, at: Long) = ForwardedSmsClip.from("Use $code as Microsoft verification code", "Microsoft", code, at)!!
        val delivered = DeliveredCodes()
        assertFalse(delivered.accept(text("482913", 900), since = 1_000))
        assertTrue(delivered.accept(text("482913", 1_200), since = 1_000))
        // The same text again: directly from Seamless and then through the clipboard.
        assertFalse(delivered.accept(text("482913", 1_350), since = 1_000))
        assertTrue(delivered.accept(text("771204", 1_400), since = 1_000))
    }

    @Test fun clipboardTimeIsConvertedToTheSignInsClock() {
        val wall = 1_790_000_000_000L
        assertEquals(80_000L, ForwardedSmsClip.receivedAt(wall - 20_000, wall, 100_000))
        assertEquals(100_000L, ForwardedSmsClip.receivedAt(wall + 5, wall, 100_000)) // clock moved back
        // A code left from before the sign-in is not taken for the new one.
        assertFalse(DeliveredCodes().accept(ForwardedSmsClip.from("Microsoft code 482913", "Microsoft", "482913",
            ForwardedSmsClip.receivedAt(wall - 20_000, wall, 100_000))!!, since = 90_000))
    }
}
