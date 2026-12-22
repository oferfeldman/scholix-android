package com.feldman.scholix.sms

import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Two-app check, with no Scholix window open. Needs Seamless 0.6.35+ and a rooted emulator; run it with
 * `-e directCodes true` while tools send the broadcast first as the shell (refused) and then as Seamless.
 */
class DirectCodeDeliveryTest {
    @Test fun aCodeFromSeamlessArrivesWithoutFocusAndOthersAreRefused() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("directCodes") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals(true, ForwardedSmsWatcher.direct(context))
        val received = LinkedBlockingQueue<ForwardedSms>()
        val watcher = ForwardedSmsWatcher(context) { received += it }
        InstrumentationRegistry.getInstrumentation().runOnMainSync { watcher.start(SystemClock.elapsedRealtime()) }
        try {
            // The shell's 111111 is sent first; only Seamless's code may come through.
            assertEquals("482913", received.poll(40, TimeUnit.SECONDS)?.code)
            assertEquals(null, received.poll(3, TimeUnit.SECONDS))
        } finally { watcher.stop() }
    }
}
