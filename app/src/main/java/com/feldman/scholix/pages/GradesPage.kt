package com.feldman.scholix.pages

import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import android.text.BidiFormatter
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults.Indicator
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.feldman.motion.MotionAutoSizeText
import com.feldman.motion.MotionSectionDefaults
import com.feldman.motion.MotionItemPosition
import com.feldman.motion.MotionCard
import com.feldman.motion.MotionButton
import com.feldman.motion.MotionButtonState
import com.feldman.motion.MotionDropdown
import com.feldman.motion.MotionDropdownDefaults
import com.feldman.motion.MotionDropdownDirection
import com.feldman.motion.MotionDropdownMenuAlignment
import com.feldman.motion.MotionDropdownTextFit
import com.feldman.motion.MotionLazyColumn
import com.feldman.motion.MotionSymbols
import com.feldman.motion.MotionFonts
import com.feldman.motion.rememberSymbolPainter
import com.feldman.motion.MotionTheme
import com.feldman.scholix.R
import com.feldman.scholix.AppDest
import com.feldman.scholix.api.platforms.OpenAUPlatform
import com.feldman.scholix.openu.OpenUAssignmentsRepository
import com.feldman.scholix.openu.openUGradeRows
import com.feldman.scholix.courses.stableCourseKey
import com.feldman.scholix.courses.courseDestination
import com.feldman.scholix.TopBarSpacing
import com.feldman.scholix.api.Platform
import com.feldman.scholix.api.PlatformStorage
import com.feldman.scholix.api.platforms.StudentsPortalPlatform
import com.feldman.scholix.ui.HiddenMoeLogin
import com.feldman.scholix.api.platforms.WebtopPlatform
import com.feldman.scholix.api.platforms.InbarPlatform
import com.feldman.scholix.ui.HiddenInbarLogin
import com.feldman.scholix.ui.components.WebtopReconnectButton
import com.feldman.scholix.ui.components.PageProblem
import com.feldman.scholix.ui.components.signInFailedMessage
import com.feldman.scholix.storage.expressiveDesignFlow
import com.feldman.scholix.ui.components.ChipPicker
import com.feldman.scholix.ui.components.CoursePickerBar
import com.feldman.scholix.ui.components.courseIconPainter
import com.feldman.scholix.ui.components.courseSupportingText
import com.feldman.scholix.ui.components.SubjectIcon
import com.feldman.scholix.ui.components.subjectIconName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.checkerframework.common.subtyping.qual.Bottom
import org.json.JSONArray
import org.json.JSONObject

fun isRtlText(text: String): Boolean {
    for (char in text) {
        when (Character.getDirectionality(char)) {
            Character.DIRECTIONALITY_RIGHT_TO_LEFT,
            Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> return true
            Character.DIRECTIONALITY_LEFT_TO_RIGHT -> return false
        }
    }
    return false
}

class GradesActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.d("NAV_DEBUG", "GradesActivity started")

        setContent {
            MotionTheme {
                GradesScreen(Modifier, emptyList())
            }
        }
    }
}

@Composable
fun gradeColor(gradeStr: String): Color {
    val colors = MaterialTheme.colorScheme
    val grade = gradeStr.toIntOrNull() ?: gradeStr.toDoubleOrNull()?.let { kotlin.math.round(it).toInt() } ?: return colors.primary

    // clamp the grade to 0..100
    val clamped = grade.coerceIn(0, 100)
    val fraction = clamped / 100f

    // linearly blend between secondary (bad) → primary (good)
    return lerp(colors.secondary, colors.primary, fraction)
}



