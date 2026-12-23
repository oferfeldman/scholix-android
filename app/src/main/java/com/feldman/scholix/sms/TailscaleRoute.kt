package com.feldman.scholix.sms

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/**
 * Codes from the user's phone reach a tablet over the computer's hub or over Tailscale. With Tailscale off
 * and the computer away, a code has no way in. So Tailscale is turned on while a sign-in waits for a code,
 * and off again afterwards if it was Scholix that turned it on: nothing is left running for it.
 * It uses Tailscale's own switch for other apps, and never touches a VPN that is already on.
 */
internal class TailscaleRoute(private val needed: () -> Boolean, private val switch: (on: Boolean) -> Unit) {
    private var waiting = 0
    private var turnedOn = false

    @Synchronized fun acquire() {
        if (waiting++ > 0 || !needed()) return
        turnedOn = true
        switch(true)
    }

    @Synchronized fun release() {
        if (waiting == 0 || --waiting > 0 || !turnedOn) return
        turnedOn = false
        switch(false)
    }

    companion object {
        private const val TAILSCALE = "com.tailscale.ipn"
        @Volatile private var shared: TailscaleRoute? = null

        fun of(context: Context): TailscaleRoute = shared ?: synchronized(this) {
            shared ?: context.applicationContext.let { app ->
                TailscaleRoute({ needed(app) }, { on -> switch(app, on) }).also { shared = it }
            }
        }

        /** Only on a device without texts of its own, with a Seamless that hands codes over, and no VPN on. */
        private fun needed(context: Context): Boolean = runCatching {
            val packages = context.packageManager
            !packages.hasSystemFeature(PackageManager.FEATURE_TELEPHONY) && ForwardedSmsWatcher.direct(context) &&
                packages.getApplicationInfo(TAILSCALE, 0).enabled && !vpnOn(context)
        }.getOrDefault(false)

        @Suppress("DEPRECATION")
        private fun vpnOn(context: Context): Boolean {
            val connectivity = context.getSystemService(ConnectivityManager::class.java)
            return connectivity.allNetworks.any {
                connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
            }
        }

        private fun switch(context: Context, on: Boolean) {
            runCatching {
                context.sendBroadcast(Intent("$TAILSCALE.${if (on) "CONNECT_VPN" else "DISCONNECT_VPN"}")
                    .setClassName(TAILSCALE, "$TAILSCALE.IPNReceiver").addFlags(Intent.FLAG_RECEIVER_FOREGROUND))
            }
        }
    }
}
