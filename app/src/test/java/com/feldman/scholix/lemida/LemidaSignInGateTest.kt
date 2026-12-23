package com.feldman.scholix.lemida

import org.junit.Assert.*
import org.junit.Test

class LemidaSignInGateTest {
    private val minute = 60_000L
    @Test fun backgroundWaitsFifteenMinutesAfterAnyText() {
        assertTrue(LemidaSignInStore.smsAllowed(1_000_000, 0, 0, interactive = false))
        assertFalse(LemidaSignInStore.smsAllowed(1_000_000 + 14 * minute, 1_000_000, 0, interactive = false))
        assertTrue(LemidaSignInStore.smsAllowed(1_000_000 + 15 * minute, 1_000_000, 0, interactive = false))
    }
    @Test fun backgroundTextNeverBlocksTheVisibleSignIn() {
        assertTrue(LemidaSignInStore.smsAllowed(1_000_000 + 1, 1_000_000, 0, interactive = true))
    }
    @Test fun visibleSignInWaitsAMinuteAfterItsOwnText() {
        assertFalse(LemidaSignInStore.smsAllowed(1_000_000 + 30_000, 1_000_000, 1_000_000, interactive = true))
        assertTrue(LemidaSignInStore.smsAllowed(1_000_000 + minute, 1_000_000, 1_000_000, interactive = true))
    }
    @Test fun clockGoingBackwardsIsTreatedAsRecent() {
        assertFalse(LemidaSignInStore.smsAllowed(500_000, 1_000_000, 0, interactive = false))
        assertFalse(LemidaSignInStore.smsAllowed(500_000, 1_000_000, 1_000_000, interactive = true))
    }
    @Test fun android17WithholdsCodesOnlyForAppsTargetingIt() {
        assertTrue(LemidaBackgroundSignIn.otpWithheld(37, 37))
        assertFalse(LemidaBackgroundSignIn.otpWithheld(36, 37))
        assertFalse(LemidaBackgroundSignIn.otpWithheld(37, 36))
    }
    @Test fun aRunningSignInIsNotShownAsOneToMake() {
        assertTrue(signingIn(syncing = true, updated = 42, needsLogin = true))
        assertTrue(signingIn(syncing = true, updated = 0, needsLogin = false))
        assertFalse(signingIn(syncing = false, updated = 42, needsLogin = true))
        assertFalse(signingIn(syncing = true, updated = 42, needsLogin = false))
    }
}
