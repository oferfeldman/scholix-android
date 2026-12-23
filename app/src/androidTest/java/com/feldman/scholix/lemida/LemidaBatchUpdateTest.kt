package com.feldman.scholix.lemida

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

/** An update asks for every course at once, and course by course when that fails. Synthetic answers only. */
class LemidaBatchUpdateTest {
    private class Site(val batches: Boolean) : LemidaTransport {
        val posts = mutableListOf<Int>()
        override suspend fun prepare() = Unit
        override suspend fun close() = Unit
        override suspend fun get(url: String) = """<body><a href="/login/logout.php">Logout</a>
            <script>M.cfg={"userId":42,"sesskey":"fixture"};</script></body>"""
        override suspend fun post(url: String, body: String): String {
            val calls = JSONArray(body); posts += calls.length()
            val answers = JSONArray()
            for (i in 0 until calls.length()) {
                val call = calls.getJSONObject(i)
                if (i == 1 && !batches) {
                    // Moodle does not go on after a failed call.
                    answers.put(JSONObject("""{"error":true,"exception":{"errorcode":"fixture"}}""")); break
                }
                val data: Any = when (call.getString("methodname")) {
                    "core_courseformat_get_state" -> call.getJSONObject("args").getInt("courseid").let { id ->
                        """{"cm":[{"name":"Work $id","url":"https://lemida.biu.ac.il/mod/assign/view.php?id=$id"}]}""" }
                    "core_calendar_get_action_events_by_timesort" -> JSONObject("""{"events":[]}""")
                    else -> JSONObject("""{"courses":[{"id":1,"fullname":"A"},{"id":2,"fullname":"B"},{"id":3,"fullname":"C"}],"nextoffset":3}""")
                }
                answers.put(JSONObject().put("error", false).put("data", data))
            }
            return answers.toString()
        }
    }
    private fun update(site: Site): List<Homework> = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "lemida_batch_test_${UUID.randomUUID()}"
        try {
            context.getSharedPreferences(name, Context.MODE_PRIVATE)
            LemidaRepository(context, name) { _, _, _ -> site }.run { sync(); cached() }
        } finally { context.deleteSharedPreferences(name) }
    }
    @Test fun allCoursesAreReadInOneRequest() {
        val site = Site(batches = true)
        assertEquals(listOf("1:assign:1", "2:assign:2", "3:assign:3"), update(site).map { it.id })
        assertEquals(listOf(1, 3, 1), site.posts)
    }
    @Test fun aFailedBatchIsReadCourseByCourse() {
        val site = Site(batches = false)
        assertEquals(listOf("1:assign:1", "2:assign:2", "3:assign:3"), update(site).map { it.id })
        assertEquals(listOf(1, 3, 1, 1, 1, 1), site.posts)
    }
}
