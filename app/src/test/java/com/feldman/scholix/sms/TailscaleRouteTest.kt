package com.feldman.scholix.sms

import org.junit.Assert.assertEquals
import org.junit.Test

class TailscaleRouteTest {
    private val switched = mutableListOf<Boolean>()

    @Test fun itIsOnOnlyWhileSomethingWaitsForACode() {
        val route = TailscaleRoute({ true }) { switched += it }
        route.acquire(); route.acquire()
        assertEquals(listOf(true), switched)
        route.release()
        assertEquals("the other sign-in still waits", listOf(true), switched)
        route.release(); route.release()
        assertEquals(listOf(true, false), switched)
        route.acquire()
        assertEquals("an extra release is not counted", listOf(true, false, true), switched)
    }

    @Test fun aVpnThatWasAlreadyOnIsLeftAlone() {
        val route = TailscaleRoute({ false }) { switched += it }
        route.acquire(); route.release()
        assertEquals(emptyList<Boolean>(), switched)
    }
}
