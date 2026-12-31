package com.feldman.scholix.api.platforms

import android.content.Context
import android.content.Intent.createChooser
import android.os.Environment
import android.util.Log
import com.feldman.scholix.api.LoginField
import com.feldman.scholix.api.LoginFields
import com.feldman.scholix.api.Platform
import com.feldman.scholix.api.UnsafeOkHttpClient
import com.feldman.scholix.api.Type
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.Year
import java.time.format.DateTimeFormatter
import java.util.*
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class WebtopPlatform(
    client: OkHttpClient = UnsafeOkHttpClient.getUnsafeOkHttpClient().newBuilder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .build()
) : Platform {
    // Webtop's firewall blocks OkHttp's own User-Agent; see WebtopHttp.
    private val _client: OkHttpClient = with(WebtopHttp) { client.withWebtopIdentity() }
    override var platformDisplayName: String = "WebtopPlatform"

    private val loginFields = LoginFields()
        .addField(
            id = "username",
            type = Type.Username,
            getter = { it.getUsername() },
            setter = { platform, value -> platform.setUsername(value ?: "") }
        )
        .addField(
            id = "password",
            type = Type.Password,
            getter = { it.getPassword() },
            setter = { platform, value -> platform.setPassword(value ?: "") }
        )
    private var username: String? = null
    private var password: String? = null
    var studentName: String? = null
    var studentId: String? = null
    var studentClass: String? = null
    var studentInstitution: String? = null
    var userStudentId: String? = null
    var userType: Int? = null
    var schoolName: String? = null
    var loginMethod: String? = null
    var loginError: String? = null
        private set

    /**
     * The WebView profile that holds this account's Webtop sign-in, when it signed in on Webtop's
     * own page inside Scholix. Webtop keeps its "remember me" there, as its Android app does.
     */
    var browserProfile: String? = null

    /** The device ID Scholix gave Webtop's page for this account, in place of the app's push token. */
    var deviceId: String? = null

    private var _cookies: String? = null
    val cookies: String? get() = _cookies
    @Volatile
    private var cachedShotefKey: String? = null
    @Volatile
    private var cachedShotefDays: JSONArray? = null
    @Volatile
    private var cachedShotefTime: Long = 0

    data class PupilCardSettings(
        val divisions: Map<String, Int>,
        val encryptedStudentId: String?,
        val currentStudyYear: Int?
    )
    @Volatile
    private var cachedPupilCardSettings: MutableMap<Int, PupilCardSettings> = mutableMapOf()
    private var cachedPupilCardSettingsTime: Long = 0
    internal val messageAttachments = WebtopAttachmentDownload(cookie = { _cookies.orEmpty() },
        client = with(WebtopHttp) { OkHttpClient().withWebtopIdentity() })
    val mailbox: WebtopMailbox = WebtopMailbox(
        cookie = { _cookies ?: "" },
        refreshSession = { refreshCookies() },
        client = _client
    )

    fun withId(newId: String): WebtopPlatform = apply { id = newId }

    fun isMoe(): Boolean =
        loginMethod == "moe" || (loginMethod.isNullOrBlank() && (username?.any { it.isLetter() } == true || !userStudentId.isNullOrBlank()))

    fun needsInteractiveRelogin(): Boolean =
        isMoe() && !loggedIn && (!username.isNullOrBlank() || password.isNullOrBlank())

    /** Signed in on Webtop's own page with no credentials saved in Scholix: only that page renews it. */
    fun signsInOnWebtopOnly(): Boolean = loginMethod == BROWSER_LOGIN

    override val canRestoreSession: Boolean
        get() = if (isMoe()) password.isNullOrBlank() && !username.isNullOrBlank()
        else !studentId.isNullOrBlank()

    /**
     * Takes over a sign-in that Webtop's own page completed inside Scholix: [data] is the `data` of
     * the page's sign-in response and [cookieHeader] the page's cookies for the Webtop server.
     * Saved credentials keep renewing the session the way they did before; an account with none is
     * renewed by the page's own "remember me".
     */
    fun adoptBrowserLogin(data: JSONObject, cookieHeader: String, viaMoe: Boolean): Boolean {
        if (!WEB_TOKEN.containsMatchIn(cookieHeader)) {
            loginError = "Webtop signed in, but did not start a session. Try again."
            return false
        }
        // Saved credentials are only reused for the route they belong to; otherwise a later renewal
        // would send Ministry credentials to Webtop's password sign-in, or the reverse.
        val method = when {
            signsInOnWebtopOnly() -> BROWSER_LOGIN
            viaMoe && isMoe() && !username.isNullOrBlank() -> "moe"
            !viaMoe && !isMoe() && !username.isNullOrBlank() && !password.isNullOrBlank() -> "password"
            else -> BROWSER_LOGIN
        }
        return adoptLoginData(data, cookieHeader, method)
    }

    /**
     * Takes over only the cookies of a Webtop page that was still signed in to this account, so
     * there was no sign-in response to read. The saved profile stays as it is.
     */
    fun adoptBrowserCookies(cookieHeader: String): Boolean {
        if (studentId.isNullOrBlank() || !WEB_TOKEN.containsMatchIn(cookieHeader)) return false
        _cookies = cookieHeader
        cachedShotefKey = null
        cachedPupilCardSettings.clear()
        cachedShotefDays = null
        loginError = null
        loggedIn = true
        return true
    }

    fun adoptSession(key: String): Boolean {
        val payload = JSONObject()
            .put("rememberMe", false)
            .put("key", key)
            .put("UniqueId", UUID.randomUUID().toString())
            .put("deviceDataJson", "{\"isMobile\":false,\"isTablet\":false,\"isDesktop\":true}")

        val request = Request.Builder()
            .url("https://webtopserver.smartschool.co.il/server/api/user/LoginMoe")
            .header("Origin", "https://webtop.smartschool.co.il")
            .header("Referer", "https://webtop.smartschool.co.il/")
            .header("language", "he")
            .header("rememberMe", "0")
            .header("X-XSRF-TOKEN", "")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        return try {
            _client.newCall(request).execute().use { response ->
                val body = response.body.string()
                val jsonResponse = JSONObject(body)
                if (!jsonResponse.optBoolean("status", false)) return false
                val data = jsonResponse.optJSONObject("data") ?: return false
                studentId = data.optString("userId")
                studentClass = "${data.optString("classCode")}|${data.opt("classNumber")}"
                studentInstitution = data.optString("institutionCode")
                studentName = "${data.optString("firstName")} ${data.optString("lastName")}".trim()
                userStudentId = data.optString("studentId").ifEmpty { null }
                userType = if (data.has("userType") && !data.isNull("userType")) data.optInt("userType") else null
                schoolName = data.optString("institutionName").ifEmpty { null }
                loginMethod = "moe"
                _cookies = response.headers("Set-Cookie").joinToString("; ")
                cachedShotefKey = null
                cachedPupilCardSettings.clear()
                cachedShotefDays = null
                loggedIn = true
                true
            }
        } catch (e: Exception) {
            Log.e("WebtopPlatform", "Failed to adopt MOE session", e)
            false
        }
    }
    override var editing: Boolean = false
    override var loggedIn: Boolean = false
    private val _courses: ArrayList<JSONObject> = ArrayList()
    private val inputFormatter = DateTimeFormatter.ofPattern("yyyy-M-d['T'HH:mm:ss]")
    private val outputFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy")
    override var id: String = generateId()
        private set

    override val suportsGrades: Boolean = true
    override val supportsSchedule: Boolean = true
    override val supportsAttendance: Boolean = true


    init {
        if (id.isBlank()) {
            id = generateId()
        }
    }

    constructor(loginFields: LoginFields) : this() {
        val username = loginFields.getValueByType(Type.Username)
        val password = loginFields.getValueByType(Type.Password)
        val loginSuccess = login(username ?: "", password ?: "")

        Log.d("WebtopPlatform", "success: $loginSuccess")
        if (username != null && password != null && loginSuccess) {
            this.username = username
            this.password = password
            loggedIn = true

            // Add single course entry (grades fetched lazily)
            _courses.add(
                JSONObject()
                    .put("name", "Webtop")
                    .put("courseKey", "Webtop")
                    .put("platformId", id)
                    .put("index", 0)
                    .put("semester", getCurrentSemester())
                    .put("semesterPicker", true)
                    .put("year", Year.now().value)
            )
        } else {
            Log.e("WebtopPlatform", "Missing username or password in LoginFields")
        }
    }


    /** Perform login once, keep cookies */
    private fun login(username: String, password: String): Boolean {
        loginError = null
        val u = username
        val p = password
        if (u.isNullOrBlank() || p.isNullOrBlank()) {
            Log.w("WebtopPlatform", "Cannot refresh cookies: credentials missing")
            loggedIn = false
            loginError = if (signsInOnWebtopOnly()) WEBTOP_SESSION_ENDED
                else "Enter your Webtop username and password. Ministry credentials use the Education Ministry sign-in option."
            return false
        }

        return try {
            val loginData = JSONObject()
                .put("Data", encrypt(username + "0"))
                .put("UserName", username)
                .put("Password", password)
                .put("deviceDataJson", "{\"isMobile\":true,\"os\":\"Android\",\"browser\":\"Chrome\",\"cookies\":true}")

            val request = Request.Builder()
                .url("https://webtopserver.smartschool.co.il/server/api/user/LoginByUserNameAndPassword")
                .header("language", "he")
                .header("rememberMe", "0")
                .post(loginData.toString()
                    .toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            _client.newCall(request).execute().use { response ->
                val body = response.body.string()
                if (body.trimStart().startsWith("<")) {
                    // A page instead of a result. With 403 it is Webtop's firewall, and the request
                    // never reached the sign-in at all.
                    loggedIn = false
                    loginError = (if (response.code == 403) "Webtop blocked this sign-in request."
                        else "Webtop answered the sign-in with a web page instead of a result.") + " $SIGN_IN_ON_WEBTOP_HINT"
                    Log.w("WebtopPlatform", "Webtop sign-in returned HTML (HTTP ${response.code})")
                    return false
                }
                if (!response.isSuccessful || body.isEmpty()) {
                    loginError = "Webtop sign-in is temporarily unavailable (HTTP ${response.code}). Try again later."
                    Log.e("WebtopPlatform", "Login failed: HTTP ${response.code}")
                    return false
                }
                val jsonResponse = JSONObject(body)
                if (!jsonResponse.optBoolean("status")) {
                    loginError = passwordLoginProblem(jsonResponse.optString("errorDescription"))
                    return false
                }
                val data = jsonResponse.optJSONObject("data")
                if (jsonResponse.optString("message") == "get2FA" || data?.optBoolean("mustChangePassword") == true) {
                    loginError = "Webtop asks for a verification code or a new password. $SIGN_IN_ON_WEBTOP_HINT"
                    return false
                }
                if (data == null) {
                    loginError = "Webtop returned an incomplete sign-in response. $SIGN_IN_ON_WEBTOP_HINT"
                    return false
                }

                adoptPasswordLoginData(data, response.headers("Set-Cookie").joinToString("; "))
            }
        } catch (e: Exception) {
            loginError = if (e is IOException) "Could not reach Webtop. Check the connection and try again."
                else "Webtop returned an unexpected sign-in response. $SIGN_IN_ON_WEBTOP_HINT"
            Log.e("WebtopPlatform", "Login exception", e)
            false
        }
    }

    override fun getName(): String = studentName ?: ""
    override fun getUsername(): String = username ?: ""
    override fun getPassword(): String = password ?: ""

    override fun toString(): String =
        "WebtopPlatform(name=$studentName, institution=$studentInstitution, loggedIn=$loggedIn)"

    internal fun adoptPasswordLoginData(data: JSONObject, cookieHeader: String): Boolean =
        adoptLoginData(data, cookieHeader, "password")

    private fun adoptLoginData(data: JSONObject, cookieHeader: String, method: String): Boolean {
        val userId = data.optString("userId")
        if (userId.isBlank()) {
            loginError = "Webtop sign-in response did not include a user ID."
            return false
        }
        // Android getString coerces numeric IDs; the JVM org.json implementation does not.
        studentId = userId
        val classCode = data.optString("classCode")
        val classNumber = data.optString("classNumber")
        studentClass = if (classCode.isNotBlank() && classNumber.isNotBlank()) "$classCode|$classNumber" else null
        studentInstitution = data.optString("institutionCode").ifEmpty { null }
        studentName = "${data.optString("firstName")} ${data.optString("lastName")}".trim()
        userStudentId = data.optString("studentId").ifEmpty { null }
        userType = if (data.has("userType") && !data.isNull("userType")) data.optInt("userType") else null
        schoolName = data.optString("institutionName").ifEmpty { null }
        loginMethod = method
        loginError = null
        _cookies = cookieHeader
        cachedShotefKey = null
        cachedPupilCardSettings.clear()
        cachedShotefDays = null
        loggedIn = true
        return true
    }

    internal fun encrypt(data: String): String {
        val key = "01234567890000000150778345678901"
        // Current website encryptStringToServer: JSON string, raw AES key and fixed IV.
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key.toByteArray(StandardCharsets.UTF_8), "AES"),
            IvParameterSpec("6543210987654321".toByteArray(StandardCharsets.UTF_8)))
        return Base64.getEncoder().encodeToString(cipher.doFinal(JSONObject.quote(data).toByteArray(StandardCharsets.UTF_8)))
    }

    /** Return the single Webtop course, fetch grades only once */
    override fun getCourses(): ArrayList<JSONObject> = getCourses(fetchGrades = true)

    internal fun getCourses(fetchGrades: Boolean): ArrayList<JSONObject> {
        if (_courses.isEmpty()) {
            _courses.add(
                JSONObject()
                    .put("name", "Webtop")
                    .put("courseKey", "Webtop")
                    .put("platformId", id)
                    .put("index", 0)
                    .put("semester", getCurrentSemester())
                    .put("semesterPicker", true)
                    .put("year",
                        if (getCurrentSemester().equals("a", ignoreCase = true))
                            Year.now().value + 1
                        else
                            Year.now().value
                    )
            )
        }

        // Attach grades if not already present
        val course = _courses[0]
        if (fetchGrades && !course.has("grades")) {
            val semester = getCurrentSemester()
            val year = Year.now().value + if (semester == "a") 1 else 0
            val grades = getGrades(year = year, semester = semester)
            if (grades.optJSONObject(0)?.has("error") != true) {
                course.put("grades", grades).put("gradesYear", year).put("gradesSemester", semester)
            }
        }
        return _courses
    }


    @Throws(JSONException::class, IOException::class)
    override fun getGrades(course: String, year: Int?, semester: String?): JSONArray {
        Log.d("WebtopPlatform", "override getGrades(course: $course, year: $year, semester: $semester) called.")

        val currentYear = Year.now().value
        val resolvedSemester = semester?.lowercase() ?: getCurrentSemester()

        val correctYear = currentYear + if (resolvedSemester.equals("a", true)) 1 else 0
        val resolvedYear = year ?: correctYear

        return getGrades(year = resolvedYear, semester = resolvedSemester, retry = true)
    }



    @Synchronized
    fun fetchPupilCardSettings(year: Int, retry: Boolean = true): PupilCardSettings? {
        if (System.currentTimeMillis() - cachedPupilCardSettingsTime >= 60_000) {
            cachedPupilCardSettings.clear()
        }
        cachedPupilCardSettings[year]?.let { return it }
        try {
            val payload = JSONObject().put("id", year)
            val request = Request.Builder()
                .url("https://webtopserver.smartschool.co.il/server/api/PupilCard/GetSettingsList")
                .addHeader("Cookie", _cookies ?: "")
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            _client.newCall(request).execute().use { response ->
                if (response.code == 401 || response.code == 403) {
                    loggedIn = false
                    if (retry && refreshCookies()) return fetchPupilCardSettings(year, retry = false)
                    return null
                }
                if (!response.isSuccessful) {
                    Log.w("WebtopPlatform", "Failed to fetch GetSettingsList: ${response.code}")
                    return null
                }
                val body = response.body.string()
                val json = JSONObject(body)
                if (!json.optBoolean("status", true)) return null
                val data = json.optJSONObject("data") ?: return null

                val divisions = mutableMapOf<String, Int>()
                val divisionsList = data.optJSONArray("divisionsList")
                if (divisionsList != null) {
                    for (i in 0 until divisionsList.length()) {
                        val div = divisionsList.getJSONObject(i)
                        val divId = div.optInt("division_id")
                        val yearDiv = div.optInt("year_division")
                        val divName = div.optString("division_name", "")
                        if (yearDiv == 1 || divName.contains("א")) {
                            divisions["a"] = divId
                        } else if (yearDiv == 2 || divName.contains("ב")) {
                            divisions["b"] = divId
                        }
                    }
                }

                val children = data.optJSONArray("children")
                val encId = children?.optJSONObject(0)?.optString("id")?.takeIf { it.isNotBlank() }
                val currentStudyYear = data.optInt("currentStudyYear").takeIf { it > 0 }

                val settings = PupilCardSettings(divisions, encId, currentStudyYear)
                cachedPupilCardSettings[year] = settings
                cachedPupilCardSettingsTime = System.currentTimeMillis()
                loggedIn = true
                Log.d("WebtopPlatform", "Fetched PupilCard settings for year $year: divisions=$divisions, encId=${encId?.take(10)}..., currentStudyYear=$currentStudyYear")
                return settings
            }
        } catch (e: Exception) {
            Log.e("WebtopPlatform", "Error fetching PupilCard settings for year $year", e)
            return null
        }
    }

    /**
     * Student-specific weekly timetable used by Webtop's pupil-card page. The regular Shotef
     * timetable is class-scoped and may contain parallel groups; this endpoint is keyed by the
     * encrypted pupil id and is therefore suitable for resolving a student's actual group.
     */
    fun getPupilScheduleWeek(
        weekIndex: Int = 0,
        studyYear: Int? = null,
        retry: Boolean = true,
    ): JSONObject {
        val now = LocalDate.now()
        val fallbackStudyYear = if (now.monthValue >= 9) now.year + 1 else now.year
        val requestedYear = studyYear ?: fallbackStudyYear
        val settings = fetchPupilCardSettings(requestedYear)
        val resolvedYear = settings?.currentStudyYear?.takeIf { it > 0 } ?: requestedYear
        val encryptedStudentId = settings?.encryptedStudentId
            ?: studentId
            ?: return JSONObject().put("error", "login_failed")
        val classCode = studentClass
            ?.substringBefore('|')
            ?.trim()
            ?.toIntOrNull()
            ?: return JSONObject().put("error", "missing_class")
        val payload = JSONObject()
            .put("weekIndex", weekIndex)
            .put("viewType", 0)
            .put("studyYear", resolvedYear)
            .put("studentID", encryptedStudentId)
            .put("classCode", classCode)
            .put("moduleID", 10)

        return try {
            val request = Request.Builder()
                .url("https://webtopserver.smartschool.co.il/server/api/PupilCard/GetPupilScheduale")
                .addHeader("Cookie", _cookies ?: "")
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            _client.newCall(request).execute().use { response ->
                val body = response.body.string()
                if ((response.code == 401 || response.code == 403 || body.isBlank()) && retry) {
                    if (refreshCookies()) return getPupilScheduleWeek(weekIndex, resolvedYear, retry = false)
                    return JSONObject().put("error", "login_failed")
                }
                if (!response.isSuccessful) return JSONObject().put("error", "server_unreachable")
                JSONObject(body)
            }
        } catch (e: Exception) {
            Log.e("WebtopPlatform", "Failed to fetch pupil-card weekly schedule", e)
            JSONObject().put("error", "server_unreachable")
        }
    }

    /** The Events & Tests board used by Webtop's timetable page. */
    fun getEventsTestsBoard(
        selectedDate: LocalDate = LocalDate.now(),
        selectedView: Int = 3,
        loadFilters: Boolean = true,
        studyYear: Int? = null,
        retry: Boolean = true,
    ): JSONObject {
        val fallbackStudyYear = if (selectedDate.monthValue >= 9) selectedDate.year + 1 else selectedDate.year
        val requestedYear = studyYear ?: fallbackStudyYear
        val settings = fetchPupilCardSettings(requestedYear)
        val resolvedYear = settings?.currentStudyYear?.takeIf { it > 0 } ?: requestedYear
        val institution = studentInstitution?.toIntOrNull()
            ?: return JSONObject().put("error", "missing_institution")
        val selectedInstant = selectedDate
            .atStartOfDay(java.time.ZoneId.systemDefault())
            .toInstant()
            .toString()
        val payload = JSONObject()
            .put("institutionCode", institution)
            .put("selectedDate", selectedInstant)
            .put("selectedView", selectedView)
            .put("loadFilters", loadFilters)
            .put("studyYear", resolvedYear)

        return try {
            val request = Request.Builder()
                .url("https://webtopserver.smartschool.co.il/server/api/shotef/EventsTestsBoard")
                .addHeader("Cookie", _cookies ?: "")
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            _client.newCall(request).execute().use { response ->
                val body = response.body.string()
                if ((response.code == 401 || response.code == 403 || body.isBlank()) && retry) {
                    if (refreshCookies()) {
                        return getEventsTestsBoard(selectedDate, selectedView, loadFilters, resolvedYear, retry = false)
                    }
                    return JSONObject().put("error", "login_failed")
                }
                if (!response.isSuccessful) return JSONObject().put("error", "server_unreachable")
                JSONObject(body)
            }
        } catch (e: Exception) {
            Log.e("WebtopPlatform", "Failed to fetch Events & Tests board", e)
            JSONObject().put("error", "server_unreachable")
        }
    }

    private fun getGrades(year: Int, semester: String, retry: Boolean = true): JSONArray {
        Log.d("WebtopPlatform", "private getGrades(year: $year, semester: $semester, retry: $retry) called.")

        val grades = JSONArray()
        if (studentId == null) {
            grades.put(JSONObject().put("error", "login_failed"))
            return grades
        }

        try {
            val settings = fetchPupilCardSettings(year)
            val periodId = when (semester.lowercase()) {
                "a" -> settings?.divisions?.get("a") ?: 938
                "b" -> settings?.divisions?.get("b") ?: 939
                "ab" -> 0
                else -> throw IllegalArgumentException("Invalid semester")
            }
            val targetStudentId = settings?.encryptedStudentId ?: studentId

            val requestJson = JSONObject()
                .put("studyYear", year)
                .put("moduleID", 6)
                .put("periodID", periodId)
                .put("studentID", targetStudentId)

            val request = Request.Builder()
                .url("https://webtopserver.smartschool.co.il/server/api/PupilCard/GetPupilGrades")
                .addHeader("Cookie", _cookies ?: "")
                .post(
                    requestJson.toString()
                        .toRequestBody("application/json; charset=utf-8".toMediaType())
                )
                .build()

            _client.newCall(request).execute().use { response ->
                val body = response.body.string()

                // Unauthorized — try refresh once
                if ((response.code == 401 || response.code == 403)) {
                    if (retry && refreshCookies()) {
                        Log.d("WebtopPlatform", "Retrying grades after cookie refresh")
                        return getGrades(year, semester, retry = false)
                    }
                    Log.w("WebtopPlatform", "Login/session expired; returning login_failed error")
                    return JSONArray().put(JSONObject().put("error", "login_failed"))
                }

                // Unsuccessful or empty body
                if (!response.isSuccessful || body.isEmpty()) {
                    Log.w("WebtopPlatform", "Server unreachable or bad response: ${response.code}")
                    return JSONArray().put(JSONObject().put("error", "server_unreachable"))
                }

                val json = JSONObject(body)
                val data = json.optJSONArray("data")
                if (data == null) {
                    Log.w("WebtopPlatform", "No data array in response body")
                    return JSONArray().put(JSONObject().put("error", "unknown_error"))
                }

                for (i in 0 until data.length()) {
                    val g = data.optJSONObject(i) ?: continue
                    grades.put(
                        JSONObject()
                            .put("subject", g.optString("subject", "Unknown Subject"))
                            .put("name", g.optString("title", "Untitled"))
                            .put("grade", g.optString("grade", "N/A"))
                            .put("date", g.optString("date", "N/A"))
                    )
                }
            }

        } catch (io: IOException) {
            Log.e("WebtopPlatform", "Server unreachable (IOException)", io)
            return JSONArray().put(JSONObject().put("error", "server_unreachable"))
        } catch (e: Exception) {
            Log.e("WebtopPlatform", "Failed to fetch grades (Exception)", e)
            return JSONArray().put(JSONObject().put("error", "unknown_error"))
        }

        Log.i("WebtopPlatform", "Grades loaded successfully (${grades.length()} items)")
        return grades
    }




    override fun getSubjectList(): List<String> {
        Log.d("WebtopPlatform", "override getSubjectList() called.")

        val subjects = mutableSetOf<String>()

        try {
            // Prepare request payload (same as getSchedule)
            val payload = JSONObject()
                .put("institutionCode", studentInstitution)
                .put("selectedValue", studentClass)
                .put("typeView", 1)

            val request = Request.Builder()
                .url("https://webtopserver.smartschool.co.il/server/api/shotef/ShotefSchedualeData")
                .addHeader("Cookie", _cookies ?: "")
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            _client.newCall(request).execute().use { response ->
                val body = response.body.string()
                if (!response.isSuccessful || body.isEmpty()) {
                    Log.w("WebtopPlatform", "Failed to load full schedule for subject list")
                    return subjects.toList()
                }

                val json = JSONObject(body)
                val days = json.optJSONArray("data") ?: JSONArray()

                // Iterate over all days in the schedule
                for (i in 0 until days.length()) {
                    val day = days.optJSONObject(i) ?: continue
                    val hoursData = day.optJSONArray("hoursData") ?: continue

                    // Each hour may contain a list of scheduled lessons
                    for (j in 0 until hoursData.length()) {
                        val hour = hoursData.optJSONObject(j) ?: continue

                        // "scheduale" array sometimes spelled incorrectly in the API
                        val lessons = when {
                            hour.has("scheduale") -> hour.optJSONArray("scheduale")
                            hour.has("schedule") -> hour.optJSONArray("schedule")
                            else -> null
                        } ?: continue

                        for (k in 0 until lessons.length()) {
                            val lesson = lessons.optJSONObject(k) ?: continue
                            val subject = cleanSubject(lesson.optString("subject", ""))
                            if (subject.isNotBlank()) {
                                subjects.add(subject)
                            }
                        }
                    }
                }
            }

        } catch (e: Exception) {
            Log.e("WebtopPlatform", "Failed to fetch subject list", e)
        }

        return subjects.sorted()
    }


    override fun getSchedule(dayIndex: Int, institutionCode: Int?, selectedValue: String?): JSONObject {
        return getSchedule(dayIndex, institutionCode, selectedValue, retry = true)
    }

    private fun getSchedule(dayIndex: Int, institutionCode: Int?, selectedValue: String?, retry: Boolean): JSONObject {
        Log.d("WebtopPlatform", "override getSchedule(dayIndex: $dayIndex, institutionCode $institutionCode, selectedValue $selectedValue) called.")

        if (dayIndex < 0) return JSONObject()
        // Shotef returns HTTP 200 with empty lessons for an expired session.
        val today = LocalDate.now()
        val studyYear = if (today.monthValue >= 9) today.year + 1 else today.year
        if (fetchPupilCardSettings(studyYear) == null) {
            return JSONObject().put("error", if (loggedIn) "server_unreachable" else "login_failed")
        }
        val institution = institutionCode ?: studentInstitution
        val classCode = selectedValue?.takeIf { it.isNotBlank() } ?: studentClass

        val schedule = JSONObject()
        if (dayIndex < 0) return schedule

        try {
            val cacheKey = "$institution|$classCode"
            val now = System.currentTimeMillis()
            val days: JSONArray = if (cachedShotefKey == cacheKey &&
                now - cachedShotefTime < 60_000 &&
                cachedShotefDays != null
            ) {
                cachedShotefDays!!
            } else {
                val payload = JSONObject()
                    .put("institutionCode", institution)
                    .put("selectedValue", classCode)
                    .put("typeView", 1)

                Log.d("WebtopPlatform", "Requesting schedule for class=$classCode, inst=$institution, day=$dayIndex")

                val request = Request.Builder()
                    .url("https://webtopserver.smartschool.co.il/server/api/shotef/ShotefSchedualeData")
                    .addHeader("Cookie", _cookies ?: "")
                    .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()

                _client.newCall(request).execute().use { response ->
                    val body = response.body.string()
                    Log.v("WebtopPlatform", "Schedule body (len=${body.length}): $body")

                    if (response.code == 401 || response.code == 403) {
                        Log.d("WebtopPlatform", "Schedule fetch unauthorized → refreshing cookies")
                        if (retry && refreshCookies()) {
                            // Retry once with same parameters after refreshing cookies
                            return getSchedule(dayIndex, institutionCode, classCode, retry = false)
                        }
                        loggedIn = false
                        return JSONObject().put("error", "login_failed")
                    }

                    if (!response.isSuccessful || body.isBlank()) {
                        return JSONObject().put("error", "server_unreachable")
                    }

                    val json = JSONObject(body)
                    val fetchedDays = json.optJSONArray("data")
                    if (!json.optBoolean("status", true) || fetchedDays == null) {
                        if (retry) return getSchedule(dayIndex, institutionCode, classCode, retry = false)
                        return JSONObject().put("error", "server_unreachable")
                    }
                    cachedShotefKey = cacheKey
                    cachedShotefDays = fetchedDays
                    cachedShotefTime = now
                    fetchedDays
                }
            }

            var day: JSONObject? = null
            for (i in 0 until days.length()) {
                val d = days.optJSONObject(i) ?: continue
                val dIndex = if (d.has("dayIndex")) d.optInt("dayIndex", -1) else d.optInt("day", d.optInt("dayId", -1))
                if (dIndex == dayIndex + 1) {
                    day = d
                    break
                }
            }
            if (day == null) return schedule
            Log.v("WebtopPlatform", "Schedule day: $day")

            val hoursRaw = day.optJSONArray("hoursData") ?: JSONArray()

            // --- STEP 1: Build original schedule ---
            val hoursOriginal = JSONObject()
            for (i in 0 until hoursRaw.length()) {
                val hour = hoursRaw.optJSONObject(i) ?: continue
                val lessons = hour.optJSONArray("scheduale") ?: continue
                if (lessons.length() > 0) {
                    processScheduleOriginal(hour, hoursOriginal)
                }
            }

            // --- STEP 2: Build updated schedule ---
            val hours = JSONObject()
            for (i in 0 until hoursRaw.length()) {
                val hour = hoursRaw.optJSONObject(i) ?: continue
                val lessons = hour.optJSONArray("scheduale") ?: JSONArray()
                val changes = hour.optJSONArray("changes") ?: JSONArray()
                if (lessons.length() > 0 || changes.length() > 0) {
                    processScheduleUpdated(hour, hours, hoursOriginal)
                }
            }

            return hours
        } catch (e: IOException) {
            Log.e("WebtopPlatform", "Server unreachable", e)
            return JSONObject().put("error", "server_unreachable")
        } catch (e: Exception) {
            Log.e("WebtopPlatform", "Failed to fetch schedule", e)
            return JSONObject().put("error", "unknown_error")
        }
    }

    private fun parseHourTime(hourName: String?): String {
        if (hourName.isNullOrBlank()) return ""
        val matches = Regex("""\d{1,2}:\d{2}""").findAll(hourName).map { it.value }.toList()
        if (matches.size >= 2) {
            val t1 = matches[0]
            val t2 = matches[1]
            fun toMins(t: String): Int {
                val parts = t.split(":")
                return (parts.getOrNull(0)?.toIntOrNull() ?: 0) * 60 + (parts.getOrNull(1)?.toIntOrNull() ?: 0)
            }
            return if (toMins(t1) <= toMins(t2)) "$t1 - $t2" else "$t2 - $t1"
        }
        return matches.firstOrNull() ?: ""
    }

    @Throws(Exception::class)
    private fun processScheduleOriginal(hourRaw: JSONObject, hours: JSONObject) {
        val scheduleArray = hourRaw.optJSONArray("scheduale") ?: return
        val hourNum = hourRaw.optInt("hour", -1)
        val time = parseHourTime(hourRaw.optString("hourName"))

        for (k in 0 until scheduleArray.length()) {
            val scheduleItem = scheduleArray.optJSONObject(k) ?: continue
            val subject = cleanSubject(scheduleItem.optString("subject", "לא זמין"))
            val teacher = (scheduleItem.optString("teacherPrivateName", "") + " " +
                    scheduleItem.optString("teacherLastName", "")).trim().ifEmpty { "לא זמין" }
            val itemHourNum = scheduleItem.optInt("hour", hourNum)
            val colorClass = findColorClass(subject)
            val room = scheduleItem.optString("room", "").takeIf { it != "null" } ?: ""
            val subjectLevel = scheduleItem.optString("subjectLevel", "").takeIf { it != "null" } ?: ""

            val hour = JSONObject()
                .put("num", itemHourNum)
                .put("hour", itemHourNum)
                .put("subject", subject)
                .put("subjectLevel", subjectLevel)
                .put("teacher", teacher)
                .put("room", room)
                .put("time", time)
                .put("colorClass", colorClass)
                .put("changes", "")
                .put("exams", "")
            hours.put("${itemHourNum}_$k", hour)
        }
    }

    @Throws(Exception::class)
    private fun processScheduleUpdated(hourRaw: JSONObject, hours: JSONObject, hoursOriginal: JSONObject) {
        val scheduleArray = hourRaw.optJSONArray("scheduale") ?: JSONArray()
        val hourNum = hourRaw.optInt("hour", -1)
        val time = parseHourTime(hourRaw.optString("hourName"))

        // --- Exams handling ---
        var examTitle = ""
        if (hourRaw.has("exams")) {
            val examsArray = hourRaw.optJSONArray("exams")
            if (examsArray != null && examsArray.length() > 0) {
                examTitle = examsArray.optJSONObject(0)?.optString("title", "") ?: ""
            }
        }

        // --- Changes handling ---
        val hourChanges = hourRaw.optJSONArray("changes") ?: JSONArray()

        // Handle addition in an empty hour
        if (scheduleArray.length() == 0 && hourChanges.length() > 0) {
            for (j in 0 until hourChanges.length()) {
                val itemObj = hourChanges.optJSONObject(j) ?: continue
                if (itemObj.optBoolean("isAddition") ||
                    itemObj.optString("definition").contains("תוספת שיעור") ||
                    itemObj.optString("type") == "תוספת שיעור"
                ) {
                    val addTeacher = (itemObj.optString("privateName", "") + " " +
                            itemObj.optString("lastName", "")).trim()
                    var addSubject = "תוספת שיעור"
                    for (key in hoursOriginal.keys()) {
                        val existing = hoursOriginal.optJSONObject(key) ?: continue
                        if (existing.optString("teacher") == addTeacher) {
                            addSubject = existing.optString("subject")
                            break
                        }
                    }
                    val hour = JSONObject()
                        .put("num", hourNum)
                        .put("hour", hourNum)
                        .put("subject", addSubject)
                        .put("subjectLevel", "")
                        .put("teacher", addTeacher)
                        .put("room", itemObj.optString("room", "").takeIf { it != "null" } ?: "")
                        .put("time", time)
                        .put("colorClass", "yellow-cell")
                        .put("changes", "תוספת שיעור")
                        .put("exams", examTitle)
                    hours.put("${hourNum}_add_$j", hour)
                }
            }
            return
        }

        for (k in 0 until scheduleArray.length()) {
            val scheduleItem = scheduleArray.optJSONObject(k) ?: continue
            val subject = cleanSubject(scheduleItem.optString("subject", "לא זמין"))
            val teacher = (scheduleItem.optString("teacherPrivateName", "") + " " +
                    scheduleItem.optString("teacherLastName", "")).trim().ifEmpty { "לא זמין" }
            val itemHourNum = scheduleItem.optInt("hour", hourNum)
            val colorClass = findColorClass(subject)
            val room = scheduleItem.optString("room", "").takeIf { it != "null" } ?: ""
            val subjectLevel = scheduleItem.optString("subjectLevel", "").takeIf { it != "null" } ?: ""

            val hour = JSONObject()
                .put("num", itemHourNum)
                .put("hour", itemHourNum)
                .put("subject", subject)
                .put("subjectLevel", subjectLevel)
                .put("teacher", teacher)
                .put("room", room)
                .put("time", time)
                .put("colorClass", colorClass)
                .put("changes", "")
                .put("exams", examTitle)

            // Combine changes: hour-level changes and item-level changes
            val changesArray = JSONArray().apply {
                for (i in 0 until hourChanges.length()) {
                    hourChanges.optJSONObject(i)?.let { put(it) }
                }
                val itemChanges = scheduleItem.optJSONArray("changes")
                if (itemChanges != null) {
                    for (i in 0 until itemChanges.length()) {
                        itemChanges.optJSONObject(i)?.let { put(it) }
                    }
                }
            }
            var cancel = false

            for (j in 0 until changesArray.length()) {
                val itemObj = changesArray.optJSONObject(j) ?: continue
                val def = itemObj.optString("definition", "")
                val type = itemObj.optString("type", "")

                if (itemObj.optBoolean("isAddition") ||
                    def.contains("תוספת שיעור") ||
                    type == "תוספת שיעור"
                ) {
                    val addTeacher = (itemObj.optString("privateName", "") + " " +
                            itemObj.optString("lastName", "")).trim()
                    var addSubject = "תוספת שיעור"
                    for (key in hoursOriginal.keys()) {
                        val existing = hoursOriginal.optJSONObject(key) ?: continue
                        if (existing.optString("teacher") == addTeacher) {
                            addSubject = existing.optString("subject")
                            break
                        }
                    }
                    hour.put("subject", addSubject)
                    hour.put("teacher", addTeacher)
                    hour.put("colorClass", "yellow-cell")
                    hour.put("changes", "תוספת שיעור")
                    break
                }

                // ביטול שיעור
                if (def == "ביטול שיעור" || itemObj.optBoolean("isClassCancel", false) ||
                    (def == "ביטול שיעור" && (itemObj.optInt("original_hour", -1) == -1 || itemObj.optInt("original_hour", -1) == itemHourNum))) {
                    cancel = true
                }

                // הזזת שיעור
                if (def == "הזזת שיעור" || itemObj.optBoolean("isClassMove", false)) {
                    val fillTeacher = (itemObj.optString("privateName", "") + " " +
                            itemObj.optString("lastName", "")).trim()
                    var found = false
                    for (key in hoursOriginal.keys()) {
                        val existing = hoursOriginal.optJSONObject(key) ?: continue
                        if (existing.optString("teacher") == fillTeacher) {
                            hour.put("subject", existing.optString("subject"))
                            hour.put("teacher", existing.optString("teacher"))
                            hour.put("colorClass", existing.optString("colorClass"))
                            found = true
                            break
                        }
                    }
                    if (!found && fillTeacher.isNotBlank()) {
                        val prev = hour.optString("changes")
                        hour.put("changes", (if (prev.isNotEmpty()) "$prev\n" else "") + "מילוי מקום של $fillTeacher")
                    }
                }

                // מילוי מקום
                if (def == "מילוי מקום" || itemObj.optBoolean("isFillUp", false)) {
                    val fillTeacher = (itemObj.optString("privateName", "") + " " +
                            itemObj.optString("lastName", "")).trim()
                    if (fillTeacher.isNotBlank()) {
                        hour.put("teacher", fillTeacher)
                        hour.put("subject", "${hour.optString("subject")} / מילוי מקום")
                    }
                    for (key in hoursOriginal.keys()) {
                        val existing = hoursOriginal.optJSONObject(key) ?: continue
                        if (existing.optString("teacher") == fillTeacher) {
                            hour.put("subject", existing.optString("subject"))
                            hour.put("teacher", existing.optString("teacher"))
                            hour.put("colorClass", existing.optString("colorClass"))
                            break
                        }
                    }
                }
            }

            // Events handling
            if (hourRaw.has("events")) {
                val events = hourRaw.optJSONArray("events")
                if (events != null && events.length() > 0) {
                    val event = events.optJSONObject(0)
                    if (event != null) {
                        val title = event.optString("title", "")
                        val accompaniers = event.optString("accompaniers", "").replace(Regex(",\\s*$"), "")
                        if (accompaniers.isNotBlank() && accompaniers != ",") {
                            hour.put("teacher", accompaniers)
                        }
                        if (title.isNotBlank()) {
                            hour.put("subject", title)
                            hour.put("changes", "")
                        }
                    }
                }
            }

            if (cancel) {
                hour.put("colorClass", "cancel-cell")
                hour.put("changes", "ביטול שיעור")
                hour.put("exams", "")
            }

            hours.put("${itemHourNum}_$k", hour)
        }
    }


    private fun cleanSubject(subject: String?): String =
        subject?.replace("\"", "")?.trim() ?: "לא זמין"

    private fun findColorClass(subject: String): String {
        val map = mapOf(
            "מתמטיקה האצה" to "lightgreen-cell",
            "מדעים" to "lightyellow-cell",
            "של`ח" to "lightgreen-cell",
            "חינוך" to "pink-cell",
            "ערבית" to "lightblue-cell",
            "היסטוריה" to "lightred-cell",
            "עברית" to "lightpurple-cell",
            "חינוך גופני" to "lightorange-cell",
            "נחשון" to "lightyellow-cell",
            "אנגלית" to "lime-cell",
            "ספרות" to "blue-cell",
            "תנך" to "lightgrey-cell",
            "תנ`ך" to "lightgrey-cell",
            "cancel" to "cancel-cell"
        )
        return map[subject] ?: "custom-pink-cell"
    }



    override fun getOriginalSchedule(dayIndex: Int, institutionCode: Int?, selectedValue: String?): JSONObject {
        return getOriginalSchedule(dayIndex, institutionCode, selectedValue, retry = true)
    }

    private fun getOriginalSchedule(dayIndex: Int, institutionCode: Int?, selectedValue: String?, retry: Boolean): JSONObject {
        val schedule = JSONObject()
        if (dayIndex < 0) return schedule
        val today = LocalDate.now()
        val studyYear = if (today.monthValue >= 9) today.year + 1 else today.year
        if (fetchPupilCardSettings(studyYear) == null) {
            return JSONObject().put("error", if (loggedIn) "server_unreachable" else "login_failed")
        }
        val institution = institutionCode ?: studentInstitution
        val classCode = selectedValue?.takeIf { it.isNotBlank() } ?: studentClass

        try {
            val cacheKey = "$institution|$classCode"
            val now = System.currentTimeMillis()
            val days: JSONArray = if (cachedShotefKey == cacheKey &&
                now - cachedShotefTime < 60_000 &&
                cachedShotefDays != null
            ) {
                cachedShotefDays!!
            } else {
                val payload = JSONObject()
                    .put("institutionCode", institution)
                    .put("selectedValue", classCode)
                    .put("typeView", 1)

                val request = Request.Builder()
                    .url("https://webtopserver.smartschool.co.il/server/api/shotef/ShotefSchedualeData")
                    .addHeader("Cookie", _cookies ?: "")
                    .post(
                        payload.toString()
                            .toRequestBody("application/json; charset=utf-8".toMediaType())
                    )
                    .build()

                _client.newCall(request).execute().use { response ->
                    val body = response.body.string()
                    if (response.code == 401 || response.code == 403) {
                        Log.d("WebtopPlatform", "Original schedule fetch unauthorized → refreshing cookies")
                        if (retry && refreshCookies()) {
                            return getOriginalSchedule(dayIndex, institutionCode, classCode, retry = false)
                        }
                        loggedIn = false
                        return JSONObject().put("error", "login_failed")
                    }

                    if (!response.isSuccessful || body.isBlank()) {
                        return JSONObject().put("error", "server_unreachable")
                    }

                    val json = JSONObject(body)
                    val fetchedDays = json.optJSONArray("data")
                    if (!json.optBoolean("status", true) || fetchedDays == null) {
                        if (retry) return getOriginalSchedule(dayIndex, institutionCode, classCode, retry = false)
                        return JSONObject().put("error", "server_unreachable")
                    }
                    cachedShotefKey = cacheKey
                    cachedShotefDays = fetchedDays
                    cachedShotefTime = now
                    fetchedDays
                }
            }

            var day: JSONObject? = null
            for (i in 0 until days.length()) {
                val d = days.optJSONObject(i) ?: continue
                val dIndex = if (d.has("dayIndex")) d.optInt("dayIndex", -1) else d.optInt("day", d.optInt("dayId", -1))
                if (dIndex == dayIndex + 1) {
                    day = d
                    break
                }
            }
            if (day == null) return schedule

            val hoursRaw = day.optJSONArray("hoursData") ?: JSONArray()

            val hoursOriginal = JSONObject()
            for (i in 0 until hoursRaw.length()) {
                val hour = hoursRaw.optJSONObject(i) ?: continue
                val lessons = hour.optJSONArray("scheduale") ?: continue
                if (lessons.length() > 0) {
                    processScheduleOriginal(hour, hoursOriginal)
                }
            }
            return hoursOriginal
        } catch (e: Exception) {
            Log.e("WebtopPlatform", "Failed to fetch original schedule", e)
            return JSONObject().put("error", "server_unreachable")
        }
    }

    override fun getScheduleIndexes(): JSONArray = JSONArray()

    override fun isLoggedIn(): Boolean = loggedIn

    override fun refreshCookies(): Boolean {
        if (signsInOnWebtopOnly()) {
            // Nothing saved here can sign in; Webtop's page renews this account from its own storage.
            loggedIn = false
            loginError = WEBTOP_SESSION_ENDED
            return false
        }
        if (isMoe()) {
            Log.d("WebtopPlatform", "Refreshing MOE Webtop cookies...")
            val u = username
            val p = password
            if (!u.isNullOrBlank() && !p.isNullOrBlank()) {
                try {
                    val session = WebtopMoeLogin(_client).login(u, p)
                    val newCookies = session.cookieHeader
                    if (newCookies.isNotBlank()) {
                        return adoptLoginData(JSONObject(session.data.toString()), newCookies, "moe")
                    }
                } catch (e: Exception) {
                    Log.w("WebtopPlatform", "Headless MOE cookie refresh failed: ${e.message}")
                }
            }
            // Older saved accounts inferred Ministry login from alphabetic Webtop usernames.
            // A successful password login below also corrects the persisted login method.
        }

        loggedIn = false
        return login(username.orEmpty(), password.orEmpty())
    }

    override fun toJson(): JSONObject {
        val course = if (_courses.isNotEmpty()) _courses[0] else null
        return JSONObject()
            .put("class", javaClass.name)
            .put("id", id)
            .put("name", studentName)
            .put("institution", studentInstitution)
            .put("studentId", studentId)
            .put("classCode", studentClass)
            .put("username", username)
            .put("password", password)
            .put("cookies", _cookies)
            .put("loggedIn", loggedIn)
            .put("courses", JSONArray().apply { course?.let { put(it) } })
            .put("platformDisplayName", platformDisplayName)
            .put("userStudentId", userStudentId)
            .put("userType", userType ?: JSONObject.NULL)
            .put("schoolName", schoolName)
            .put("loginMethod", loginMethod)
            .put("browserProfile", browserProfile)
            .put("deviceId", deviceId)
    }
    @Throws(JSONException::class, IOException::class)
    override fun getAttendanceEvents(period: String): JSONObject {
        val currentYear = java.time.Year.now().value
        val currentMonth = java.time.LocalDate.now().monthValue
        val studyYear = if (currentMonth >= 9) currentYear + 1 else currentYear
        return getAttendanceEvents(studyYear, period)
    }

    @Throws(JSONException::class, IOException::class)
    override fun getAttendanceEvents(year: Int, period: String): JSONObject {
        return getAttendanceEvents(year, period, retry = true)
    }

    private fun getAttendanceEvents(year: Int, period: String, retry: Boolean): JSONObject {
        if (period !in listOf("a", "b", "ab")) {
            throw IllegalArgumentException("Period must be a, b, or ab")
        }

        val settings = fetchPupilCardSettings(year)
            ?: return JSONObject().put("error", if (loggedIn) "server_unreachable" else "login_failed")
        val periodId = when (period) {
            "a" -> settings?.divisions?.get("a") ?: 938
            "b" -> settings?.divisions?.get("b") ?: 939
            "ab" -> 0
            else -> throw IllegalArgumentException("Invalid period")
        }

        val targetStudentId = settings?.encryptedStudentId ?: studentId

        val result = JSONObject()

        try {
            val requestJson = JSONObject()
                .put("studentID", targetStudentId)
                .put("moduleID", 4)
                .put("periodID", periodId)
                .put("studyYear", year)

            Log.d("WebtopPlatform", "Fetching discipline events: $requestJson")

            val request = Request.Builder()
                .url("https://webtopserver.smartschool.co.il/server/api/PupilCard/GetPupilDiciplineEvents")
                .addHeader("Cookie", _cookies ?: "")
                .post(requestJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            _client.newCall(request).execute().use { response ->
                if (response.code == 401 || response.code == 403) {
                    loggedIn = false
                    if (retry && refreshCookies()) return getAttendanceEvents(year, period, retry = false)
                    return JSONObject().put("error", "login_failed")
                }
                if (!response.isSuccessful) {
                    Log.e("WebtopPlatform", "Failed to fetch discipline events: ${response.code}")
                    return JSONObject().put("error", "server_unreachable")
                }

                val body = response.body.string()
                val json = JSONObject(body)
                if (!json.optBoolean("status", true)) return JSONObject().put("error", "server_unreachable")
                val data = json.optJSONObject("data") ?: return JSONObject().put("error", "server_unreachable")
                val eventsArray = data.optJSONArray("diciplineEvents")
                    ?: data.optJSONArray("disciplineEvents")
                    ?: JSONArray()

                Log.d("WebtopPlatform", "Discipline events found: ${eventsArray.length()}")

                // Transform into grouped events by type
                val eventsByType = JSONObject()
                for (i in 0 until eventsArray.length()) {
                    val item = eventsArray.getJSONObject(i)
                    var isJustified = item.optBoolean("isJustified", false)
                    var justifiedReason = item.optString("justifiedReason", "")
                    val autoJustifyInEvents = item.optBoolean("autoJustifyInEvents", false)
                    if (autoJustifyInEvents) {
                        isJustified = true
                        justifiedReason = justifiedReason.ifBlank { "Auto Justified" } ?: "Auto Justified"
                    }
                    val rawDate = item.optString("eventDate", "")
                    val formattedDate = try {
                        LocalDate.parse(rawDate, inputFormatter).format(outputFormatter)
                    } catch (_: Exception) {
                        rawDate
                    }

                    val type = item.optString("eventType", "לא ידוע")
                    val eventInfo = JSONObject()
                        .put("type", type)
                        .put("date", formattedDate)
                        .put("subject", item.optString("subjectName", ""))
                        .put("teacher", item.optString("teacherName", ""))
                        .put("enableJustified", item.optBoolean("enableJustified", true))
                        .put("isJustified", isJustified)
                        .put("justifiedReason", justifiedReason)
                        .put("remark", item.optString("remark").takeIf { it.isNotBlank() && it.lowercase() != "null" } ?: "") //notes

                    if (!eventsByType.has(type)) {
                        eventsByType.put(type, JSONArray())
                    }
                    eventsByType.getJSONArray(type).put(eventInfo)
                }

                result.put("events", eventsByType)
            }
        } catch (e: Exception) {
            Log.e("WebtopPlatform", "Failed to fetch discipline events", e)
            return JSONObject().put("error", "server_unreachable")
        }

        return result
    }
    override fun isEditing(): Boolean = editing
    override fun startEditing() { editing = true }
    override fun stopEditing() { editing = false }
    override fun setName(name: String) { this.studentName = name }
    override fun setUsername(username: String) { this.username = username }
    override fun setPassword(password: String) { this.password = password }
    override fun getInfo(): JSONObject {
        return JSONObject()
            .put("name", "Webtop")
            .put("supportsEndpoints", JSONArray(listOf("grades", "schedule", "disciplineEvents")))
            .put("loginVariables", JSONArray(listOf("username", "password")))
            .put("supportsSchedule", true)
            .put("supportsGrades", true)
            .put("supportsAttendance", true)
            .put("scheduleSelection", studentClass)
            .put("supportsOriginalSchedule", true)
            .put("supportsScheduleSelection", true)
            .put("scheduleKind", "weekly")
    }


    override fun getLoginFields(): LoginFields = loginFields

    companion object : Platform.Companion {
        /** [loginMethod] of an account that only ever signed in on Webtop's own page. */
        const val BROWSER_LOGIN = "browser"
        const val SIGN_IN_ON_WEBTOP_HINT = "Tap Sign in on Webtop to finish there."
        const val WEBTOP_SESSION_ENDED = "The Webtop session ended. $SIGN_IN_ON_WEBTOP_HINT"
        private val WEB_TOKEN = Regex("""(^|;\s*)webToken=[^;\s]+""")

        /** Why Webtop's server refused a password sign-in, from the reason it names. */
        internal fun passwordLoginProblem(errorDescription: String?): String = when (errorDescription) {
            "CaptchaRequired" -> "Webtop wants to check you are not a robot. $SIGN_IN_ON_WEBTOP_HINT"
            "UserNameBlocked", "IPAddressBlockedDueToFailures", "MoreThan5Retries" ->
                "Webtop blocked sign-in after too many failed attempts. Wait a while, then tap Sign in on Webtop."
            else -> "Webtop did not accept the username or password. Check them, or use the Education " +
                "Ministry option for Ministry credentials."
        }

        @JvmStatic
        @Throws(IOException::class, JSONException::class)
        override fun fromJson(obj: JSONObject): WebtopPlatform {
            val p = WebtopPlatform()
            p.id = obj.optString("id", "").ifEmpty { generateId() }
            p.setUsername(obj.optString("username", ""))
            p.setPassword(obj.optString("password", ""))
            p.studentName = obj.optString("name", "").ifEmpty { null }
            p.studentInstitution = obj.optString("institution", "").ifEmpty { null }
            p.studentId = obj.optString("studentId", "").ifEmpty { null }
            p.studentClass = obj.optString("classCode", "").ifEmpty { null }
            p._cookies = obj.optString("cookies", "").ifEmpty { null }
            p.loggedIn = obj.optBoolean("loggedIn", false)
            p.platformDisplayName = obj.optString("platformDisplayName")
            p.userStudentId = obj.optString("userStudentId", "").ifEmpty { null }
            p.userType = if (obj.has("userType") && !obj.isNull("userType")) obj.optInt("userType") else null
            p.schoolName = obj.optString("schoolName", "").ifEmpty { null }
            p.loginMethod = obj.optString("loginMethod", "").ifEmpty { null }
            p.browserProfile = obj.optString("browserProfile", "").ifEmpty { null }
            p.deviceId = obj.optString("deviceId", "").ifEmpty { null }


            // Always guarantee one tab
            val course = JSONObject()
                .put("name", "Webtop")
                .put("courseKey", "Webtop")
                .put("platformId", p.id)
                .put("index", 0)
                .put("semester", getCurrentSemester())
                .put("semesterPicker", true)
                .put("year", Year.now().value)

            // Restore grades if present
            val coursesArray = obj.optJSONArray("courses")
            if (coursesArray != null && coursesArray.length() > 0) {
                val saved = coursesArray.optJSONObject(0)
                if (saved != null && saved.has("grades")) {
                    course.put("grades", saved.getJSONArray("grades"))
                    course.put("gradesYear", saved.optInt("gradesYear"))
                    course.put("gradesSemester", saved.optString("gradesSemester"))
                }
            }

            p._courses.clear()
            p._courses.add(course)

            return p
        }

        fun getCurrentSemester(): String {
            val month = Calendar.getInstance().get(Calendar.MONTH)
            return if (month >= Calendar.SEPTEMBER || month <= Calendar.JANUARY) "a" else "b"
        }

        @JvmStatic
        fun loginWithMoe(key: String, user: String, pass: String): WebtopPlatform {
            val p = WebtopPlatform()
            val payload = JSONObject()
                .put("rememberMe", false)
                .put("key", key)
                .put("UniqueId", java.util.UUID.randomUUID().toString())
                .put("deviceDataJson", "{\"isMobile\":false,\"isTablet\":false,\"isDesktop\":true}")

            val request = Request.Builder()
                .url("https://webtopserver.smartschool.co.il/server/api/user/LoginMoe")
                .header("Origin", "https://webtop.smartschool.co.il")
                .header("Referer", "https://webtop.smartschool.co.il/")
                .header("language", "he")
                .header("rememberMe", "0")
                .header("X-XSRF-TOKEN", "")
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            p._client.newCall(request).execute().use { response ->
                val body = response.body.string()
                val jsonResponse = JSONObject(body)
                if (!jsonResponse.optBoolean("status", false)) {
                    throw IOException("Webtop rejected the MOE sign-in")
                }
                val data = jsonResponse.optJSONObject("data") ?: throw IOException("No data in Webtop response")
                p.studentId = data.optString("userId")
                p.studentClass = "${data.optString("classCode")}|${data.opt("classNumber")}"
                p.studentInstitution = data.optString("institutionCode")
                p.studentName = "${data.optString("firstName")} ${data.optString("lastName")}".trim()
                p.userStudentId = data.optString("studentId").ifEmpty { null }
                p.userType = if (data.has("userType") && !data.isNull("userType")) data.optInt("userType") else null
                p.schoolName = data.optString("institutionName").ifEmpty { null }
                p.setUsername(user)
                p.setPassword(pass)
                p.loginMethod = "moe"
                p._cookies = response.headers("Set-Cookie").joinToString("; ")
                p.loggedIn = true
            }
            return p
        }

        override fun checkCredentials(loginFields: LoginFields): Boolean {
            return try {
                val p = WebtopPlatform(loginFields)
                p.isLoggedIn()
            } catch (e: Exception) {
                Log.e("WebtopPlatform", "checkCredentials failed", e)
                false
            }
        }
    }

    @Throws(JSONException::class, IOException::class)
    override fun getMessages(page: Int): JSONArray {
        val result = JSONArray()

        try {
            val payload = JSONObject()
                .put("PageId", page)
                .put("LabelId", 0)
                .put("HasRead", JSONObject.NULL)
                .put("SearchQuery", "")

            val request = Request.Builder()
                .url("https://webtopserver.smartschool.co.il/server/api/messageBox/GetMessagesInbox")
                .addHeader("Cookie", _cookies ?: "")
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            _client.newCall(request).execute().use { response ->
                val body = response.body.string()
                if (response.code == 401 || response.code == 403) {
                    if (refreshCookies()) {
                        return getMessages(page) // retry once
                    }
                    return result
                }

                if (!response.isSuccessful || body.isEmpty()) return result

                val json = JSONObject(body)
                val data = json.optJSONArray("data") ?: return result

                for (i in 0 until data.length()) {
                    val item = data.getJSONObject(i)
                    val message = JSONObject()
                        .put("subject", item.optString("subject"))
                        .put("from", "${item.optString("student_F_name", "")} ${item.optString("student_L_name", "")}".trim())
                        .put("date", item.optString("sendingDate"))
                        .put("hasRead", item.optInt("hasRead", 0))
                        .put("filesAttached", item.optInt("filesWereAttached", 0) == 1)
                        .put("messageId", item.optString("messageId"))

                    result.put(message)
                }
            }
        } catch (e: Exception) {
            Log.e("WebtopPlatform", "Failed to fetch inbox messages", e)
        }

        return result
    }

    @Throws(JSONException::class, IOException::class)
    override fun getMessageDetails(messageId: String): JSONObject {
        val result = JSONObject()

        try {
            val payload = JSONObject()
                .put("MessageId", messageId)
                .put("FilterId", 0)
                .put("IsInbox", true)
                .put("hasRead", JSONObject.NULL)

            val request = Request.Builder()
                .url("https://webtopserver.smartschool.co.il/server/api/messageBox/GetMessagesInboxData")
                .addHeader("Cookie", _cookies ?: "")
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            _client.newCall(request).execute().use { response ->
                val body = response.body.string()
                if (response.code == 401 || response.code == 403) {
                    if (refreshCookies()) {
                        return getMessageDetails(messageId)
                    }
                    return result
                }

                if (!response.isSuccessful || body.isEmpty()) return result

                val json = JSONObject(body)
                val data = json.optJSONObject("data") ?: return result
                val messageData = data.optJSONObject("messageData") ?: return result

                // Extract key info
                val content = messageData.optString("messageContent", "")
                val subject = messageData.optString("subject", "")
                val sender = "${messageData.optString("privateName", "")} ${messageData.optString("lastName", "")}".trim()
                val sentAt = messageData.optString("sendingDate", "")

                val attachments = JSONArray()
                val filesList = messageData.optJSONArray("filesList") ?: JSONArray()
                for (i in 0 until filesList.length()) {
                    val fileObj = filesList.getJSONObject(i)
                    attachments.put(
                        JSONObject()
                            .put("name", fileObj.optString("fileName"))
                            .put("url", fileObj.optString("fileUrl"))
                            .put("size", fileObj.optJSONObject("fileSize")?.optDouble("size"))
                            .put("sizeUnit", fileObj.optJSONObject("fileSize")?.optString("sizeName"))
                    )
                }

                result.put("subject", subject)
                    .put("from", sender)
                    .put("date", sentAt)
                    .put("contentHtml", content)
                    .put("attachments", attachments)
            }
        } catch (e: Exception) {
            Log.e("WebtopPlatform", "Failed to fetch message details", e)
        }

        return result
    }
    /** Resolves encryptedStudentId + studyYear for the `assignmentsHomework` endpoints. */
    private fun homeworkContext(year: Int?): Pair<String, Int>? {
        val now = LocalDate.now()
        val fallbackYear = if (now.monthValue >= 9) now.year + 1 else now.year
        val requestedYear = year ?: fallbackYear
        val settings = fetchPupilCardSettings(requestedYear)
        val resolvedYear = settings?.currentStudyYear?.takeIf { it > 0 } ?: requestedYear
        val encId = settings?.encryptedStudentId?.takeIf { it.isNotBlank() }
            ?: studentId?.takeIf { it.isNotBlank() }
            ?: return null
        return encId to resolvedYear
    }

    private fun postAssignmentsHomework(endpoint: String, payload: JSONObject, retry: Boolean = true): JSONObject {
        return try {
            val request = Request.Builder()
                .url("https://webtopserver.smartschool.co.il/server/api/assignmentsHomework/$endpoint")
                .addHeader("Cookie", _cookies ?: "")
                .addHeader("Origin", "https://webtop.smartschool.co.il")
                .addHeader("Referer", "https://webtop.smartschool.co.il/")
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            _client.newCall(request).execute().use { response ->
                val body = response.body.string()
                if (response.code == 403 && body.contains("\"blocked\":true")) {
                    return JSONObject().put("error", "blocked")
                }
                if (response.code == 401 || response.code == 403) {
                    loggedIn = false
                    if (retry && refreshCookies()) return postAssignmentsHomework(endpoint, payload, retry = false)
                    return JSONObject().put("error", "login_failed")
                }
                if (!response.isSuccessful) {
                    Log.w("WebtopPlatform", "assignmentsHomework/$endpoint HTTP ${response.code}")
                    return JSONObject().put("error", "server_unreachable")
                }
                val json = JSONObject(body)
                if (!json.optBoolean("status", false)) {
                    val desc = json.optString("errorDescription").ifBlank { "server_unreachable" }
                    return JSONObject().put("error", desc)
                }
                json
            }
        } catch (e: Exception) {
            Log.e("WebtopPlatform", "Failed assignmentsHomework/$endpoint", e)
            JSONObject().put("error", "server_unreachable")
        }
    }

    /** Upcoming, overdue and recent homework sorted by due date (`assignmentsHomework/GetByDue`). */
    fun getHomeworkByDue(year: Int? = null): JSONObject {
        val (encId, resolvedYear) = homeworkContext(year)
            ?: return JSONObject().put("error", if (loggedIn) "server_unreachable" else "login_failed")
        val payload = JSONObject().put("id", encId).put("year", resolvedYear).put("previousLogin", JSONObject.NULL)
        val res = postAssignmentsHomework("GetByDue", payload)
        if (res.has("error")) return res
        return res.optJSONObject("data") ?: JSONObject().put("error", "server_unreachable")
    }

    /** All student subjects with their open homework count (`assignmentsHomework/GetSubjects`). */
    fun getHomeworkSubjects(year: Int? = null): JSONArray {
        val (encId, resolvedYear) = homeworkContext(year)
            ?: return JSONArray().put(JSONObject().put("error", if (loggedIn) "server_unreachable" else "login_failed"))
        val payload = JSONObject().put("id", encId).put("year", resolvedYear)
        val res = postAssignmentsHomework("GetSubjects", payload)
        if (res.has("error")) return JSONArray().put(res)
        return res.optJSONArray("data") ?: JSONArray()
    }

    /** Paginated homework history for a single subject (`assignmentsHomework/GetBySubject`). */
    fun getHomeworkBySubject(
        subjectId: Int,
        cursorLessonDate: String? = null,
        cursorId: Long? = null,
        year: Int? = null,
    ): JSONObject {
        val (encId, resolvedYear) = homeworkContext(year)
            ?: return JSONObject().put("error", if (loggedIn) "server_unreachable" else "login_failed")
        val payload = JSONObject()
            .put("id", encId)
            .put("year", resolvedYear)
            .put("subjectId", subjectId)
            .put("cursorLessonDate", cursorLessonDate ?: JSONObject.NULL)
            .put("cursorId", cursorId ?: JSONObject.NULL)
            .put("previousLogin", JSONObject.NULL)
        val res = postAssignmentsHomework("GetBySubject", payload)
        if (res.has("error")) return res
        return res.optJSONObject("data") ?: JSONObject().put("error", "server_unreachable")
    }

    /** Full details, attachments and lesson materials for one homework item (`assignmentsHomework/GetAssignment`). */
    fun getHomeworkDetail(historyId: Long, year: Int? = null): JSONObject {
        val (encId, resolvedYear) = homeworkContext(year)
            ?: return JSONObject().put("error", if (loggedIn) "server_unreachable" else "login_failed")
        val payload = JSONObject()
            .put("id", encId)
            .put("year", resolvedYear)
            .put("historyId", historyId)
            .put("previousLogin", JSONObject.NULL)
        val res = postAssignmentsHomework("GetAssignment", payload)
        if (res.has("error")) return res
        return res.optJSONObject("data") ?: JSONObject().put("error", "server_unreachable")
    }

    /** Marks a homework item done or undone on Webtop (`assignmentsHomework/SetDone`). */
    fun setHomeworkDone(historyId: Long, isDone: Boolean, year: Int? = null): JSONObject {
        val (encId, resolvedYear) = homeworkContext(year)
            ?: return JSONObject().put("error", if (loggedIn) "server_unreachable" else "login_failed")
        val payload = JSONObject()
            .put("id", encId)
            .put("year", resolvedYear)
            .put("historyId", historyId)
            .put("isDone", isDone)
        val res = postAssignmentsHomework("SetDone", payload)
        if (res.has("error")) return res
        return res.optJSONObject("data") ?: JSONObject().put("error", "server_unreachable")
    }

    /** Homework attachments and lesson files (`assignmentsHomework/GetFiles`). */
    fun getHomeworkFiles(
        subjectId: Int? = null,
        search: String? = null,
        cursorLessonDate: String? = null,
        cursorFileId: Long? = null,
        year: Int? = null,
    ): JSONObject {
        val (encId, resolvedYear) = homeworkContext(year)
            ?: return JSONObject().put("error", if (loggedIn) "server_unreachable" else "login_failed")
        val payload = JSONObject()
            .put("id", encId)
            .put("year", resolvedYear)
            .put("subjectId", subjectId ?: JSONObject.NULL)
            .put("search", search?.trim()?.ifBlank { null } ?: JSONObject.NULL)
            .put("cursorLessonDate", cursorLessonDate ?: JSONObject.NULL)
            .put("cursorFileId", cursorFileId ?: JSONObject.NULL)
        val res = postAssignmentsHomework("GetFiles", payload)
        if (res.has("error")) return res
        return res.optJSONObject("data") ?: JSONObject().put("error", "server_unreachable")
    }

    /** Downloads a Webtop file into a temporary cache file using the current session cookies. */
    suspend fun downloadHomeworkFileToCache(context: Context, url: String, fileName: String): java.io.File? {
        if (url.isBlank()) return null
        return withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val request = Request.Builder()
                    .url(url)
                    .apply { if (!_cookies.isNullOrBlank()) addHeader("Cookie", _cookies!!) }
                    .build()
                _client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@runCatching null
                    val bytes = response.body.bytes()
                    if (bytes.size <= 1) return@runCatching null // Webtop returns 1 byte for FileNotFound
                    val safeName = fileName.replace(Regex("[/\\\\:*?\"<>|]"), "_").ifBlank { "webtop_file" }
                    val dir = java.io.File(context.cacheDir, "webtop_files").apply { mkdirs() }
                    java.io.File(dir, "${System.currentTimeMillis()}_$safeName").apply { writeBytes(bytes) }
                }
            }.getOrNull()
        }
    }

    override suspend fun downloadAttachment(context: Context, attachment: JSONObject): Boolean {
        val url = attachment.optString("url", "")
        val name = attachment.optString("name", "attachment.bin")
        if (url.isEmpty()) return false

        return try {
            val request = Request.Builder()
                .url(url)
                .apply { if (!_cookies.isNullOrBlank() && "smartschool.co.il" in url) addHeader("Cookie", _cookies!!) }
                .build()

            _client.newCall(request).execute().use { response ->

                if (!response.isSuccessful) {
                    Log.e("Download", "Failed: ${response.code}")
                    return false
                }

                val body = response.body
                val bytes = body.bytes()
                if (bytes.isEmpty()) return false

                // Save to public Downloads folder
                val downloadsDir = Environment
                    .getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (!downloadsDir.exists()) downloadsDir.mkdirs()

                val targetFile = java.io.File(downloadsDir, name)
                targetFile.outputStream().use { it.write(bytes) }

                // Detect MIME type
                val mimeType = android.webkit.MimeTypeMap.getSingleton()
                    .getMimeTypeFromExtension(targetFile.extension.lowercase())
                    ?: "application/octet-stream"

                // Open file securely
                withContext(Dispatchers.Main) {
                    try {
                        val uri = androidx.core.content.FileProvider.getUriForFile(
                            context,
                            context.packageName + ".provider",
                            targetFile
                        )

                        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, mimeType)
                            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }

                        context.startActivity(
                            createChooser(intent, "פתח באמצעות")
                        )

                    } catch (e: Exception) {
                        e.printStackTrace()
                        android.widget.Toast.makeText(
                            context,
                            "הקובץ נשמר ב-${targetFile.absolutePath}",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                }

                true
            }
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }


}
