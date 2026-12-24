package com.feldman.scholix.lemida

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
@OptIn(ExperimentalCoroutinesApi::class)
class LemidaPdfRepositoryTest {
    private val pdf = LemidaPdf("Questions", "${LemidaParser.BASE}/pluginfile.php/1/questions.pdf")
    private val item = Homework("1", 1, "Course", "Homework", "assign", "", "")
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val preferences = "lemida_pdf_test_${UUID.randomUUID()}"
    private var user = "42"
    private var expired = false
    private var interrupted = false
    private var downloads = 0
    private var closed = false
    private var browsers = 0
    private var content = "%PDF-1.7\nsynthetic"
    private var lostInOpenBrowser = false
    private var output: File? = null
    private fun repo(keepBrowserMs: Long = 0): LemidaRepository {
        context.getSharedPreferences(preferences, Context.MODE_PRIVATE).edit().putString("user_id", "42")
            .putString("detail:42:1", HomeworkDetail("", "", emptyList(), "", pdfs = listOf(pdf)).json().toString()).commit()
        return LemidaRepository(context, preferences, keepBrowserMs) { _, _, _ -> browsers++; object : LemidaTransport {
            private var used = false
            override suspend fun prepare() = Unit
            override suspend fun get(url: String) = if (expired) "<body class='notloggedin'>Sign in</body>" else
                """<body><a href='/login/logout.php'>Logout</a><script>M.cfg={"userId":$user}</script></body>"""
            override suspend fun post(url: String, body: String) = error("No AJAX needed")
            override suspend fun downloadPdf(url: String, file: File) {
                if (used && lostInOpenBrowser) throw LemidaNavigated()
                used = true; downloads++; output = file; file.writeText(content)
                if (interrupted) throw IOException("Interrupted")
            }
            override suspend fun close() { closed = true }
        } }
    }
    @Before fun setMain() { Dispatchers.setMain(Dispatchers.Unconfined) }
    @After fun cleanup() { File(context.cacheDir, "lemida-files").deleteRecursively(); context.deleteSharedPreferences(preferences); Dispatchers.resetMain() }
    @Test fun sameAccountDownloadsPrivatePdfAndClosesBrowser() = runBlocking {
        val file = repo().openPdf(item, pdf)
        assertEquals("%PDF-1.7\nsynthetic", file.readText()); assertTrue(closed); assertEquals(1, downloads)
        assertTrue(file.canonicalPath.startsWith(context.cacheDir.canonicalPath))
    }
    private fun second(name: String = "more") = LemidaPdf("More", "${LemidaParser.BASE}/pluginfile.php/1/$name.pdf").also { more ->
        context.getSharedPreferences(preferences, Context.MODE_PRIVATE).edit()
            .putString("detail:42:1", HomeworkDetail("", "", emptyList(), "", pdfs = listOf(pdf, more)).json().toString()).commit()
    }
    @Test fun openingAgainUsesTheSavedCopyWithoutABrowser() = runBlocking {
        val repo = repo()
        val file = repo.openPdf(item, pdf)
        expired = true
        assertEquals(file, repo.openPdf(item, pdf)); assertEquals(1, downloads); assertEquals(1, browsers)
    }
    @Test fun savedCopyOfAnotherAccountIsNotOpened() = runBlocking {
        val repo = repo()
        val file = repo.openPdf(item, pdf)
        context.getSharedPreferences(preferences, Context.MODE_PRIVATE).edit().putString("user_id", "99")
            .putString("detail:99:1", HomeworkDetail("", "", emptyList(), "", pdfs = listOf(pdf)).json().toString()).commit()
        user = "99"
        assertNotEquals(file, repo.openPdf(item, pdf)); assertEquals(2, downloads); assertFalse(file.exists())
    }
    @Test fun nextFileUsesTheBrowserLeftOpen() = runBlocking {
        val repo = repo(60_000)
        repo.openPdf(item, pdf); assertFalse(closed)
        repo.openPdf(item, second()); assertEquals(2, downloads); assertEquals(1, browsers)
    }
    @Test fun openBrowserThatMovedOnIsReplacedByANewOne() = runBlocking {
        val repo = repo(60_000)
        repo.openPdf(item, pdf); lostInOpenBrowser = true
        repo.openPdf(item, second()); assertTrue(closed); assertEquals(2, browsers); assertFalse(repo.needsLogin())
    }
    @Test fun openBrowserIsClosedAfterAWhile() = runBlocking {
        repo(50).openPdf(item, pdf); assertFalse(closed)
        kotlinx.coroutines.withTimeout(5_000) { while (!closed) kotlinx.coroutines.delay(20) }
    }
    @Test fun oldCopyIsCheckedAndReplacedOnlyWhenItChanged() = runBlocking {
        val repo = repo()
        val file = repo.openPdf(item, pdf)
        assertNull(repo.newerFile(pdf.url, file)); assertEquals(1, downloads)
        file.setLastModified(System.currentTimeMillis() - 2 * LemidaFiles.CHECK_AFTER_MS)
        assertNull(repo.newerFile(pdf.url, file)); assertEquals(2, downloads)
        file.setLastModified(System.currentTimeMillis() - 2 * LemidaFiles.CHECK_AFTER_MS)
        content = "%PDF-1.7\ncorrected"
        val newer = repo.newerFile(pdf.url, file)!!
        assertEquals(content, newer.readText()); assertEquals(newer, repo.openPdf(item, pdf))
    }
    @Test fun fileThatIsNotAPdfIsNotDownloadedTwice() = runBlocking {
        content = "PK slides"
        val repo = repo()
        // The refusal is remembered for the whole run, so this uses an address of its own.
        val slides = second("slides")
        repeat(2) { try { repo.openPdf(item, slides); fail("Must refuse") } catch (_: LemidaNotPdf) { } }
        assertEquals(1, downloads); assertFalse(repo.needsLogin())
    }
    @Test fun changedAccountCannotDownloadThePreviousAccountsAttachment() = runBlocking {
        user = "99"
        try { repo().openPdf(item, pdf); fail("Must reject another account") } catch (_: IllegalStateException) { }
        assertEquals(0, downloads); assertTrue(closed)
    }
    @Test fun expiredHomepageRequiresSignInAndDoesNotDownload() = runBlocking {
        expired = true
        val repo = repo()
        try { repo.openPdf(item, pdf); fail("Must require sign-in") } catch (_: LemidaSessionExpired) { }
        assertTrue(repo.needsLogin()); assertEquals(0, downloads); assertTrue(closed)
    }
    @Test fun interruptedDownloadIsRemovedAndCachedHomeworkIsRetained() = runBlocking {
        interrupted = true
        val repo = repo()
        try { repo.openPdf(item, pdf); fail("Must report interruption") } catch (_: IOException) { }
        assertFalse(output!!.exists()); assertEquals(listOf(pdf), repo.cachedDetail(item)!!.pdfs); assertTrue(closed)
    }
}
