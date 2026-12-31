package com.feldman.scholix.moments

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import com.feldman.scholix.MainActivity
import com.feldman.scholix.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Publishing to Feldman Launcher's context cards (the launcher's `publish_card` call). */
object LauncherCards {
    const val LAUNCHER_PACKAGE = "com.feldman.launcher"
    private const val AUTHORITY = "com.feldman.launcher.context_suggestions"
    private const val TAG = "LauncherCards"

    /** The card provider exists and really belongs to the launcher (not an app claiming its name). */
    fun available(context: Context): Boolean = runCatching {
        context.packageManager.resolveContentProvider(AUTHORITY, 0)?.packageName == LAUNCHER_PACKAGE
    }.getOrDefault(false)

    /** Publish off the main thread. Returns the launcher's code (`ok`, `not_approved`, ...), or null when it is not there. */
    fun publish(context: Context, card: CardSpec): String? {
        if (!available(context)) return null
        val extras = Bundle().apply {
            putString("title", card.title.take(160))
            putString("subtitle", card.subtitle.take(240))
            putString("public_title", card.publicTitle.take(80))
            putInt("icon_res", when (card.page) {
                CardPage.GRADES -> R.drawable.ic_docs
                CardPage.SCHEDULE -> R.drawable.ic_schedule
                CardPage.ATTENDANCE -> R.drawable.ic_alarm
                CardPage.MESSAGES -> R.drawable.ic_message
                CardPage.HOMEWORK -> R.drawable.ic_docs
            })
            putLong("expires_at", card.expiresAt)
            putParcelable("action", openIntent(context, card))
            putBoolean("live", true)
            putBoolean("dismiss_on_open", card.dismissOnOpen)
            putString("content", card.content())
        }
        return try {
            val result = context.contentResolver.call(Uri.parse("content://$AUTHORITY"), "publish_card", card.id, extras)
            (result?.getString("code") ?: if (result?.getBoolean("accepted") == true) "ok" else "unknown").also {
                Log.i(TAG, "${card.id}: $it")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Launcher refused ${card.id}", e)
            null
        }
    }

    /** Opens the card's page in Scholix: the grades of that account, that schedule day, its attendance. */
    private fun openIntent(context: Context, card: CardSpec): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .setAction(CardLinks.ACTION)
            .setData(Uri.parse("scholix://card/${Uri.encode(card.id)}"))
            .putExtra(CardLinks.EXTRA_PAGE, card.page.name)
            .putExtra(CardLinks.EXTRA_PROVIDER, card.providerId)
            .putExtra(CardLinks.EXTRA_DATE, card.date)
            .putExtra(CardLinks.EXTRA_ITEM, card.item)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(context, card.id.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}

/** A card's request to open a page, handed from MainActivity's intent to the navigation. */
object CardLinks {
    const val ACTION = "com.feldman.scholix.action.OPEN_CARD"
    const val EXTRA_PAGE = "card_page"
    const val EXTRA_PROVIDER = "card_provider"
    const val EXTRA_DATE = "card_date"
    const val EXTRA_ITEM = "card_item"

    data class Request(val page: CardPage, val providerId: String, val date: String, val at: Long, val item: String = "")

    private val pendingRequest = MutableStateFlow<Request?>(null)
    val pending = pendingRequest.asStateFlow()
    private val pendingDay = MutableStateFlow<String?>(null)
    /** The date the schedule page should show next, set when a schedule card opens it. */
    val scheduleDate = pendingDay.asStateFlow()

    fun request(intent: Intent?) {
        if (intent?.action != ACTION) return
        val page = runCatching { CardPage.valueOf(intent.getStringExtra(EXTRA_PAGE).orEmpty()) }.getOrNull() ?: return
        val date = intent.getStringExtra(EXTRA_DATE).orEmpty().takeIf { Regex("""\d{4}-\d{2}-\d{2}""").matches(it) }.orEmpty()
        pendingRequest.value = Request(page, intent.getStringExtra(EXTRA_PROVIDER).orEmpty(), date, System.currentTimeMillis(),
            intent.getStringExtra(EXTRA_ITEM).orEmpty())
        if (page == CardPage.SCHEDULE && date.isNotEmpty()) pendingDay.value = date
    }

    fun consume(request: Request) { pendingRequest.compareAndSet(request, null) }
    fun consumeDay(date: String) { pendingDay.compareAndSet(date, null) }
}