@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun GradesLoadingIndicator(modifier: Modifier = Modifier, offerWebtopSignIn: Boolean = false) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            ContainedLoadingIndicator(
                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                indicatorColor = MaterialTheme.colorScheme.onTertiaryContainer
            )
            if (offerWebtopSignIn) WebtopReconnectButton()
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun NoGradesCourseState(
    courseName: String,
    painter: Painter? = null,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        SubjectIcon(
            subject = courseName,
            assignment = "course",
            painter = painter,
            containerColor = MaterialTheme.colorScheme.primary,
            iconColor = MaterialTheme.colorScheme.onPrimary,
            size = 128.dp,
            iconSize = 68.dp,
            polygon = MaterialShapes.Cookie12Sided
        )
        Spacer(Modifier.height(20.dp))
        Text(
            text = "No grades yet",
            style = MaterialTheme.typography.headlineMedium,
            fontFamily = MotionFonts.feldman(weight = 600, width = 140f),
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun CoursePickerPane(
    courses: List<JSONObject>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    providersById: Map<String, Platform>,
    modifier: Modifier = Modifier,
    includeTopInset: Boolean = false
) {
    var query by rememberSaveable(courses.size) { mutableStateOf("") }
    val filteredCourses = remember(courses, query) {
        val normalizedQuery = query.trim().lowercase()
        courses.mapIndexedNotNull { index, course ->
            val searchableText = buildString {
                append(course.optString("name"))
                append(' ')
                append(courseSupportingText(course))
            }.lowercase()
            IndexedValue(index, course).takeIf {
                normalizedQuery.isBlank() || normalizedQuery in searchableText
            }
        }
    }
    val initialVisibleIndex = filteredCourses.indexOfFirst { it.index == selectedIndex }
        .coerceAtLeast(0)
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialVisibleIndex)

    Column(
        modifier = modifier
            .padding(horizontal = 16.dp)
            .imePadding()
    ) {
        if (includeTopInset) Spacer(Modifier.height(TopBarSpacing()))
        if (includeTopInset) {
            Spacer(Modifier.height(8.dp))
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Courses",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = courses.size.toString(),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = {
                Text(if (includeTopInset) "Find ${courses.size} courses" else "Find a course")
            },
            leadingIcon = {
                Icon(
                    painter = rememberSymbolPainter(MotionSymbols.ic_search),
                    contentDescription = null
                )
            },
            trailingIcon = if (query.isNotEmpty()) {
                {
                    IconButton(onClick = { query = "" }) {
                        Icon(
                            painter = rememberSymbolPainter(MotionSymbols.ic_close),
                            contentDescription = "Clear search"
                        )
                    }
                }
            } else {
                null
            },
            singleLine = true,
            shape = MaterialTheme.shapes.extraLarge
        )
        Spacer(Modifier.height(12.dp))

        if (filteredCourses.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "No matching courses",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            MotionLazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(2.dp),
                contentPadding = PaddingValues(bottom = 16.dp)
            ) {
                itemsIndexed(
                    items = filteredCourses,
                    key = { _, item ->
                        val course = item.value
                        "${course.optString("platformId")}|${course.optString("courseKey")}|${course.optString("name")}|${item.index}"
                    }
                ) { filteredIndex, item ->
                    val course = item.value
                    val selected = item.index == selectedIndex
                    MotionCard(
                        position = when {
                            filteredCourses.size == 1 -> MotionItemPosition.Alone
                            filteredIndex == 0 -> MotionItemPosition.Start
                            filteredIndex == filteredCourses.lastIndex -> MotionItemPosition.End
                            else -> MotionItemPosition.Middle
                        },
                        selected = selected,
                        containerColor = if (selected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainer
                        },
                        contentPadding = 0.dp,
                        modifier = Modifier.clickable(
                            onClickLabel = "Show grades for ${course.optString("name")}",
                            onClick = { onSelected(item.index) }
                        )
                    ) {
                        val rtl = isRtlText(course.optString("name"))
                        CompositionLocalProvider(
                            LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SubjectIcon(
                                    subject = course.optString("name"),
                                    assignment = "course",
                                    painter = courseIconPainter(course, providersById),
                                    size = 44.dp,
                                    iconSize = 24.dp
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = course.optString("name", stringResource(R.string.course)),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    courseSupportingText(course).takeIf { it.isNotBlank() }?.let { supportingText ->
                                        Text(
                                            text = supportingText,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (selected) {
                                                MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f)
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                if (selected) {
                                    Icon(
                                        painter = rememberSymbolPainter(MotionSymbols.ic_check),
                                        contentDescription = "Selected",
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GradesScreen(
    modifier: Modifier,
    preloadedCourses: List<JSONObject>,
    inbarAccessRequested: Boolean = false,
    isActive: Boolean = true,
    focusedProviderId: String? = null,
    focusedCourseKey: String? = null,
    focusedTerm: String? = null,
    onOpenCourse: ((com.feldman.scholix.CourseSection) -> Unit)? = null,
    includeTopInset: Boolean = true,
    onOpenAssignment: ((AppDest.OpenUAssignment) -> Unit)? = null,
) {
    val context = LocalContext.current
    var inbarRequestedByUser by remember { mutableStateOf(false) }
    val active by rememberUpdatedState(isActive)
    val navigationRequested by rememberUpdatedState(inbarAccessRequested)
    fun inbarAllowed() = active && (navigationRequested || inbarRequestedByUser)
    val canAccessInbar = inbarAllowed()
    val expressiveDesign by remember(context) { context.expressiveDesignFlow() }.collectAsState(initial = true)


    val currentYear = java.time.Year.now().value
    val currentMonth = java.time.LocalDate.now().monthValue

    val initialSemester = if (currentMonth in 9..12 || currentMonth == 1) "A" else "B"
    val initialYear = if (initialSemester == "A") currentYear + 1 else currentYear

    var semesterState by rememberSaveable { mutableStateOf(initialSemester) }
    var yearState by rememberSaveable { mutableIntStateOf(initialYear) }

    fun scopedCourses(values: List<JSONObject>) = values.filter { course ->
        (focusedProviderId == null || course.optString("platformId") == focusedProviderId) &&
            (focusedCourseKey == null || course.stableCourseKey() == focusedCourseKey) &&
            (focusedTerm == null || course.optString("term") == focusedTerm)
    }
    val scopedPreloadedCourses = scopedCourses(preloadedCourses)
    fun loadCourses(): List<JSONObject> {
        if (focusedProviderId == null) return PlatformStorage.getCourses(context)
        val provider = PlatformStorage.loadPlatforms(context).singleOrNull { it.id == focusedProviderId }
            ?: return emptyList()
        return scopedCourses(PlatformStorage.getProviderCourses(context, provider, fetchWebtopGrades = false))
    }
    var courses by remember { mutableStateOf(scopedPreloadedCourses) }
    var courseLoadInProgress by remember { mutableStateOf(false) }
    var courseLoadFinished by remember { mutableStateOf(scopedPreloadedCourses.isNotEmpty()) }
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var courseMenuExpanded by rememberSaveable { mutableStateOf(false) }
    var grades by remember { mutableStateOf(listOf<JSONObject>()) }
    var average by remember { mutableFloatStateOf(0f) }
    var isRefreshing by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(false) }
    var requestId by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    var finalGrade by remember { mutableStateOf<JSONObject?>(null) }

    var errorMessage by remember { mutableStateOf<String?>(null) }

    // Tracks which (course, year, semester) the current grades/errorMessage actually belong to,
    // so the UI can tell "no grades were found" apart from "haven't asked yet" without waiting on
    // LaunchedEffect to fire — that gap is what caused the raw-JSON debug text to flash before the
    // loading indicator appeared when switching from the courses spinner to a per-course fetch.
    var loadedKey by remember { mutableStateOf<String?>(null) }
    var loadedAt by remember { mutableStateOf(0L) }
    // The students-portal SSO session lapses well before the app is next opened.
    // We hold the credentials, so re-run the off-screen sign-in and retry the
    // request instead of showing "please re-login" for a recoverable session.
    // Providers by id, so a course with no subject icon can borrow its logo.
    var providersById by remember { mutableStateOf<Map<String, Platform>>(emptyMap()) }
    var inbarRelogin by remember { mutableStateOf<InbarPlatform?>(null) }
    var reloginAttempted by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        providersById = withContext(Dispatchers.IO) {
            runCatching {
                PlatformStorage.loadPlatforms(context).filter { focusedProviderId == null || it.id == focusedProviderId }.associateBy { it.id }
            }.getOrDefault(emptyMap())
        }
    }
    LaunchedEffect(canAccessInbar, providersById, courses.isEmpty()) {
        if (canAccessInbar && courses.isEmpty() && !reloginAttempted) {
            val account = providersById.values.filterIsInstance<InbarPlatform>()
                .firstOrNull { it.hasSavedLoginDetails() } ?: return@LaunchedEffect
            reloginAttempted = true
            isLoading = true
            try {
                val result = withContext(Dispatchers.IO) { account.getGrades("all", null, null) }
                if (!inbarAllowed()) return@LaunchedEffect
                if (result.optJSONObject(0)?.optString("error") == "login_failed") {
                    inbarRelogin = account
                } else {
                    courses = withContext(Dispatchers.IO) {
                        PlatformStorage.saveInbarLoginProgress(context, account)
                        loadCourses()
                    }
                    courseLoadFinished = true
                    isLoading = false
                    if (courses.isNotEmpty()) reloginAttempted = false
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                isLoading = false
                errorMessage = "Cannot reach the server.\nCheck your internet connection."
            }
        }
    }
    LaunchedEffect(isActive) {
        if (!isActive) {
            // An SMS sign-in left open has no result coming, so its spinner must not outlive it.
            if (inbarRelogin != null) {
                loadedKey = null
                isLoading = false
            }
            inbarRequestedByUser = false
            inbarRelogin = null
            reloginAttempted = false
        } else if (loadedKey != null && !isLoading && System.currentTimeMillis() - loadedAt > GRADES_STALE_MS) {
            // Coming back from a grade's own page keeps what is shown; only old grades load again.
            loadedKey = null
        }
    }
    var portalRelogin by remember { mutableStateOf<StudentsPortalPlatform?>(null) }
    val isWebtopScope = providersById[focusedProviderId ?: courses.getOrNull(selectedTab)?.optString("platformId")] is WebtopPlatform ||
        courses.getOrNull(selectedTab)?.optString("courseKey") == "Webtop"
    fun keyFor(course: JSONObject?, year: Int, semester: String) =
        course?.let {
            "${it.optString("courseKey").ifBlank { it.optString("name") }}|$year|${semester.lowercase()}|$canAccessInbar"
        }

    Log.d("GradesPage", "initial year: $initialYear | initial semester: $initialSemester")

    fun launchGradesRequest(
        context: Context,
        course: JSONObject,
        year: Int = initialYear,
        semester: String = initialSemester,
        onResult: (List<JSONObject>, Float, String?) -> Unit
    ) {
        // Cached-course/preload updates must not replace the active SMS challenge.
        if (inbarRelogin?.id == course.optString("platformId")) return
        val currentId = ++requestId
        isLoading = true
        grades = emptyList()
        average = 0f

        fun savedWebtopGrades(): Triple<List<JSONObject>, Float, JSONObject?>? {
            if (course.optInt("gradesYear") != year || !course.optString("gradesSemester").equals(semester, ignoreCase = true)) return null
            return course.optJSONArray("grades")?.let(::processGrades)
                ?.takeIf { (saved, _, final) -> saved.isNotEmpty() || final != null }
        }

        val fetch = scope.launch {
            var gradesArray = JSONArray()
            var list = emptyList<JSONObject>()
            var avg = 0f
            var finalGradeObj: JSONObject? = null
            var requestError: String? = null
            var requestPlatform: com.feldman.scholix.api.Platform? = null
            // The raw code, kept alongside the human-readable message so
            // recoverable failures can be told apart after the fact.
            var requestErrorCode: String? = null
            var assignmentWarning: String? = null

            try {
                withContext(Dispatchers.IO) {
                    val availablePlatforms = PlatformStorage.loadPlatforms(context)
                    val platformId = course.optString("platformId")
                    val platform = availablePlatforms.firstOrNull { it.id == platformId }
                        ?: if (focusedProviderId != null) null else availablePlatforms.getOrNull(course.optInt("index", -1))
                        ?: if (focusedProviderId != null) null else availablePlatforms.firstOrNull { p ->
                            val targetKey = course.optString("courseKey").ifBlank { course.optString("name") }
                            p.getCourses().any { c ->
                                val key = c.optString("courseKey").ifBlank { c.optString("name") }
                                key == targetKey || c.optString("id") == course.optString("id")
                            }
                        }
                        ?: if (focusedProviderId == null && availablePlatforms.size == 1) availablePlatforms.first() else null

                    requestPlatform = platform
                    if (platform == null) {
                        gradesArray = JSONArray()
                        requestError = "Could not find account for this course."
                    } else if (platform is InbarPlatform && !inbarAllowed()) {
                        // Startup displays saved grades without contacting Inbar or requesting SMS.
                        gradesArray = course.optJSONArray("grades") ?: JSONArray()
                    } else if (platform is OpenAUPlatform) {
                        val assignments = OpenUAssignmentsRepository(context, platform)
                        // OpenU's course site takes seconds to answer: show what was saved last
                        // time straight away, then replace it with the fresh answer.
                        if (assignments.hasAssignments(course.stableCourseKey())) {
                            val saved = processGrades(openUGradeRows(
                                assignments.cachedAssignments().filter { it.courseKey == course.stableCourseKey() },
                                platform.gradesFromCourse(course)))
                            if (saved.first.isNotEmpty() || saved.third != null) withContext(Dispatchers.Main) {
                                if (currentId == requestId) {
                                    onResult(saved.first, saved.second, null)
                                    finalGrade = saved.third
                                    isLoading = false
                                    loadedKey = keyFor(course, year, semester)
                                }
                            }
                        }
                        val liveSummary = platform.getGrades(course.stableCourseKey(), year, semester)
                        val summaryFailed = liveSummary.optJSONObject(0)?.has("error") == true
                        val currentCourse = if (summaryFailed) course else platform.getCourses()
                            .firstOrNull { it.stableCourseKey() == course.stableCourseKey() } ?: course
                        val summary = if (summaryFailed) platform.gradesFromCourse(course) else liveSummary
                        if (summaryFailed) assignmentWarning = "Could not refresh grades. Showing saved course information."
                        gradesArray = try {
                            openUGradeRows(assignments.refresh(currentCourse), summary)
                        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled
                        } catch (exception: Exception) {
                            val saved = assignments.cachedAssignments().filter { it.courseKey == course.stableCourseKey() }
                            val rows = if (saved.isNotEmpty()) openUGradeRows(saved, summary) else summary
                            if (rows.length() == 0) throw exception
                            assignmentWarning = "Could not refresh assignments. Showing saved information."
                            rows
                        }
                    } else {
                        val previousCookies = (platform as? WebtopPlatform)?.cookies
                        gradesArray = platform.getGrades(
                            course = course.optString("courseKey").ifBlank { course.optString("name") },
                            year = year,
                            semester = semester
                        )
                        if (platform is WebtopPlatform) PlatformStorage.saveWebtopSession(context, platform, previousCookies)
                    }

                    if (gradesArray.length() == 1) {
                        val first = gradesArray.optJSONObject(0)
                        if (first != null && first.has("error")) {
                            requestErrorCode = first.optString("error")
                            requestError = when (requestErrorCode) {
                                "server_unreachable" -> "Cannot reach the server.\nCheck your internet connection."
                                "login_failed" -> signInFailedMessage(requestPlatform)
                                else -> "Unknown error occurred while loading grades."
                            }
                        }
                    }

                    if (requestError == null) {
                        processGrades(gradesArray).let { (loadedGrades, loadedAverage, loadedFinalGrade) ->
                            list = loadedGrades
                            avg = loadedAverage
                            finalGradeObj = loadedFinalGrade
                        }
                    }
                }
            } catch (exception: kotlinx.coroutines.CancellationException) {
                throw exception
            } catch (exception: Exception) {
                Log.w("GradesPage", "Failed to load grades", exception)
                requestError = if (requestPlatform is com.feldman.scholix.api.platforms.GoogleClassroomPlatform)
                    exception.localizedMessage ?: "Could not load Google Classroom grades."
                else "Cannot reach the server.\nCheck your internet connection."
            }

            if (currentId == requestId) {
                val inbar = requestPlatform as? InbarPlatform
                if (requestErrorCode == "login_failed" && inbar != null &&
                    inbarAllowed() && inbar.hasSavedLoginDetails() && !reloginAttempted && inbarRelogin == null) {
                    reloginAttempted = true
                    inbarRelogin = inbar
                    isLoading = true
                    errorMessage = null
                    loadedKey = keyFor(course, year, semester)
                    return@launch
                }
                val portal = requestPlatform as? StudentsPortalPlatform
                if (requestErrorCode == "login_failed" && portal != null &&
                    portal.needsInteractiveRelogin() && !reloginAttempted
                ) {
                    // Keep the spinner up: the retry replaces this result.
                    Log.d("GradesPage", "portal session expired; re-signing in off-screen")
                    reloginAttempted = true
                    loadedKey = keyFor(course, year, semester)
                    portalRelogin = portal
                    return@launch
                }
                val webtop = requestPlatform as? WebtopPlatform
                if (requestError == null || webtop == null) {
                    course.put("grades", gradesArray)
                    if (webtop != null) course.put("gradesYear", year).put("gradesSemester", semester.lowercase())
                } else {
                    savedWebtopGrades()?.let { (savedGrades, savedAverage, savedFinal) ->
                        list = savedGrades
                        avg = savedAverage
                        finalGradeObj = savedFinal
                        requestError = "Could not refresh Webtop. Showing saved grades."
                    }
                }
                onResult(list, avg, requestError ?: assignmentWarning)
                finalGrade = finalGradeObj
                isLoading = false
                loadedKey = keyFor(course, year, semester)
                loadedAt = System.currentTimeMillis()
            }
        }
        if (isWebtopScope) scope.launch {
            val completed = withTimeoutOrNull(20_000L) { fetch.join(); true }
            if (completed != null || currentId != requestId) return@launch
            requestId++
            fetch.cancel()
            val saved = savedWebtopGrades()
            finalGrade = saved?.third
            onResult(saved?.first.orEmpty(), saved?.second ?: 0f,
                if (saved == null) "Webtop did not respond. Try signing in on Webtop." else "Could not refresh Webtop. Showing saved grades.")
            loadedKey = keyFor(course, year, semester)
            isLoading = false
        }
    }


    var sortBy by rememberSaveable { mutableStateOf("Date") }

    // A sign-in finished on Webtop's page replaced the saved session: load the grades again with it.
    val webtopSignIns = com.feldman.scholix.ui.WebtopSignIns.completed
    var handledWebtopSignIns by remember { mutableIntStateOf(webtopSignIns) }
    LaunchedEffect(courses, selectedTab, semesterState, yearState, canAccessInbar, isActive, webtopSignIns) {
        if (!isActive) return@LaunchedEffect
        if (inbarRelogin != null) return@LaunchedEffect
        if (webtopSignIns != handledWebtopSignIns) {
            handledWebtopSignIns = webtopSignIns
            reloginAttempted = false
            errorMessage = null
            loadedKey = null
        }
        val selectedCourse = courses.getOrNull(selectedTab)
        val selectedKey = keyFor(selectedCourse, yearState, semesterState)
        if (selectedCourse != null && selectedKey != loadedKey) {
            launchGradesRequest(
                context,
                selectedCourse,
                year = yearState,
                semester = semesterState.lowercase()
            ) { g, avg, err ->
                grades = g
                average = avg
                errorMessage = err
            }
        }
    }
    fun refreshCoursesIfEmpty() {
        if (courses.isEmpty() && !courseLoadInProgress) {
            courseLoadInProgress = true
            scope.launch(Dispatchers.IO) {
                val refreshed = try {
                    loadCourses()
                } catch (exception: Exception) {
                    Log.w("GradesPage", "Failed to load courses", exception)
                    arrayListOf()
                }
                withContext(Dispatchers.Main) {
                    if (refreshed.isNotEmpty()) {
                        courses = refreshed
                        selectedTab = 0
                    }
                    courseLoadInProgress = false
                    courseLoadFinished = true
                }
            }
        }
    }

    LaunchedEffect(preloadedCourses) {
        if (scopedPreloadedCourses.isNotEmpty()) {
            courses = scopedPreloadedCourses
            selectedTab = selectedTab.coerceIn(0, scopedPreloadedCourses.lastIndex)
            courseLoadFinished = true
        }
    }

    LaunchedEffect(webtopSignIns) {
        refreshCoursesIfEmpty()
    }

    // Silent students-portal session recovery: sign in again off-screen with the
    // stored credentials, then replay the request that hit the expired session.
    portalRelogin?.let { portal ->
        HiddenMoeLogin(
            username = portal.getUsername().orEmpty(),
            password = portal.getPassword().orEmpty()
        ) { cookies, csrt, error ->
            portalRelogin = null
            val course = courses.getOrNull(selectedTab)
            if (cookies == null || course == null) {
                Log.w("GradesPage", "portal re-login failed: " + (error ?: "no cookie"))
                isLoading = false
                errorMessage = signInFailedMessage(portal, error)
                return@HiddenMoeLogin
            }
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    portal.adoptSession(cookies, csrt).also { success ->
                        if (success) {
                            // loadPlatforms re-parses from storage, so swap our
                            // refreshed instance in by id before saving.
                            val platforms = PlatformStorage.loadPlatforms(context).toMutableList()
                            val index = platforms.indexOfFirst { it.id == portal.id }
                            if (index >= 0) platforms[index] = portal else platforms += portal
                            PlatformStorage.savePlatforms(context, platforms)
                        }
                    }
                }
                if (!ok) {
                    isLoading = false
                    errorMessage = signInFailedMessage(portal)
                    return@launch
                }
                launchGradesRequest(
                    context,
                    course,
                    year = yearState,
                    semester = semesterState.lowercase()
                ) { g, avg, err ->
                    grades = g
                    average = avg
                    errorMessage = err
                    // Allow another recovery later in the session, but only once
                    // this one actually worked -- otherwise a failing sign-in
                    // would retry itself forever.
                    if (err == null) reloginAttempted = false
                }
            }
        }
    }

    inbarRelogin?.takeIf { canAccessInbar }?.let { savedAccount ->
        val pending = remember(savedAccount) { savedAccount.forSmsLogin() }
        HiddenInbarLogin(account = pending,
            reuseSavedSession = { withContext(Dispatchers.IO) { PlatformStorage.restoreVerifiedInbarSession(context, pending) } },
            onSmsRequested = { account ->
                withContext(Dispatchers.IO) { PlatformStorage.saveInbarLoginProgress(context, account) }
            }, onResult = { account, error ->
                if (account != null) {
                    val selectedKey = courses.getOrNull(selectedTab)?.optString("courseKey")
                    val refreshed = withContext(Dispatchers.IO) {
                        PlatformStorage.saveInbarLoginProgress(context, account)
                        loadCourses()
                    }
                    inbarRelogin = null
                    providersById = providersById + (account.id to account)
                    courses = refreshed
                    selectedTab = refreshed.indexOfFirst {
                        it.optString("platformId") == account.id && it.optString("courseKey") == selectedKey
                    }.coerceAtLeast(0)
                    loadedKey = null
                    isLoading = false
                    errorMessage = null
                    reloginAttempted = false
                } else {
                    inbarRelogin = null
                    isLoading = false
                    errorMessage = error
                }
            })
    }

    if (courses.isEmpty()) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (!courseLoadFinished || inbarRelogin != null || isLoading) {
                GradesLoadingIndicator(modifier = Modifier.fillMaxSize(), offerWebtopSignIn = isWebtopScope)
            } else if (!canAccessInbar && providersById.values.any { it is InbarPlatform && it.hasSavedLoginDetails() }) {
                TextButton(onClick = { inbarRequestedByUser = true }) { Text("Load Inbar grades") }
            } else if (errorMessage != null) {
                val savedInbar = providersById.values.filterIsInstance<InbarPlatform>()
                    .firstOrNull { it.hasSavedLoginDetails() }
                PageProblem(errorMessage.orEmpty(), (savedInbar ?: providersById.values.singleOrNull())?.id,
                    retryLabel = "Retry login", onRetry = savedInbar?.let { inbar -> {
                        inbarRequestedByUser = true
                        inbarRelogin = inbar
                        isLoading = true
                        errorMessage = null
                    } })
            } else {
                Text(
                    text = stringResource(R.string.no_courses_available),
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center
                )
            }
        }
        return
    }
    else{
        val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
        val stillLoading = isLoading ||
            keyFor(courses.getOrNull(selectedTab), yearState, semesterState) != loadedKey

        Box(modifier = modifier.fillMaxSize()) {
        Row(modifier = Modifier.fillMaxSize()) {
            if (isLandscape && courses.size > 1) {
                CoursePickerPane(
                    courses = courses,
                    selectedIndex = selectedTab,
                    onSelected = {
                        if (providersById[courses.getOrNull(it)?.optString("platformId")] is InbarPlatform) inbarRequestedByUser = true
                        selectedTab = it
                    },
                    providersById = providersById,
                    modifier = Modifier
                        .width(280.dp)
                        .fillMaxHeight(),
                    includeTopInset = true
                )
                VerticalDivider(
                    modifier = Modifier.fillMaxHeight(),
                    color = MaterialTheme.colorScheme.outlineVariant
                )
            }
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(horizontal = 16.dp),
        ) {
            if (includeTopInset) Spacer(Modifier.height(TopBarSpacing()))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (!com.feldman.scholix.LocalProviderHeaderVisible.current && !isLandscape && courses.size > 1) {
                    Box(Modifier.weight(1f)) {
                        CoursePickerBar(
                            courses = courses, selectedIndex = selectedTab,
                            onSelected = {
                                if (providersById[courses.getOrNull(it)?.optString("platformId")] is InbarPlatform) inbarRequestedByUser = true
                                selectedTab = it
                            },
                            expanded = courseMenuExpanded, onExpandedChange = { courseMenuExpanded = it },
                            providersById = providersById
                        )
                    }
                } else {
                    Spacer(Modifier.weight(1f))
                }
                val selected = courses.getOrNull(selectedTab)
                val owner = providersById[selected?.optString("platformId")]
                if (selected != null && onOpenCourse != null && focusedCourseKey == null &&
                    (owner is com.feldman.scholix.api.platforms.OpenAUPlatform ||
                        owner is com.feldman.scholix.api.platforms.GoogleClassroomPlatform)) {
                    TextButton(onClick = { onOpenCourse(selected.courseDestination()) }) {
                        Text("Open course \u203a")
                    }
                }
            }

            val pullRefreshState = rememberPullToRefreshState()
            if (!canAccessInbar && providersById[courses.getOrNull(selectedTab)?.optString("platformId")] is InbarPlatform) {
                TextButton(onClick = { inbarRequestedByUser = true }) { Text("Load Inbar grades") }
            }
            var gradesViewportHeight by remember { mutableIntStateOf(0) }
            var gradesControlsHeight by remember { mutableIntStateOf(0) }
            val density = LocalDensity.current

            PullToRefreshBox(
                state = pullRefreshState,
                isRefreshing = isRefreshing,
                onRefresh = {
                    val selectedCourse = courses.getOrNull(selectedTab)
                    if (providersById[selectedCourse?.optString("platformId")] is InbarPlatform) inbarRequestedByUser = true
                    if (selectedCourse != null) {
                        launchGradesRequest(
                            context,
                            selectedCourse,
                            year = yearState,
                            semester = semesterState.lowercase()
                        ) { g, avg, err ->
                            grades = g
                            average = avg
                            errorMessage = err
                        }
                    } else {
                        refreshCoursesIfEmpty()
                    }
                },
                indicator = {
                    Indicator(
                        modifier = Modifier.align(Alignment.TopCenter),
                        isRefreshing = isRefreshing,
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        state = pullRefreshState
                    )
                },
                modifier = Modifier
                    .fillMaxSize()
                    .onSizeChanged { gradesViewportHeight = it.height },
                contentAlignment = Alignment.TopCenter
            ) {

                MotionLazyColumn(
                    modifier = Modifier
                        .fillMaxSize(),
                    contentPadding = PaddingValues(0.dp),
                ) {
                    item {
                        val selectedCourse = courses.getOrNull(selectedTab)
                        val showSemesterPicker = selectedCourse?.optBoolean("semesterPicker", false) == true

                        Column(
                            modifier = Modifier.onSizeChanged { gradesControlsHeight = it.height }
                        ) {
                            Spacer(Modifier.height(12.dp))

                            if (showSemesterPicker) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Box(modifier = Modifier.weight(1f)) {
                                        ChipPicker(
                                            label = stringResource(R.string.year),
                                            options = listOf(
                                                (currentYear - 1).toString(),
                                                currentYear.toString(),
                                                (currentYear + 1).toString()
                                            ),
                                            selected = yearState.toString(),
                                            optionIcon = { rememberSymbolPainter(name = MotionSymbols.ic_calendar_month) },
                                            onSelectedChange = { newYear ->
                                                if (providersById[selectedCourse?.optString("platformId")] is InbarPlatform) inbarRequestedByUser = true
                                                yearState = newYear.toInt()
                                                val selectedCourse = courses[selectedTab]
                                                launchGradesRequest(
                                                    context,
                                                    selectedCourse,
                                                    yearState,
                                                    semesterState.lowercase()
                                                ) { g, avg, err ->
                                                    grades = g
                                                    average = avg
                                                    errorMessage = err
                                                }
                                            }
                                        )
                                    }


                                    Box(modifier = Modifier.weight(1f)) {
                                        ChipPicker(
                                            label = stringResource(R.string.semester),
                                            options = listOf("A", "B"),
                                            selected = semesterState,
                                            optionIcon = { option ->
                                                rememberSymbolPainter(
                                                    name = if (option == "A") MotionSymbols.ic_looks_one else MotionSymbols.ic_looks_two
                                                )
                                            },
                                            onSelectedChange = { newSemester ->
                                                if (providersById[selectedCourse?.optString("platformId")] is InbarPlatform) inbarRequestedByUser = true
                                                semesterState = newSemester
                                                val selectedCourse = courses[selectedTab]
                                                launchGradesRequest(
                                                    context,
                                                    selectedCourse,
                                                    year = yearState,
                                                    semester = semesterState.lowercase()
                                                ) { g, avg, err ->
                                                    grades = g
                                                    average = avg
                                                    errorMessage = err
                                                }
                                            }
                                        )
                                    }
                                }
                                Spacer(Modifier.height(12.dp))
                            }

                            // Sort Filter
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                               ChipPicker(
                                   label = stringResource(R.string.sort_by),
                                   options = listOf("Date", "Grade"),
                                   selected = sortBy,
                                   optionIcon = { option ->
                                       rememberSymbolPainter(
                                           name = if (option == "Grade") MotionSymbols.ic_grade else MotionSymbols.ic_calendar_month
                                       )
                                   },
                                   onSelectedChange = { sortBy = it }
                               )
                            }

                            Spacer(Modifier.height(12.dp))
                        }

                        when {

                            stillLoading -> {}
                            grades.isNotEmpty() || finalGrade != null -> {
                                if (grades.any { it.optDouble("grade", Double.NaN).isFinite() }) {
                                MotionCard(
                                    position = MotionItemPosition.Alone,
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentPadding = 0.dp,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    val averageLabel = stringResource(R.string.average)
                                    val isRtl = isRtlText(averageLabel)
                                    CompositionLocalProvider(LocalLayoutDirection provides if (isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 16.dp, vertical = 20.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            MotionAutoSizeText(
                                                text = averageLabel,
                                                style = MaterialTheme.typography.titleLarge.copy(
                                                    fontWeight = FontWeight.Medium,
                                                    fontSize = 32.sp
                                                ),
                                                minFontSize = 18.sp,
                                                maxLines = 1,
                                                color = MaterialTheme.colorScheme.onPrimary,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )

                                            Spacer(Modifier.width(16.dp))

                                            MotionAutoSizeText(
                                                text = String.format("%.1f", average),
                                                style = MaterialTheme.typography.bodyLarge.copy(
                                                    fontFamily = if (expressiveDesign) MotionFonts.feldman(weight = 900) else null,
                                                    fontWeight = FontWeight.Black,
                                                    fontSize = 48.sp
                                                ),
                                                minFontSize = 24.sp,
                                                maxLines = 1,
                                                color = MaterialTheme.colorScheme.onPrimary,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                        }
                                    }
                                }

                                }
                                if (finalGrade != null) {
                                    Spacer(Modifier.height(MotionSectionDefaults.ItemSpacing))
                                    MotionCard(
                                        position = MotionItemPosition.Alone,
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentPadding = 0.dp,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        val finalGradeLabel = stringResource(R.string.final_grade)
                                        val isRtl = isRtlText(finalGradeLabel)
                                        CompositionLocalProvider(LocalLayoutDirection provides if (isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 16.dp, vertical = 20.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                MotionAutoSizeText(
                                                    text = finalGradeLabel,
                                                    style = MaterialTheme.typography.titleLarge.copy(
                                                        fontWeight = FontWeight.Medium,
                                                        fontSize = 32.sp
                                                    ),
                                                    minFontSize = 18.sp,
                                                    maxLines = 1,
                                                    color = MaterialTheme.colorScheme.onPrimary,
                                                    modifier = Modifier.weight(1f, fill = false)
                                                )
                                                Spacer(Modifier.width(16.dp))

                                                val finalGradeStr = finalGrade!!.optString("grade")
                                                val displayFinalGrade = finalGradeStr.toDoubleOrNull()?.let { d ->
                                                    if (d % 1.0 == 0.0) d.toLong().toString() else finalGradeStr
                                                } ?: finalGradeStr
                                                MotionAutoSizeText(
                                                    text = displayFinalGrade,
                                                    style = MaterialTheme.typography.bodyLarge.copy(
                                                        fontFamily = if (expressiveDesign) MotionFonts.feldman(weight = 900) else null,
                                                        fontWeight = FontWeight.Black,
                                                        fontSize = 48.sp,
                                                    ),
                                                    minFontSize = 24.sp,
                                                    maxLines = 1,
                                                    color = MaterialTheme.colorScheme.onPrimary,
                                                    modifier = Modifier.weight(1f, fill = false)
                                                )
                                            }
                                        }
                                    }
                                }

                                Spacer(Modifier.height(MotionSectionDefaults.ItemSpacing))
                            }
                            else -> {
                                val displayError = errorMessage
                                if (displayError == null) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(
                                                with(density) {
                                                    (gradesViewportHeight - gradesControlsHeight)
                                                        .coerceAtLeast(0)
                                                        .toDp()
                                                }
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        NoGradesCourseState(
                                            courseName = selectedCourse?.optString("name").orEmpty(),
                                            painter = selectedCourse?.let {
                                                courseIconPainter(it, providersById)
                                            }
                                        )
                                    }
                                } else {
                                    val courseProvider = providersById[selectedCourse?.optString("platformId")]
                                    val savedInbar = (courseProvider as? InbarPlatform)?.takeIf { it.hasSavedLoginDetails() }
                                    PageProblem(displayError, courseProvider?.id, modifier = Modifier.fillMaxWidth(),
                                        retryLabel = "Retry login", offerWebtopSignIn = isWebtopScope, onRetry = savedInbar?.let { inbar -> {
                                            inbarRequestedByUser = true
                                            inbarRelogin = inbar
                                            isLoading = true
                                            errorMessage = null
                                        } })
                                }
                            }

                        }

                    }
                    if (!stillLoading){
                        if ((grades.isNotEmpty() || finalGrade != null) && errorMessage != null) item {
                            Text(errorMessage!!, color = MaterialTheme.colorScheme.error)
                            if (isWebtopScope) {
                                WebtopReconnectButton()
                            }
                        }
                        val indexedGrades = grades.withIndex().toList()
                        val sortedGrades = if (sortBy == "Grade") {
                            indexedGrades.sortedByDescending {
                                it.value.optDouble("grade", Double.NEGATIVE_INFINITY)
                            }
                        } else {
                            indexedGrades.sortedWith(
                                compareBy<IndexedValue<JSONObject>> {
                                    it.value.optInt("assignmentOrder", Int.MAX_VALUE)
                                }.thenBy { it.index }
                            )
                        }
                        section(
                            items = sortedGrades,
                            key = { it.index },
                            contentType = { "grade" },
                            contentPadding = 0.dp,
                        ) { indexedGrade ->
                            val grade = indexedGrade.value
                            val rawSubject = grade.optString("subject", "Unknown")
                            val rawName = grade.optString("name", "")
                            val assignmentKey = grade.optString("assignmentKey")
                            val assignment = assignmentKey.takeIf { it.isNotBlank() }?.let {
                                AppDest.OpenUAssignment(courses.getOrNull(selectedTab)?.optString("platformId").orEmpty(), it,
                                    grade.optString("courseKey"), grade.optString("term"))
                            }

                            val rawTitle = if (rawName.isNotBlank()) rawName else rawSubject
                            val rawSubtitle = if (assignment != null) grade.optString("status").takeIf(String::isNotBlank)
                                else if (rawName.isNotBlank() && rawSubject.isNotBlank() && rawSubject != rawName) rawSubject else null

                            val isRtl = isRtlText("$rawTitle ${rawSubtitle.orEmpty()}")

                            val bidi = BidiFormatter.getInstance()
                            val title = bidi.unicodeWrap(rawTitle)
                            val subtitle = rawSubtitle?.let { bidi.unicodeWrap(it) }

                            CompositionLocalProvider(LocalLayoutDirection provides if (isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(if (assignment != null && onOpenAssignment != null) Modifier.clickable {
                                            onOpenAssignment(assignment)
                                        } else Modifier)
                                        .padding(
                                            start = 16.dp,
                                            top = 12.dp,
                                            end = 16.dp,
                                            bottom = 12.dp
                                        ),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    SubjectIcon(
                                        subject = rawSubject,
                                        assignment = rawName
                                    )
                                    Spacer(Modifier.width(12.dp))

                                    Column(
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(
                                            text = title,
                                            style = MaterialTheme.typography.titleLarge.copy(
                                                fontFamily = MotionFonts.feldman(weight = 500),
                                                fontWeight = FontWeight.Medium
                                            ),
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (!subtitle.isNullOrBlank()) {
                                            Text(
                                                text = subtitle,
                                                style = MaterialTheme.typography.titleMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (assignment != null && grade.optString("due").isNotBlank()) Text(
                                            "Due ${grade.optString("due")}", style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }

                                    Spacer(Modifier.width(8.dp))

                                    val gradeStr = grade.optString("grade", "-")
                                    val displayGrade = gradeStr.toDoubleOrNull()?.let { d ->
                                        if (d % 1.0 == 0.0) d.toLong().toString() else gradeStr
                                    } ?: gradeStr

                                    // An assignment without a grade yet shows no grade at all.
                                    if (assignment == null || !(gradeStr.isBlank() || gradeStr == "-")) Text(
                                        text = displayGrade,
                                        style = MaterialTheme.typography.bodyLarge.copy(
                                            fontFamily = MotionFonts.feldman(weight = 700, width = 50f),
                                            fontWeight = FontWeight.Bold
                                        ),
                                        color = gradeColor(gradeStr),
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.widthIn(min = 44.dp, max = 110.dp),
                                        autoSize = TextAutoSize.StepBased(
                                            minFontSize = 10.sp,
                                            maxFontSize = 54.sp,
                                            stepSize = 1.sp
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }

        }
        }
            if (stillLoading) {
                GradesLoadingIndicator(modifier = Modifier.fillMaxSize(), offerWebtopSignIn = isWebtopScope)
            }
        }
    }

}

fun processGrades(gradesArray: JSONArray): Triple<List<JSONObject>, Float, JSONObject?> {
    val list = mutableListOf<JSONObject>()
    var finalGrade: JSONObject? = null
    var sum = 0f
    var count = 0

    for (i in 0 until gradesArray.length()) {
        val grade = gradesArray.optJSONObject(i) ?: continue
        if (grade.optString("grade") == "null") continue

        if (grade.optString("type") == "final") {
            finalGrade = grade
            continue
        }

        val g = grade.optDouble("grade", Double.NaN)
        if (!g.isNaN() && (g != 0.0 || grade.has("points") || grade.has("assignmentKey"))) {
            sum += g.toFloat()
            count++
        }

        list.add(grade)
    }

    val avg = if (count > 0) sum / count else 0f
    return Triple(list.reversed(), avg, finalGrade)
}

/** Grades older than this load again when the page is shown again. */
private const val GRADES_STALE_MS = 10 * 60_000L
