package com.feldman.scholix.moments

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.feldman.scholix.api.PlatformStorage
import com.feldman.scholix.api.platforms.DemoPlatform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Debug builds only: changes the demo account's invented grades, schedule and attendance, then runs
 * the same look-and-publish code a Webtop notification runs. See docs/launcher-cards.md.
 *
 *   adb shell am broadcast -n com.feldman.scholix/.moments.DebugMomentsReceiver --es change reset
 *   adb shell am broadcast -n com.feldman.scholix/.moments.DebugMomentsReceiver --es change grades
 *
 * `change`: reset (adds the demo account if missing and saves a baseline), grades, schedule,
 * attendance, messages, all, republish. The result line lists each published card and the launcher's code.
 */
class DebugMomentsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val change = intent.getStringExtra("change") ?: "all"
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            val summary = try {
                run(app, change)
            } catch (e: Exception) {
                "error: $e"
            }
            pending.resultCode = 1
            pending.resultData = summary
            pending.finish()
        }
    }

    private suspend fun run(context: Context, change: String): String {
        val prefs = WebtopMoments.prefs(context)
        var demo = PlatformStorage.loadPlatforms(context).firstOrNull { it is DemoPlatform }
        if (change == "republish") return describe(WebtopMoments.republish(context))
        if (change == "reset") {
            if (demo == null) {
                demo = DemoPlatform()
                PlatformStorage.addPlatform(context, demo)
            }
            prefs.edit().remove("demo_changes").apply()
            WebtopMoments.forget(context, demo.id)
            WebtopMoments.check(context, demo.id)
            return "baseline saved for demo ${demo.id}; launcher ${if (LauncherCards.available(context)) "found" else "missing"}"
        }
        demo ?: return "no demo account: send change=reset first"
        val add = if (change == "all") setOf("grades", "schedule", "attendance", "messages") else setOf(change)
        require(add.all { it in setOf("grades", "schedule", "attendance", "messages") }) { "unknown change '$change'" }
        prefs.edit().putStringSet("demo_changes", prefs.getStringSet("demo_changes", emptySet()).orEmpty() + add).apply()
        return describe(WebtopMoments.check(context, demo.id))
    }

    private fun describe(results: List<Pair<CardSpec, String?>>) =
        if (results.isEmpty()) "no changes (send change=reset to start over)"
        else results.joinToString("; ") { (card, code) -> "${card.id} \"${card.title}\" -> ${code ?: "launcher missing"}" }
}
