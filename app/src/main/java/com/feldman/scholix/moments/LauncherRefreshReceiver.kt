package com.feldman.scholix.moments

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Feldman Launcher's "refresh your cards" broadcast. Anyone can send it, so it is only a hint: it
 * never returns anything, it is ignored unless the real launcher is installed, and a notification
 * hint only asks for one rate-limited look at Webtop (WebtopMoments.requestCheck).
 */
class LauncherRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        if (intent.getStringExtra("launcher_package") != LauncherCards.LAUNCHER_PACKAGE) return
        val app = context.applicationContext
        if (!LauncherCards.available(app)) return
        when (intent.getStringExtra("reason")) {
            "notification" -> if (intent.getStringExtra("notification_package") == WebtopMoments.WEBTOP_PACKAGE)
                WebtopMoments.requestCheck(app, "notification")
            "startup", "unlock", "approval" -> WebtopMoments.requestRepublish(app)
        }
    }

    companion object {
        const val ACTION = "com.feldman.launcher.action.REFRESH_CONTEXT_CARDS"
    }
}
