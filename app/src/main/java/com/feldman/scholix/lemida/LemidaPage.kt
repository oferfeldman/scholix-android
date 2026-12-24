package com.feldman.scholix.lemida

import com.feldman.scholix.courses.courseScope
import com.feldman.motion.MotionDropdownMenuItem
import com.feldman.motion.MotionDropdown
import com.feldman.motion.MotionDropdownDefaults
import com.feldman.motion.MotionDropdownAnimation
import android.Manifest
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.feldman.motion.MotionScaffold
import com.feldman.motion.MotionSectionDefaults
import com.feldman.motion.MotionThemeDefaults
import com.feldman.scholix.R
import com.feldman.scholix.LocalAppState
import com.feldman.scholix.api.platforms.GoogleClassroomPlatform
import com.feldman.scholix.api.platforms.OpenAUPlatform
import com.feldman.scholix.openu.OpenUAssignmentsRepository
import com.feldman.scholix.ui.components.CoursePickerBar
import com.feldman.scholix.ui.components.SettingsTopBar
import com.feldman.scholix.openu.course.CourseRow
import com.feldman.scholix.openu.course.moduleLabel
import com.feldman.scholix.openu.course.moduleSymbol
import com.feldman.motion.rememberSymbolPainter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Composable
fun LemidaPage(searchQuery: String = "", onNavigate: com.feldman.motion.MotionNavigator,
               courseProviderId: String? = null, courseKey: String? = null, filesOnly: Boolean = false,
               onBack: (() -> Unit)? = null) {
    val context = LocalContext.current
    val repo = remember(context) { LemidaRepository(context) }
    val app = LocalAppState.current
    val providers = (if (courseProviderId == null) app.scopedPlatforms else app.platforms).filter { it is GoogleClassroomPlatform || it is OpenAUPlatform }
    val snapshot by repo.snapshots.collectAsStateWithLifecycle(initialValue = remember(repo) { repo.cachedSnapshot() })
    if (courseProviderId != null) {
        if (courseProviderId.startsWith("lemida:")) {
            if (!snapshot.loaded) {
                Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) { CircularProgressIndicator() }
            } else if (courseProviderId != "lemida:${snapshot.account}" ||
                snapshot.courses.none { it.id.toString() == courseKey }) {
                Text("This course is no longer available for the saved Lemida account.", Modifier.padding(24.dp))
            } else key(courseProviderId, courseKey, filesOnly) {
                LemidaPageContent(repo, searchQuery, coursePicker = {}, selectedCourseId = courseKey?.toIntOrNull(),
                    filesOnly = filesOnly, onBack = onBack, onOpenItem = { item ->
                        onNavigate(com.feldman.scholix.AppDest.LemidaAssignment(item.id, courseProviderId, courseKey.orEmpty()))
                    })
            }
        } else when (val provider = providers.firstOrNull { it.id == courseProviderId }) {
            is OpenAUPlatform -> com.feldman.scholix.openu.OpenUAssignmentsPage(provider, searchQuery, onNavigate,
                courseKey, coursePicker = {}, onCoursesChanged = {})
            is GoogleClassroomPlatform -> com.feldman.scholix.classroom.ClassroomHomeworkPage(provider, searchQuery,
                coursePicker = {}, selectedCourseId = courseKey, materialsOnly = filesOnly, onBack = onBack)
            else -> Text("This course account is no longer available.", Modifier.padding(24.dp))
        }
        return
    }
    val refreshedCourses = remember { mutableStateMapOf<String, List<JSONObject>>() }
    val cachedCourses = remember(app.preloadedCourses, app.platforms, app.selectedProviderId) {
        providers.associate { provider ->
            val saved = if (provider is OpenAUPlatform) OpenUAssignmentsRepository(context, provider).cachedCourses()
                else (provider as GoogleClassroomPlatform).coursesList.toList()
            provider.id to saved.ifEmpty { app.preloadedCourses.filter { it.optString("platformId") == provider.id } }
        }
    }
    val courses = providers.flatMap { provider ->
        (refreshedCourses[provider.id] ?: cachedCourses[provider.id]).orEmpty().map { course ->
            JSONObject(course.toString()).put("platformId", provider.id)
                .put("courseKey", course.optString("courseKey").ifBlank { course.optString("id") })
        }.ifEmpty { listOf(JSONObject().put("platformId", provider.id).put("courseKey", "")
            .put("name", provider.getName()).put("status", "Refresh to load courses")) }
    } + (if (app.selectedProviderId.isBlank() || app.selectedProviderId == "lemida") snapshot.courses.map { course ->
        JSONObject().put("platformId", "lemida").put("platformName", "Lemida")
            .put("courseKey", course.id.toString()).put("name", course.name)
    }.ifEmpty { listOf(JSONObject().put("platformId", "lemida").put("courseKey", "")
        .put("name", "Lemida").put("status", "Sign in to load courses")) } else emptyList())
    if (courses.isEmpty()) return
    var selectedKey by rememberSaveable { mutableStateOf("") }
    var expanded by remember { mutableStateOf(false) }
    val selectedIndex = courses.indexOfFirst { "${it.optString("platformId")}|${it.optString("courseKey")}" == selectedKey }.coerceAtLeast(0)
    val selectedCourse = courses[selectedIndex]
    val providerId = selectedCourse.optString("platformId")
    val courseKey = selectedCourse.optString("courseKey").takeIf { it.isNotBlank() }
    LaunchedEffect(providerId, courseKey) {
        selectedKey = "$providerId|${courseKey.orEmpty()}"
    }
    // On a wide screen this list stays beside an open course: follow that Lemida course instead of the first one.
    val openCourse = app.activePage?.courseScope()?.takeIf { it.providerId.startsWith("lemida:") }?.courseKey
    LaunchedEffect(openCourse) {
        if (openCourse != null && courses.any { it.optString("platformId") == "lemida" && it.optString("courseKey") == openCourse })
            selectedKey = "lemida|$openCourse"
    }
    val requestedAssignment by HomeworkLinks.pending.collectAsStateWithLifecycle()
    LaunchedEffect(requestedAssignment) {
        val request = requestedAssignment ?: return@LaunchedEffect
        val saved = repo.snapshots.first { it.loaded }
        val match = HomeworkLinks.match(request, saved.homework, saved.account)
        // Show the Lemida course of the requested assignment; LemidaPageContent then opens it.
        if (match != null) selectedKey = "lemida|${saved.courses.firstOrNull { it.id == match.courseId }?.id
            ?: saved.courses.firstOrNull()?.id ?: ""}"
        else HomeworkLinks.consume(request) // Not a Lemida assignment of this account: show the homework list.
    }
    val coursePicker: @Composable () -> Unit = {
        if (!com.feldman.scholix.LocalProviderHeaderVisible.current) CoursePickerBar(courses, selectedIndex, onSelected = { index ->
            courses.getOrNull(index)?.let { selectedKey = "${it.optString("platformId")}|${it.optString("courseKey")}" }
        }, expanded = expanded, onExpandedChange = { expanded = it }, providersById = providers.associateBy { it.id })
    }
    key(providerId) {
        when (val selected = providers.firstOrNull { it.id == providerId }) {
            is OpenAUPlatform -> if (filesOnly && courseKey != null) {
                com.feldman.scholix.openu.course.OpenUCourseSection(selected, courseKey,
                    com.feldman.scholix.courses.CourseSectionKind.FILES, onNavigate, onBack ?: {},
                    coursePicker = coursePicker)
            } else com.feldman.scholix.openu.OpenUAssignmentsPage(selected, searchQuery, onNavigate,
                courseKey, coursePicker, onCoursesChanged = { refreshedCourses[providerId] = it; app.onCourseCacheChanged() })
            is GoogleClassroomPlatform -> com.feldman.scholix.classroom.ClassroomHomeworkPage(selected, searchQuery,
                coursePicker, selectedCourseId = courseKey, materialsOnly = filesOnly, onCoursesChanged = { refreshedCourses[providerId] = it; app.onCourseCacheChanged() })
            // Under the provider bar this page's own picker is hidden, and it silently kept the first course.
            // Lemida's main page lists every course, with its course chips to narrow it down.
            else -> if (com.feldman.scholix.LocalProviderHeaderVisible.current)
                LemidaPageContent(repo, searchQuery, coursePicker = null, selectedCourseId = app.lemidaCourse,
                    filesOnly = filesOnly, onCourseFilterChange = app.onLemidaCourseChanged,
                    onOpenItem = { item -> onNavigate(com.feldman.scholix.AppDest.LemidaAssignment(item.id)) },
                    onOpenCourse = { id -> onNavigate(com.feldman.scholix.AppDest.LemidaCourse(id)) })
            else LemidaPageContent(repo, searchQuery, coursePicker, selectedCourseId = courseKey?.toIntOrNull(), filesOnly = filesOnly)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LemidaPageContent(repo: LemidaRepository, searchQuery: String = "", coursePicker: (@Composable () -> Unit)? = null,
                               selectedCourseId: Int? = null, filesOnly: Boolean = false, onBack: (() -> Unit)? = null,
                               /** Shares the course chips' choice with the provider bar above the page. */
                               onCourseFilterChange: ((Int?) -> Unit)? = null,
                               /** Opens an activity's details as a page of its own; inline when absent. */
                               onOpenItem: ((Homework) -> Unit)? = null,
                               /** Opens a course as a page of its own; in place when absent. */
                               onOpenCourse: ((Int) -> Unit)? = null) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val syncing by repo.syncing.collectAsStateWithLifecycle()
    val snapshot by repo.snapshots.collectAsStateWithLifecycle(initialValue = remember(repo) { repo.cachedSnapshot() })
    val homework = snapshot.homework
    val courses = snapshot.courses
    val status = snapshot.status
    val updated = snapshot.updated
    val enabled = snapshot.enabled
    val needsLogin = snapshot.needsLogin
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var courseFilter by rememberSaveable(selectedCourseId) { mutableStateOf(selectedCourseId) }
    var typeFilter by rememberSaveable { mutableStateOf("all") }
    var contentFilter by rememberSaveable { mutableStateOf("all") }
    var editingFilters by remember { mutableStateOf(false) }
    val favourites = rememberLemidaFavourites()
    val workFilters = rememberLemidaQuickFilters("work", listOf(LemidaContent.FAVOURITES) + LemidaActivities.groups + LemidaActivities.RECITATIONS)
    val contentFilters = rememberLemidaQuickFilters("content", listOf(LemidaContent.FAVOURITES) + LemidaContent.categories)
    var query by rememberSaveable { mutableStateOf("") }
    var options by remember { mutableStateOf(false) }
    val exportHomework = rememberHomeworkExportAction()
    var materialFile by remember { mutableStateOf<java.io.File?>(null) }
    var materialName by remember { mutableStateOf("") }
    var openMaterialItem by remember { mutableStateOf<LemidaMaterial?>(null) }
    var openingMaterial by remember { mutableStateOf<String?>(null) }
    var materialError by remember { mutableStateOf<String?>(null) }
    val materialScope = rememberCoroutineScope()
    var openFolderId by rememberSaveable { mutableStateOf<String?>(null) }
    // Headings and sections the user opened or folded, against how each starts out.
    var flipped by rememberSaveable { mutableStateOf(listOf<String>()) }
    fun flip(key: String) { flipped = if (key in flipped) flipped - key else flipped + key }
    // A saved copy opens at once; one saved a while ago is then compared with Lemida.
    LaunchedEffect(materialFile) {
        val shown = materialFile ?: return@LaunchedEffect
        val url = openMaterialItem?.url ?: return@LaunchedEffect
        repo.newerFile(url, shown)?.let { if (materialFile == shown) materialFile = it }
    }
    fun openMaterial(material: LemidaMaterial) {
        // Assignments, quizzes and other work listed in a course open their Scholix details.
        homework.firstOrNull { it.id == material.id && LemidaActivities.hasDetailPage(it.type) }?.let { work ->
            if (onOpenItem != null) onOpenItem(work) else selectedId = work.id
            return
        }
        if (material.type == "folder") { openFolderId = material.id; return }
        // A folder's file has no page of its own on Lemida; its folder does.
        val folder = material.id.substringBefore('/').takeIf { it != material.id }?.let { id -> snapshot.materials.firstOrNull { it.id == id } }
        fun onLemida() = context.startActivity(com.feldman.scholix.browser.ScholixBrowserActivity.intent(context, (folder ?: material).url, material.title))
        if (folder != null && !LemidaFolder.isPdf(material)) { onLemida(); return }
        if (material.type != "resource") { onLemida(); return }
        if (openingMaterial != null) return
        materialScope.launch {
            openingMaterial = material.id; materialError = null
            try { val file = repo.openMaterial(material); materialName = material.title; openMaterialItem = material; materialFile = file }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: LemidaSessionExpired) { materialError = e.message ?: "Sign in to Lemida again to open this file." }
            // Slides and documents aren't PDFs; Lemida's own page offers them.
            catch (e: Exception) { onLemida() }
            finally { openingMaterial = null }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val login = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        // A completed sign-in may change accounts. Return to the freshly loaded list.
        if (result.resultCode == android.app.Activity.RESULT_OK) selectedId = null
    }
    val signInScope = rememberCoroutineScope()
    fun reconnect() {
        // Starting over would cancel a sign-in that may already have asked for its one text.
        if (repo.syncing.value) return
        signInScope.launch {
            val automatic = withContext(Dispatchers.IO) { LemidaSignInStore(context).canRecover() } &&
                !repo.status().startsWith("Open Sign in to Lemida")
            if (automatic) LemidaSyncWorker.refresh(context, manual = true)
            else login.launch(Intent(context, LemidaLoginActivity::class.java))
        }
    }
    LaunchedEffect(homework, courses, snapshot.loaded, courseFilter, selectedId) {
        if (!snapshot.loaded) return@LaunchedEffect
        if (courseFilter != null && courses.none { it.id == courseFilter }) { courseFilter = null; onCourseFilterChange?.invoke(null) }
        if (selectedId != null && homework.none { it.id == selectedId }) selectedId = null
    }
    val requestedAssignment by HomeworkLinks.pending.collectAsStateWithLifecycle()
    LaunchedEffect(requestedAssignment, homework, snapshot.loaded, snapshot.account) {
        val request = requestedAssignment ?: return@LaunchedEffect
        if (!snapshot.loaded) return@LaunchedEffect
        HomeworkLinks.match(request, homework, snapshot.account)?.let { if (onOpenItem != null) onOpenItem(it) else selectedId = it.id }
        HomeworkLinks.consume(request)
    }
    homework.firstOrNull { it.id == selectedId }?.let { item ->
        key(snapshot.account, item.id) {
            LemidaHomeworkDetail(item, repo, snapshot.account, onBack = { selectedId = null }, onReconnect = {
                reconnect()
            })
        }
        return
    }
    LaunchedEffect(lifecycle) {
        lifecycle.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val canRecover = withContext(Dispatchers.IO) { LemidaSignInStore(context).canRecover() }
            if (repo.enabled() && (!repo.needsLogin() || canRecover) && !repo.syncing.value) LemidaSyncWorker.refresh(context)
        }
    }
    if (!snapshot.loaded) {
        Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) { CircularProgressIndicator() }
        return
    }
    fun inFilter(filter: String, id: String, group: String) =
        filter == "all" || (filter == LemidaContent.FAVOURITES && favourites.isItem(id)) || group == filter
    // Assignment attachments on the course content page follow its Files and Favourites filters.
    val attachmentFilter = if (contentFilter == "all" || contentFilter == "Files") "all" else contentFilter
    val visible = remember(homework, courseFilter, typeFilter, attachmentFilter, query, searchQuery, filesOnly, snapshot.updated, favourites.items) { homework.filter { (courseFilter == null || it.courseId == courseFilter) &&
        (if (filesOnly) inFilter(attachmentFilter, it.id, "") else inFilter(typeFilter, it.id, LemidaActivities.group(it.type))) &&
        (!filesOnly || repo.cachedDetail(it)?.pdfs?.isNotEmpty() == true) &&
        it.matchesSearch(query, searchQuery) } }
    val materials = remember(snapshot.materials, courseFilter, contentFilter, query, searchQuery, filesOnly, favourites.items) {
        if (!filesOnly) emptyList() else snapshot.materials.filter {
            (courseFilter == null || it.courseId == courseFilter) && inFilter(contentFilter, it.id, LemidaContent.category(it.type)) &&
                it.matchesSearch(query, searchQuery)
        }
    }
    // Each course's recitation sheets, slides and recordings sit beside its homework.
    val recitations = remember(snapshot.materials, homework, courseFilter, typeFilter, query, searchQuery, filesOnly, favourites.items) {
        if (filesOnly) emptyList() else {
            val work = homework.map { it.id }.toSet()
            snapshot.materials.filter { it.id !in work && (courseFilter == null || it.courseId == courseFilter) &&
                LemidaActivities.isRecitation(it.type, it.title, it.section) &&
                inFilter(typeFilter, it.id, LemidaActivities.RECITATIONS) && it.matchesSearch(query, searchQuery) }
        }
    }
    // One search finds everything: the assignment list also shows matching course content.
    val searching = query.isNotBlank() || searchQuery.isNotBlank()
    val alsoInCourses = remember(snapshot.materials, homework, courseFilter, query, searchQuery, filesOnly) {
        if (filesOnly || !searching) emptyList() else {
            val work = homework.map { it.id }.toSet()
            val shown = recitations.map { it.id }.toSet()
            snapshot.materials.filter { it.id !in work && it.id !in shown && (courseFilter == null || it.courseId == courseFilter) && it.matchesSearch(query, searchQuery) }.take(40)
        }
    }
    val now = remember(snapshot) { System.currentTimeMillis() }
    val upcoming = remember(homework, snapshot.timeline, now) { LemidaDue.upcoming(homework, snapshot.timeline, now, detail = repo::cachedDetail) }
    // Without a search or a filter, course content is a page of courses, and each course a page of its sections.
    val organised = filesOnly && !searching && contentFilter == "all" && courses.isNotEmpty() && updated > 0L
    val coursesHome = organised && courseFilter == null
    val courseOverview = courses.firstOrNull { it.id == courseFilter }?.takeIf { organised && materials.isNotEmpty() }
    val sameNames = remember(courses) { courses.groupingBy { it.name }.eachCount().filterValues { it > 1 }.keys }
    fun card(course: LemidaCourse, withTerm: Boolean = false): LemidaCourseCard {
        val content = snapshot.materials.filter { it.courseId == course.id && !it.isText }
        val work = homework.count { it.courseId == course.id }
        return LemidaCourseCard(course, summary = listOfNotNull(
            LemidaOrganizer.term(course.start)?.name?.takeIf { withTerm },
            course.shortName.takeIf { course.name in sameNames && it.isNotBlank() },
            countLabel(content.size, "item").takeIf { content.isNotEmpty() },
            countLabel(work, "assignment").takeIf { work > 0 },
        // Isolated left-to-right, so the English counts keep their order under a Hebrew name.
        ).joinToString(" · ").ifBlank { "Nothing posted yet" }.let { "\u2066$it\u2069" },
            due = upcoming.firstOrNull { it.first.courseId == course.id }?.let { (item, due) -> "\u2066${due.label(now)}\u2069 · ${item.title}" },
            newest = LemidaOrganizer.newest(content, 1).firstOrNull()?.title)
    }
    // A course chosen in the bar above is left with Back, like one opened from its card.
    BackHandler(enabled = filesOnly && onCourseFilterChange != null && courseFilter != null) {
        courseFilter = null; onCourseFilterChange?.invoke(null)
    }
    val inCourse = { id: Int -> courseFilter == null || id == courseFilter }
    val workChips = workFilters.chosen.filter { chip ->
        if (chip == LemidaContent.FAVOURITES) homework.any { inCourse(it.courseId) && favourites.isItem(it.id) } ||
            snapshot.materials.any { inCourse(it.courseId) && favourites.isItem(it.id) && LemidaActivities.isRecitation(it.type, it.title, it.section) }
        else if (chip == LemidaActivities.RECITATIONS) snapshot.materials.any { inCourse(it.courseId) && LemidaActivities.isRecitation(it.type, it.title, it.section) }
        else homework.any { inCourse(it.courseId) && LemidaActivities.group(it.type) == chip }
    }
    val contentChips = contentFilters.chosen.filter { chip ->
        if (chip == LemidaContent.FAVOURITES) snapshot.materials.any { inCourse(it.courseId) && favourites.isItem(it.id) }
        else snapshot.materials.any { inCourse(it.courseId) && LemidaContent.category(it.type) == chip }
    }
    // A filter that was hidden or no longer matches anything shows everything again.
    LaunchedEffect(workChips, contentChips) {
        if (typeFilter != "all" && typeFilter !in workChips) typeFilter = "all"
        if (contentFilter != "all" && contentFilter !in contentChips) contentFilter = "all"
    }
    if (editingFilters) {
        val target = if (filesOnly) contentFilters else workFilters
        LemidaQuickFiltersDialog(all = if (filesOnly) listOf(LemidaContent.FAVOURITES) + LemidaContent.categories
            else listOf(LemidaContent.FAVOURITES) + LemidaActivities.groups + LemidaActivities.RECITATIONS, chosen = target.chosen,
            onDismiss = { editingFilters = false }, onSave = { target.save(it); editingFilters = false },
            onReset = { target.reset(); editingFilters = false })
    }
    @Composable
    fun com.feldman.motion.MotionSectionScope.ContentRow(material: LemidaMaterial, withCourse: Boolean = false, withSection: Boolean = false) {
        val kind = moduleName(material.type)
        StarredRow(title = material.title, key = material.id, onClick = { openMaterial(material) },
            icon = rememberSymbolPainter(moduleSymbol(material.type)),
            starred = favourites.isItem(material.id), onStar = { favourites.toggleItem(material.id) },
            description = when {
                openingMaterial == material.id -> "Opening…"
                withCourse -> listOf(kind, material.course, material.section).filter { it.isNotBlank() }.joinToString(" · ")
                withSection -> listOf(kind, material.section).filter { it.isNotBlank() }.joinToString(" · ")
                else -> kind
            })
    }
    @Composable
    fun com.feldman.motion.MotionSectionScope.DueRow(item: Homework, due: LemidaDue, withCourse: Boolean) {
        val color = courseColor(item.courseId)
        StarredRow(title = item.title, key = "due:${item.id}", icon = rememberSymbolPainter(com.feldman.motion.MotionSymbols.ic_event),
            iconStyle = MotionSectionDefaults.iconStyle(containerColor = color.color, contentColor = color.onColor),
            starred = favourites.isItem(item.id), onStar = { favourites.toggleItem(item.id) },
            description = listOfNotNull(due.label(now), item.course.takeIf { withCourse }).joinToString(" · "),
            onClick = { if (onOpenItem != null) onOpenItem(item) else selectedId = item.id })
    }
    Box(Modifier.fillMaxSize()) {
    MotionScaffold(modifier = Modifier.fillMaxSize(), topBar = { if (filesOnly && !com.feldman.scholix.LocalProviderHeaderVisible.current) SettingsTopBar(if (selectedCourseId != null) "Course" else "Course content", onBack) }) {
        if (!filesOnly && onBack != null) Item { com.feldman.motion.MotionBackButton(onClick = onBack) }
        if (coursePicker != null && !com.feldman.scholix.LocalProviderHeaderVisible.current) Item { coursePicker() }
        if (filesOnly) courses.firstOrNull { it.id == courseFilter }?.let { course ->
            Item { CourseHeader(card(course, withTerm = true), favourites.isCourse(course.id), { favourites.toggleCourse(course.id) }) {
                context.startActivity(com.feldman.scholix.browser.ScholixBrowserActivity.intent(context,
                    "${LemidaParser.BASE}/course/view.php?id=${course.id}", course.name))
            } }
        }
        Item {
            LemidaHomeworkFilters(
                count = visible.size, updated = updated, courses = favourites.starredFirst(courses) { it.id },
                query = query, onQueryChange = { query = it },
                courseFilter = courseFilter, onCourseChange = { courseFilter = it; onCourseFilterChange?.invoke(it) },
                typeFilter = if (filesOnly) contentFilter else typeFilter,
                onTypeChange = { if (filesOnly) contentFilter = it else typeFilter = it },
                groups = if (filesOnly) contentChips else workChips,
                automaticUpdates = enabled,
                showCourseFilters = coursePicker == null && !filesOnly,
                showTypeFilters = !coursesHome,
                searchLabel = if (coursesHome) "Search all courses" else if (filesOnly) "Search this course" else "Search Lemida",
                starredCourses = favourites.courses,
                onEditFilters = { editingFilters = true },
                // Refresh and Lemida's options sit beside the search box rather than on a row of their own.
                actions = {
            IconButton(onClick = { LemidaSyncWorker.refresh(context, manual = true) }, enabled = updated > 0L && !syncing && !needsLogin) {
                if (syncing) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                else Icon(Icons.Default.Refresh, "Refresh")
            }
            Box {
                MotionDropdown<Unit>(options = emptyList(), selected = null, onSelected = {},
                    expanded = options, onExpandedChange = { options = it },
                    menu = MotionDropdownDefaults.menu(animation = MotionDropdownAnimation.Transform, matchAnchorWidth = false),
                    sizes = MotionDropdownDefaults.sizes(menuMinWidth = 240.dp, menuMaxWidth = 320.dp),
                    anchorContent = { _, toggle -> IconButton(onClick = toggle) {
                        Icon(Icons.Default.MoreVert, "Assignment settings")
                    } }, menuHeader = {
                    MotionDropdownMenuItem(text = { Text("Save homework for PC") }, onClick = {
                        options = false
                        exportHomework()
                    })
                    MotionDropdownMenuItem(text = { Text(if (LemidaSignInStore(context).enabled()) "Pause automatic sign-in" else "Resume automatic sign-in") }, onClick = {
                        LemidaSignInStore(context).apply { setEnabled(!enabled()) }
                        options = false
                    })
                    MotionDropdownMenuItem(text = { Text("Automatic sign-in") }, onClick = {
                        options = false
                        login.launch(Intent(context, LemidaLoginActivity::class.java).putExtra("edit_sign_in_details", true))
                    })
                    MotionDropdownMenuItem(text = { Text("Reconnect Lemida") }, enabled = !syncing, onClick = {
                        options = false
                        reconnect()
                    })
                    MotionDropdownMenuItem(text = { Text("Open sign-in screen") }, onClick = {
                        options = false
                        login.launch(Intent(context, LemidaLoginActivity::class.java))
                    })
                    MotionDropdownMenuItem(text = { Text(if (enabled) "Pause automatic updates" else "Resume automatic updates") }, onClick = {
                        val next = !enabled; repo.setEnabled(next); options = false
                        if (next) { permission.launch(Manifest.permission.POST_NOTIFICATIONS); LemidaSyncWorker.schedule(context); LemidaSyncWorker.refresh(context, manual = true) }
                    })
                })
            }
                },
            )
        }
        if (signingIn(syncing, updated, needsLogin)) Section {
            PageItem(title = "Signing in to Lemida…", description = "Scholix does this by itself; nothing to tap",
                icon = painterResource(R.drawable.ic_docs), onClick = {})
        } else if (updated == 0L || needsLogin) Section {
            PageItem(title = "Sign in to Lemida", description = "Connect to resume assignment updates", icon = painterResource(R.drawable.ic_docs), onClick = {
                permission.launch(Manifest.permission.POST_NOTIFICATIONS); reconnect()
            })
        }
        if (status.startsWith("Update failed")) Item { Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        if (!filesOnly && !searching && typeFilter == "all") upcoming.filter { inCourse(it.first.courseId) }.takeIf { it.isNotEmpty() }?.let { soon ->
            Title("Due soon")
            Section { soon.forEach { (item, due) -> DueRow(item, due, withCourse = courseFilter == null) } }
        }
        if (coursesHome) {
            LemidaOrganizer.groups(courses, favourites.courses, snapshot.materials, homework, now).forEach { group ->
                val key = "group:${group.title}"
                val open = group.folded == (key in flipped)
                Item { FoldHeading(group.title, open, Modifier.padding(top = 8.dp), detail = countLabel(group.courses.size, "course").takeIf { !open }) { flip(key) } }
                Item(visible = open) {
                    CourseCards(group.courses.map { card(it) }, favourites) { id ->
                        if (onOpenCourse != null) onOpenCourse(id) else { courseFilter = id; onCourseFilterChange?.invoke(id) }
                    }
                }
            }
            val starredItems = remember(snapshot.materials, favourites.items, openFolderId) {
                (snapshot.materials + snapshot.materials.filter { it.type == "folder" }.flatMap { repo.cachedFolder(it).orEmpty() })
                    .filter { favourites.isItem(it.id) }
            }
            if (starredItems.isNotEmpty()) {
                Title("Starred items")
                Section { starredItems.forEach { material -> ContentRow(material, withCourse = true) } }
            }
        } else if (courseOverview != null) {
            val course = courseOverview
            materialError?.let { message -> Item { Text(message, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(12.dp)) } }
            upcoming.filter { it.first.courseId == course.id }.takeIf { it.isNotEmpty() }?.let { soon ->
                Title("Due soon")
                Section { soon.forEach { (item, due) -> DueRow(item, due, withCourse = false) } }
            }
            val sections = remember(materials) { LemidaOrganizer.sections(materials) }
            val current = remember(sections) { LemidaOrganizer.current(sections) }
            if (materials.size > 8) {
                Title("Newest")
                Section { LemidaOrganizer.newest(materials).forEach { material -> ContentRow(material, withSection = true) } }
            }
            // Lemida's own sections in the lecturer's order, folded to their names; the one last added to starts open.
            if (sections.size > 1) Title("Everything in the course")
            sections.forEach { section ->
                val key = "section:${course.id}:${section.index}"
                val open = (section == current || sections.size == 1) != (key in flipped)
                Item { FoldHeading(section.title, open, Modifier.padding(top = 4.dp), detail = countLabel(section.items.size, "item"), prominent = true) { flip(key) } }
                Section(visible = open) { section.items.forEach { material -> ContentRow(material) } }
            }
        } else if (filesOnly) {
            if (materials.isEmpty()) Item {
                Column(Modifier.padding(12.dp)) {
                    Text(when {
                        updated == 0L -> "Connect Lemida to see your courses' content."
                        snapshot.materials.isEmpty() -> "Course content appears after the next Lemida update. Tap Refresh to update now."
                        else -> "Nothing in your courses matches."
                    })
                    if (selectedCourseId != null) TextButton(onClick = {
                        context.startActivity(com.feldman.scholix.browser.ScholixBrowserActivity.intent(context,
                            "${LemidaParser.BASE}/course/view.php?id=$selectedCourseId", "Course files"))
                    }) { Text("Browse the course on Lemida") }
                }
            }
            materialError?.let { message -> Item { Text(message, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(12.dp)) } }
            // Lemida's own course sections ("הרצאות", "תרגולים", "לוח"), in the course's order.
            materials.groupBy { it.courseId }.entries
                .sortedByDescending { (_, items) -> items.maxOf { it.id.substringAfterLast(':').toLongOrNull() ?: 0L } }
                .let { favourites.starredFirst(it) { entry -> entry.key } }
                .forEach { (courseId, inCourse) ->
                if (courseFilter == null) Item { CourseHeading(inCourse.first().course, favourites.isCourse(courseId)) { favourites.toggleCourse(courseId) } }
                inCourse.groupBy { it.sectionIndex to it.section }.forEach { (section, items) ->
                    Item { Text("${section.second.ifBlank { "General" }} · ${items.size}", style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(start = 12.dp, top = 12.dp, bottom = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    Section { items.forEach { material -> ContentRow(material) } }
                }
            }
            if (visible.isNotEmpty()) Title("Assignment attachments")
        }
        if (!organised && visible.isEmpty() && recitations.isEmpty() && !(filesOnly && materials.isNotEmpty())) Item { Text(when {
            updated == 0L -> "Connect Lemida to see your assignments."
            filesOnly -> "No saved PDF attachments in this course yet."
            homework.isEmpty() -> "No assignments available yet. New activities will appear after an update."
            courseFilter != null && homework.none { it.courseId == courseFilter } -> "No assignments in this course yet. New activities will appear automatically."
            alsoInCourses.isNotEmpty() -> "No assignments match."
            else -> "No assignments match. Try another search or choose All courses and All."
        }, modifier = Modifier.padding(24.dp)) }
        // Courses with the newest activity first, so this semester's courses lead and finished ones follow.
        val recitationsByCourse = recitations.groupBy { it.courseId }
        val workByCourse = visible.groupBy { it.courseId }
        // Finished semesters stay folded to their course names until they're wanted.
        val currentTerm = courses.mapNotNull { LemidaOrganizer.term(it.start) }.filter { it.startsBefore(now) }.maxOrNull()
        if (!organised) (workByCourse.keys + recitationsByCourse.keys).toList().sortedByDescending { courseId ->
            maxOf(workByCourse[courseId]?.maxOf { LemidaActivities.recency(it) } ?: 0L,
                recitationsByCourse[courseId]?.maxOf { it.id.substringAfterLast(':').toLongOrNull() ?: 0L } ?: 0L)
        }.sortedBy { id -> if (courses.firstOrNull { it.id == id }.isFinished(currentTerm)) 1 else 0 }.let { favourites.starredFirst(it) { id -> id } }
            .forEach { courseId ->
            val group = workByCourse[courseId].orEmpty()
            val color = MotionThemeDefaults.VibrantIconBackgrounds[Math.floorMod(courseId, MotionThemeDefaults.VibrantIconBackgrounds.size)]
            val courseName = group.firstOrNull()?.course ?: recitationsByCourse[courseId].orEmpty().first().course
            val foldable = !searching && courseFilter == null && !filesOnly
            val finished = courses.firstOrNull { it.id == courseId }.isFinished(currentTerm)
            val open = !foldable || finished == ("work:$courseId" in flipped)
            Item { CourseHeading(courseName, favourites.isCourse(courseId), open = open.takeIf { foldable },
                detail = countLabel(group.size + recitationsByCourse[courseId].orEmpty().size, "item"),
                onOpenChange = { flip("work:$courseId") }) { favourites.toggleCourse(courseId) } }
            if (open) LemidaActivities.groups.forEach { label ->
                val items = group.filter { LemidaActivities.group(it.type) == label }.sortedWith(compareBy<Homework> {
                    Regex("\\d+").find(it.title)?.value?.toIntOrNull() ?: Int.MAX_VALUE
                }.thenBy { it.title })
                if (items.isNotEmpty()) {
                    Item { Text("$label · ${items.size}", style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(start = 12.dp, top = 12.dp, bottom = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    Section { items.forEach { item ->
                        StarredRow(key = item.id, title = item.title,
                            description = item.dates.ifBlank { LemidaDue.of(item, snapshot.timeline)?.label(now).orEmpty() }.takeIf { it.isNotBlank() },
                            icon = rememberSymbolPainter(moduleSymbol(item.type)),
                            iconStyle = MotionSectionDefaults.iconStyle(containerColor = color.color, contentColor = color.onColor),
                            starred = favourites.isItem(item.id), onStar = { favourites.toggleItem(item.id) },
                            onClick = { if (onOpenItem != null) onOpenItem(item) else selectedId = item.id })
                    } }
                }
            }
            if (open) recitationsByCourse[courseId]?.let { items ->
                Item { Text("${LemidaActivities.RECITATIONS} · ${items.size}", style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(start = 12.dp, top = 12.dp, bottom = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                // In Lemida's order, with the section each sits in ("שבוע 3", "תגבור 4").
                Section { items.forEach { material -> ContentRow(material, withSection = true) } }
            }
        }
        if (alsoInCourses.isNotEmpty()) {
            Title("Also in your courses")
            Section { alsoInCourses.forEach { material -> ContentRow(material, withCourse = courseFilter == null) } }
        }
        BottomBarSpacer(minMargin = 24.dp)
    }
    // A folder opens over its course, and a file over whichever list it came from.
    OverList(snapshot.materials.firstOrNull { it.id == openFolderId }, "folder") { folder ->
        BackHandler { openFolderId = null }
        LemidaFolderScreen(folder, repo, snapshot.account, favourites, openingMaterial, ::openMaterial,
            onWebsite = { context.startActivity(com.feldman.scholix.browser.ScholixBrowserActivity.intent(context, folder.url, folder.title)) },
            onReconnect = { reconnect() }, onBack = { openFolderId = null })
    }
    OverList(materialFile, "course file") { file ->
        LemidaPdfScreen(file, materialName, openMaterialItem, snapshot.account, onBack = { materialFile = null })
    }
    }
}

/** Motion Item is a Box; this Column gives every control its own measured row. */
@Composable
internal fun LemidaHomeworkFilters(
    count: Int, updated: Long, courses: List<LemidaCourse>,
    query: String, onQueryChange: (String) -> Unit,
    courseFilter: Int?, onCourseChange: (Int?) -> Unit,
    typeFilter: String, onTypeChange: (String) -> Unit,
    /** Kinds of work present, in display order; the type chips offer only these. */
    groups: List<String> = LemidaActivities.groups,
    automaticUpdates: Boolean = true,
    showCourseFilters: Boolean = true,
    /** What the search box searches; Files searches course material by its title and section. */
    searchLabel: String = "Search assignments",
    showTypeFilters: Boolean = true,
    /** Starred courses, marked on their chips. */
    starredCourses: Set<Int> = emptySet(),
    /** Opens the choice of quick filters; no Edit chip when absent. */
    onEditFilters: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (updated > 0 && !automaticUpdates) Text("Automatic updates paused",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        OutlinedTextField(value = query, onValueChange = onQueryChange,
            modifier = Modifier.weight(1f).testTag("homework-search"),
            singleLine = true, placeholder = { Text(searchLabel) }, shape = MaterialTheme.shapes.large,
            trailingIcon = if (query.isNotEmpty()) {
                { IconButton(onClick = { onQueryChange("") }) { Icon(Icons.Default.Close, "Clear search") } }
            } else null)
        actions()
        }
        if (showCourseFilters) {
            // The chosen course may come from the bar above; bring its chip into view.
            val chips = androidx.compose.foundation.lazy.rememberLazyListState()
            LaunchedEffect(courseFilter, courses) {
                val index = courses.indexOfFirst { it.id == courseFilter } + 1
                if (index >= 0) chips.animateScrollToItem(index.coerceAtLeast(0))
            }
            androidx.compose.foundation.lazy.LazyRow(Modifier.fillMaxWidth().testTag("homework-course-filters"),
                state = chips, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item(key = "all") { FilterChip(selected = courseFilter == null, onClick = { onCourseChange(null) }, label = { Text("All courses") }) }
                items(courses.size, key = { courses[it].id }) { i -> val c = courses[i]
                    FilterChip(selected = courseFilter == c.id, onClick = { onCourseChange(c.id) }, label = { Text(c.name, maxLines = 1) },
                        leadingIcon = if (c.id in starredCourses) { { Icon(Icons.Filled.Star, "Favourite", Modifier.size(18.dp)) } } else null) }
            }
        }
        if (showTypeFilters) Row(Modifier.fillMaxWidth().testTag("homework-type-filters").horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (listOf("all" to "All") + groups.map { it to it }).forEach { (type, label) ->
                FilterChip(selected = typeFilter == type, onClick = { onTypeChange(type) }, label = { Text(label) },
                    leadingIcon = if (type == LemidaContent.FAVOURITES) { { Icon(Icons.Filled.Star, null, Modifier.size(18.dp)) } } else null)
            }
            if (onEditFilters != null) AssistChip(onClick = onEditFilters, label = { Text("Edit") },
                leadingIcon = { Icon(Icons.Default.Tune, null, Modifier.size(18.dp)) })
        }
    }
}

/** Whether an expired or first sign-in is being made right now, so there is nothing to ask of the user. */
internal fun signingIn(syncing: Boolean, updated: Long, needsLogin: Boolean) = syncing && (updated == 0L || needsLogin)

/** One course's content as a page of its own, for [com.feldman.scholix.AppDest.LemidaCourse]. */
@Composable
internal fun LemidaCoursePage(courseId: Int, onNavigate: com.feldman.motion.MotionNavigator, onBack: () -> Unit) {
    val context = LocalContext.current
    val repo = remember(context) { LemidaRepository(context) }
    LemidaPageContent(repo, coursePicker = {}, selectedCourseId = courseId, filesOnly = true, onBack = onBack,
        onOpenItem = { item -> onNavigate(com.feldman.scholix.AppDest.LemidaAssignment(item.id)) })
}

/** [LemidaHomeworkDetail] as a page of its own, for [com.feldman.scholix.AppDest.LemidaAssignment]. */
@Composable
internal fun LemidaAssignmentPage(itemId: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val repo = remember(context) { LemidaRepository(context) }
    val snapshot by repo.snapshots.collectAsStateWithLifecycle(initialValue = remember(repo) { repo.cachedSnapshot() })
    val login = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { }
    val scope = rememberCoroutineScope()
    if (!snapshot.loaded) {
        Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) { CircularProgressIndicator() }
        return
    }
    val item = snapshot.homework.firstOrNull { it.id == itemId }
    if (item == null) {
        MotionScaffold(topBar = { SettingsTopBar("Assignment details", onBack) }) {
            Item { Text("This activity is no longer on Lemida for the signed-in account.", Modifier.padding(12.dp)) }
        }
        return
    }
    key(snapshot.account, item.id) {
        LemidaHomeworkDetail(item, repo, snapshot.account, onBack = onBack, interceptBack = false, onReconnect = {
            if (!repo.syncing.value) scope.launch {
                val automatic = withContext(Dispatchers.IO) { LemidaSignInStore(context).canRecover() } &&
                    !repo.status().startsWith("Open Sign in to Lemida")
                if (automatic) LemidaSyncWorker.refresh(context, manual = true)
                else login.launch(Intent(context, LemidaLoginActivity::class.java))
            }
        })
    }
}

@Composable
internal fun LemidaHomeworkDetail(item: Homework, repo: LemidaRepository, account: String = "",
    onBack: () -> Unit, onReconnect: () -> Unit,
    /** False as a navigation page, whose Back (and predictive back) the navigation host owns. */
    interceptBack: Boolean = true) {
    BackHandler(enabled = interceptBack, onBack = onBack)
    var detail by remember(item.id) { mutableStateOf(repo.cachedDetail(item)) }
    var detailCheckedAt by remember(item.id) { mutableLongStateOf(0) }
    var loading by remember(item.id) { mutableStateOf(true) }
    var error by remember(item.id) { mutableStateOf<String?>(null) }
    var requiresSignIn by remember(item.id) { mutableStateOf(false) }
    var retry by remember(item.id) { mutableIntStateOf(0) }
    var pdfFile by remember(item.id) { mutableStateOf<java.io.File?>(null) }
    var pdfName by remember(item.id) { mutableStateOf("") }
    var pdfUrl by remember(item.id) { mutableStateOf("") }
    var openingPdf by remember(item.id) { mutableStateOf<String?>(null) }
    var pdfError by remember(item.id) { mutableStateOf<String?>(null) }
    val pdfScope = rememberCoroutineScope()
    val context = LocalContext.current
    val downloadMessages = remember(item.id) { SnackbarHostState() }
    var savingPdf by remember(item.id) { mutableStateOf(false) }
    LaunchedEffect(pdfFile) {
        val shown = pdfFile ?: return@LaunchedEffect
        repo.newerFile(pdfUrl, shown)?.let {
            if (pdfFile == shown) {
                pdfFile = it
                pdfScope.launch { downloadMessages.showSnackbar("Updated to the newer version on Lemida") }
            }
        }
    }
    LaunchedEffect(item.id, retry) {
        // A posted exercise file or link has no instructions page to read; it opens on Lemida.
        if (!LemidaActivities.hasDetailPage(item.type)) { loading = false; return@LaunchedEffect }
        loading = true
        error = null
        requiresSignIn = false
        try { detail = repo.detail(item); detailCheckedAt = System.currentTimeMillis() }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) {
            error = e.message ?: "Could not update assignment details."
            requiresSignIn = e is LemidaSessionExpired
        }
        finally { loading = false }
        if (error == null) repo.prefetch(item)
    }
    pdfFile?.let { file ->
        BackHandler { pdfFile = null }
        Scaffold(snackbarHost = { SnackbarHost(downloadMessages) }, topBar = {
            SettingsTopBar(pdfName, onBack = { pdfFile = null }, actions = {
                TextButton(enabled = !savingPdf, onClick = {
                    if (!savingPdf) pdfScope.launch {
                        savingPdf = true
                        val message = try {
                            LemidaPdfDownloads.save(context, file, pdfName)
                            "Saved to Downloads/Scholix"
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (e: Exception) { e.message ?: "Could not save the PDF. Try again." }
                        finally { savingPdf = false }
                        downloadMessages.showSnackbar(message)
                    }
                }) { Text(if (savingPdf) "Saving…" else "Download") }
            })
        }) { padding ->
            com.feldman.scholix.drive.DrivePdfReader(file,
                Modifier.fillMaxSize().padding(padding).padding(horizontal = 12.dp).padding(bottom = 80.dp),
                errorMessage = "This PDF could not be displayed. Go back and try opening it again.", document = pdfUrl)
        }
        return
    }
    MotionScaffold(modifier = Modifier.fillMaxSize(), topBar = { SettingsTopBar("Assignment details", onBack = onBack) }) {
        Item { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(item.course, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(item.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            if (loading) com.feldman.scholix.pages.GradesLoadingIndicator(Modifier.fillMaxWidth().height(80.dp))
        } }
        if (account.isNotBlank()) Item {
            val assignment = item.studyAssignment(account,
                status = detail?.tables?.flatten()?.filter { row -> row.firstOrNull()?.contains("status", ignoreCase = true) == true }
                    ?.joinToString("; ") { it.joinToString(" · ") }.orEmpty().take(2000),
                checkedAt = detailCheckedAt)
            com.feldman.scholix.studies.StudyActions(assignment, prepareContent = {
                val current = detail ?: repo.detail(item)
                val sources = current.pdfs.map { pdf ->
                    com.feldman.scholix.studies.AssignmentStudySource(pdf.name, repo.openPdf(item, pdf),
                        Regex("solution|answer|\u05e4\u05ea\u05e8\u05d5\u05df|\u05e4\u05ea\u05e8\u05d5\u05e0\u05d5\u05ea", RegexOption.IGNORE_CASE).containsMatchIn(pdf.name))
                }
                com.feldman.scholix.studies.AssignmentStudyBundle.build(context, assignment, sources,
                    org.jsoup.Jsoup.parse(current.description).text().ifBlank { current.text })
            })
        }
        // The official hand-in: Lemida's own page in Scholix's browser, already signed in. Scholix never submits.
        if (item.url.startsWith("${LemidaParser.BASE}/") && com.feldman.scholix.browser.ScholixLinks.loadable(item.url)) Section {
            val label = LemidaActivities.openLabel(item.type)
            PageItem(title = label,
                description = when {
                    item.type == "quiz" -> "Opens this quiz on Lemida's website inside Scholix."
                    label == "Hand in on Lemida" -> "Opens this assignment on Lemida's website inside Scholix. Upload your exported PDF there."
                    else -> "Opens it on Lemida's website inside Scholix."
                },
                icon = painterResource(R.drawable.ic_docs), onClick = {
                    context.startActivity(com.feldman.scholix.browser.ScholixBrowserActivity.intent(context, item.url, item.title))
                })
        }
        error?.let { message -> Section {
            Item { Text(message, color = MaterialTheme.colorScheme.error) }
            if (requiresSignIn) PageItem(title = "Sign in to Lemida", description = "Reconnect to update this assignment",
                icon = painterResource(R.drawable.ic_docs), onClick = onReconnect)
            else PageItem(title = "Retry loading assignments", icon = rememberVectorPainter(Icons.Default.Refresh), onClick = { retry++ })
        } }
        detail?.let { data ->
            if (data.pdfs.isNotEmpty()) {
                Title("PDF attachments")
                Section {
                    data.pdfs.forEach { pdf -> PageItem(title = pdf.name,
                        description = if (openingPdf == pdf.url) "Opening PDF…" else "Open PDF",
                        icon = painterResource(R.drawable.ic_docs), onClick = {
                            if (openingPdf == null) pdfScope.launch {
                                openingPdf = pdf.url; pdfError = null
                                try { val file = repo.openPdf(item, pdf); pdfName = pdf.name; pdfUrl = pdf.url; pdfFile = file }
                                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                                catch (e: Exception) {
                                    pdfError = e.message ?: "Could not open the PDF. Try again."
                                    if (e is LemidaSessionExpired) { error = pdfError; requiresSignIn = true }
                                } finally { openingPdf = null }
                            }
                        }) }
                    pdfError?.let { message -> Item { Text(message, color = MaterialTheme.colorScheme.error) } }
                }
            }
            if (data.notices.isNotEmpty()) {
                Title("Activity notices")
                Section { data.notices.forEach { notice -> Item { Text(notice, style = MaterialTheme.typography.bodyMedium) } } }
            }
            if (data.dates.isNotBlank()) { Title("Dates"); Section { Item { Text(data.dates, style = MaterialTheme.typography.bodyMedium) } } }
            // Lemida repeats each attached file (name and upload time) in the instructions and the status
            // table; those are already listed under PDF attachments, so only other text is shown again.
            val attachments = data.pdfs.map { it.name }
            val instructions = LemidaDetailText.withoutAttachments(data.description, attachments)
            val tables = data.tables.map { table -> table.filterNot { cells ->
                cells.first().isBlank() && LemidaDetailText.withoutAttachments(cells.drop(1).joinToString("\n"), attachments).isBlank()
            } }
            if (instructions.isNotBlank()) { Title("Instructions"); Section { Item { Text(instructions, style = MaterialTheme.typography.bodyMedium) } } }
            if (tables.any { it.isNotEmpty() }) Title("Submission and grading")
            tables.forEachIndexed { index, table -> if (table.isNotEmpty()) Section {
                data.tableCaptions.getOrNull(index)?.takeIf { it.isNotBlank() && table.none { cells -> cells.first() == it } }?.let { caption ->
                    Item { Text(caption, style = MaterialTheme.typography.titleSmall) }
                }
                table.forEach { cells -> Item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(cells.first(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        if (cells.size > 1) Text(cells.drop(1).joinToString("\n"), style = MaterialTheme.typography.bodyMedium)
                    }
                } }
            } }
            if (data.description.isBlank() && data.tables.isEmpty() && (data.text.isNotBlank() || data.notices.isEmpty())) Section { Item {
                Text(data.text.ifBlank { "This activity has no instructions yet." }, style = MaterialTheme.typography.bodyMedium)
            } }
        }
        BottomBarSpacer(minMargin = 24.dp)
    }
}

/** Whether the course belongs to a semester before [current]. */
private fun LemidaCourse?.isFinished(current: LemidaOrganizer.Term?): Boolean =
    current != null && this?.let { LemidaOrganizer.term(it.start) }?.let { it < current } == true

/** A course's name over its list, with the star that keeps it at the top. */
@Composable
private fun CourseHeading(name: String, starred: Boolean,
                          /** Whether what is under it shows, or null for a heading that doesn't fold. */
                          open: Boolean? = null, detail: String = "", onOpenChange: () -> Unit = {}, onToggle: () -> Unit) {
    if (open != null) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            FoldHeading(name, open, Modifier.weight(1f), detail = detail.takeIf { !open }, onToggle = onOpenChange)
            FavouriteButton(starred, name, onToggle)
        }
        return
    }
    // A Hebrew course name reads from the right, with its star at its end.
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides
        com.feldman.scholix.openu.course.contentDirection(name)) { Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text(name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f).padding(start = 12.dp, end = 4.dp))
        FavouriteButton(starred, name, onToggle)
    } }
}
