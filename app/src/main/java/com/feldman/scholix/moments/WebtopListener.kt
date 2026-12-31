package com.feldman.scholix.moments

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.os.Process
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import java.util.concurrent.Executors

/**
 * Reads the Webtop app's notifications, and no other app's, once the user gives Scholix notification access.
 * Each one starts a look at Webtop. When the launcher has taken a card about it, the notification goes away.
 */
class WebtopListener : NotificationListenerService() {
    override fun onListenerConnected() {
        connected = this
        // Whatever arrived before, and the copy that later looks are compared with.
        if (LauncherCards.available(this) && (notes().isNotEmpty() || !WebtopMoments.hasBaseline(this))) {
            executor.execute {
                val uncovered = notes().filterNot { WebtopMoments.clearIfCovered(applicationContext, it) }
                if (uncovered.isNotEmpty() || !WebtopMoments.hasBaseline(applicationContext)) {
                    WebtopMoments.requestCheck(applicationContext, "notification")
                }
            }
        }
    }

    override fun onListenerDisconnected() { connected = null }

    override fun onDestroy() {
        connected = null
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!isWebtop(sbn) || !LauncherCards.available(this)) return
        val note = toNote(sbn)
        executor.execute {
            if (!WebtopMoments.clearIfCovered(applicationContext, note)) {
                WebtopMoments.requestCheck(applicationContext, "notification")
            }
        }
    }

    companion object {
        @Volatile private var connected: WebtopListener? = null
        private val executor = Executors.newSingleThreadExecutor()

        fun allowed(context: Context) = context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)

        fun component(context: Context) = ComponentName(context, WebtopListener::class.java)

        private fun isWebtop(sbn: StatusBarNotification) = sbn.packageName == WebtopMoments.WEBTOP_PACKAGE &&
            sbn.user == Process.myUserHandle() && sbn.isClearable && sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0

        private fun toNote(sbn: StatusBarNotification): WebtopNote {
            val extras = sbn.notification.extras
            return WebtopNote(sbn.key, extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty(),
                (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty(),
                sbn.postTime)
        }

        /** The Webtop notifications showing now. */
        fun notes(): List<WebtopNote> = runCatching { connected?.activeNotifications.orEmpty() }.getOrDefault(emptyArray()).filter(::isWebtop).map(::toNote)

        /** Clears these if they still say the same: Webtop may have reused one for newer news. */
        fun clear(notes: Collection<WebtopNote>) {
            val now = notes()
            notes.filter { it in now }.forEach { runCatching { connected?.cancelNotification(it.key) } }
        }
    }
}
