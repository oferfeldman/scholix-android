package com.feldman.scholix.webtop

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import com.feldman.motion.MotionButtonDefaults
import com.feldman.motion.MotionButtonState
import com.feldman.motion.MotionSpecs
import com.feldman.motion.rememberMotionLevel
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.feldman.motion.MotionButton
import com.feldman.motion.MotionCard
import com.feldman.motion.MotionFonts
import com.feldman.motion.MotionItemPosition
import com.feldman.motion.MotionNavigator
import com.feldman.motion.MotionScaffold
import com.feldman.motion.MotionSegmentedPicker
import com.feldman.scholix.AppDest
import com.feldman.scholix.LocalAppState
import com.feldman.scholix.api.PlatformStorage
import com.feldman.scholix.api.platforms.WebtopPlatform
import com.feldman.scholix.drive.DrivePdfReader
import com.feldman.scholix.lemida.LemidaPdfDownloads
import com.feldman.scholix.pages.isRtlText
import com.feldman.scholix.pages.scheduleColor
import com.feldman.scholix.ui.HiddenWebtopMoeLogin
import com.feldman.scholix.ui.components.ScholixPullToRefresh
import com.feldman.scholix.ui.components.SettingsTopBar
import com.feldman.scholix.ui.components.SubjectIcon
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

private enum class HomeworkTab(val label: String) {
    BY_DUE("Due date"),
    BY_SUBJECT("Subject"),
    FILES("Files"),
}

private enum class HomeworkStatusFilter(val label: String) {
    ALL("All"),
    OPEN("Open"),
    DONE("Done"),
}

private fun itemPosition(index: Int, count: Int): MotionItemPosition = when {
    count <= 1 -> MotionItemPosition.Alone
    index == 0 -> MotionItemPosition.Start
    index == count - 1 -> MotionItemPosition.End
    else -> MotionItemPosition.Middle
}

@Composable
fun WebtopHomeworkPage(
    provider: WebtopPlatform,
    searchQuery: String = "",
    onNavigate: MotionNavigator,
    coursePicker: (@Composable () -> Unit)? = null,
    filesOnly: Boolean = false,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snapshot by remember(provider.id) { WebtopHomeworkStore.flow(context, provider.id) }.collectAsStateWithLifecycle()

    var activeTabIndex by rememberSaveable(provider.id, filesOnly) {
        mutableIntStateOf(if (filesOnly) HomeworkTab.FILES.ordinal else HomeworkTab.BY_DUE.ordinal)
    }
    val activeTab = HomeworkTab.entries[activeTabIndex.coerceIn(0, HomeworkTab.entries.lastIndex)]
    var statusFilterIndex by rememberSaveable(provider.id) { mutableIntStateOf(HomeworkStatusFilter.ALL.ordinal) }
    val statusFilter = HomeworkStatusFilter.entries[statusFilterIndex.coerceIn(0, HomeworkStatusFilter.entries.lastIndex)]
    var query by rememberSaveable(provider.id) { mutableStateOf("") }
    var searching by rememberSaveable(provider.id) { mutableStateOf(false) }
    val searchFocus = remember { FocusRequester() }
    fun closeSearch() {
        query = ""
        searching = false
    }
    BackHandler(searching) { closeSearch() }
    var loading by remember(provider.id) { mutableStateOf(false) }
    var pullRefreshing by remember { mutableStateOf(false) }
    var error by remember(provider.id) { mutableStateOf<String?>(null) }
    var refreshTrigger by remember { mutableIntStateOf(0) }
    var webtopRelogin by remember { mutableStateOf<WebtopPlatform?>(null) }
    var reloginAttempted by remember(provider.id) { mutableStateOf(false) }
    var togglingIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var actionError by remember { mutableStateOf<String?>(null) }

    // By-subject paginated state
    var selectedSubjectId by rememberSaveable(provider.id) { mutableStateOf<Int?>(null) }
    var subjectItems by remember(provider.id) { mutableStateOf<List<WebtopHomeworkItem>>(emptyList()) }
    var subjectCursor by remember(provider.id) { mutableStateOf<WebtopCursor?>(null) }
    var subjectLoading by remember(provider.id) { mutableStateOf(false) }
    var subjectError by remember(provider.id) { mutableStateOf<String?>(null) }

    // Files tab state
    var filesSubjectId by rememberSaveable(provider.id) { mutableStateOf<Int?>(null) }
    var filesList by remember(provider.id) { mutableStateOf<List<WebtopHomeworkFileItem>>(emptyList()) }
    var filesCursor by remember(provider.id) { mutableStateOf<WebtopCursor?>(null) }
    var filesLoading by remember(provider.id) { mutableStateOf(false) }
    var filesError by remember(provider.id) { mutableStateOf<String?>(null) }
    var pdfViewerFile by remember { mutableStateOf<Pair<File, String>?>(null) }
    var openingFileKey by remember { mutableStateOf<String?>(null) }

    DisposableEffect(pdfViewerFile) {
        val current = pdfViewerFile?.first
        onDispose { current?.delete() }
    }

    LaunchedEffect(loading) { if (!loading) pullRefreshing = false }

    // Auto-refresh on first mount or manual refresh
    LaunchedEffect(provider.id, refreshTrigger) {
        loading = true
        error = null
        actionError = null
        val result = WebtopHomeworkStore.refresh(context, provider)
        result.onFailure { err ->
            val msg = err.message.orEmpty()
            if (msg == "login_failed" && provider.isMoe() && !provider.signsInOnWebtopOnly() && !reloginAttempted) {
                reloginAttempted = true
                webtopRelogin = provider
            } else {
                error = when (msg) {
                    "login_failed" -> "Webtop session expired. Sign in again to refresh homework."
                    "blocked" -> "Your school currently restricts the Webtop homework view."
                    else -> "Could not load homework from Webtop."
                }
            }
        }
        loading = false
    }

    // Pick a default subject when entering By Subject tab
    val sortedSubjects = remember(snapshot.subjects) {
        snapshot.subjects.sortedWith(compareByDescending<WebtopHomeworkSubject> { it.openCount }.thenBy { it.name })
    }
    LaunchedEffect(activeTab, sortedSubjects) {
        if (activeTab == HomeworkTab.BY_SUBJECT && selectedSubjectId == null && sortedSubjects.isNotEmpty()) {
            selectedSubjectId = sortedSubjects.first().subjectId
        }
    }

    // Load By Subject page when subject changes or refreshes
    LaunchedEffect(activeTab, selectedSubjectId, refreshTrigger) {
        if (activeTab != HomeworkTab.BY_SUBJECT) return@LaunchedEffect
        val sid = selectedSubjectId ?: return@LaunchedEffect
        subjectLoading = true
        subjectError = null
        subjectItems = emptyList()
        subjectCursor = null
        WebtopHomeworkStore.loadSubjectPage(context, provider, sid, null)
            .onSuccess { (items, next) ->
                subjectItems = items
                subjectCursor = next
            }
            .onFailure { subjectError = "Could not load subject homework." }
        subjectLoading = false
    }

    // Load Files tab when entering or changing filter/search
    val effectiveQuery = remember(query, searchQuery) { listOf(query, searchQuery).filter { it.isNotBlank() }.joinToString(" ").trim() }
    LaunchedEffect(activeTab, filesSubjectId, effectiveQuery, refreshTrigger) {
        if (activeTab != HomeworkTab.FILES) return@LaunchedEffect
        filesLoading = true
        filesError = null
        filesList = emptyList()
        filesCursor = null
        WebtopHomeworkStore.loadFiles(context, provider, filesSubjectId, effectiveQuery.ifBlank { null }, null)
            .onSuccess { (items, next) ->
                filesList = items
                filesCursor = next
            }
            .onFailure { filesError = "Could not load Webtop files." }
        filesLoading = false
    }

    // Hidden MoE re-login recovery if session expired
    webtopRelogin?.let { target ->
        HiddenWebtopMoeLogin(target.getUsername(), target.getPassword()) { key, err ->
            webtopRelogin = null
            if (!key.isNullOrBlank()) {
                scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        val adopted = target.adoptSession(key)
                        if (adopted) {
                            val list = PlatformStorage.loadPlatforms(context).toMutableList()
                            val idx = list.indexOfFirst { it.id == target.id }
                            if (idx >= 0) list[idx] = target
                            PlatformStorage.savePlatforms(context, list)
                        }
                        adopted
                    }
                    if (ok) refreshTrigger++ else error = err ?: "Could not reconnect to Webtop."
                }
            } else {
                error = err ?: "Webtop session expired. Sign in again to refresh homework."
            }
        }
    }

    // Inline PDF reader overlay for attached PDFs
    pdfViewerFile?.let { (file, name) ->
        WebtopPdfOverlay(file = file, title = name, onBack = { pdfViewerFile = null })
        return
    }

    fun toggleDone(item: WebtopHomeworkItem) {
        if (item.id in togglingIds) return
        togglingIds = togglingIds + item.id
        actionError = null
        val targetDone = !item.isDone
        // Also reflect optimistically in subjectItems if we're on the By Subject tab
        val prevSubjectItems = subjectItems
        subjectItems = subjectItems.map { if (it.id == item.id) it.copy(isDone = targetDone) else it }
        scope.launch {
            WebtopHomeworkStore.setDone(context, provider, item.id, targetDone)
                .onFailure {
                    subjectItems = prevSubjectItems
                    actionError = "Could not update homework status on Webtop."
                }
            togglingIds = togglingIds - item.id
        }
    }

    fun openAttachment(att: WebtopHomeworkAttachment, key: String) {
        if (openingFileKey != null) return
        openingFileKey = key
        actionError = null
        scope.launch {
            try {
                if (att.isPdf) {
                    val cached = provider.downloadHomeworkFileToCache(context, att.fileUrl, att.label)
                    if (cached != null) pdfViewerFile = cached to att.label
                    else actionError = "Could not open ${att.label}."
                } else {
                    val ok = withContext(Dispatchers.IO) {
                        provider.downloadAttachment(context, JSONObject().put("url", att.fileUrl).put("name", att.label))
                    }
                    if (!ok) actionError = "Could not download ${att.label}."
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                actionError = "Could not open ${att.label}."
            } finally {
                openingFileKey = null
            }
        }
    }

    val today = remember(snapshot.today) { parseIsoDate(snapshot.today) ?: LocalDate.now() }
    val weekEnd = remember(snapshot.weekEnd) { parseIsoDate(snapshot.weekEnd) }

    val filteredDueItems = remember(snapshot.items, statusFilter, effectiveQuery) {
        val terms = effectiveQuery.split(Regex("\\s+")).filter { it.isNotBlank() }
        snapshot.items.filter { item ->
            val statusOk = when (statusFilter) {
                HomeworkStatusFilter.ALL -> true
                HomeworkStatusFilter.OPEN -> !item.isDone
                HomeworkStatusFilter.DONE -> item.isDone
            }
            val queryOk = terms.isEmpty() || terms.all { term ->
                item.subjectName.contains(term, ignoreCase = true) ||
                    item.text.contains(term, ignoreCase = true) ||
                    item.teacherName.contains(term, ignoreCase = true) ||
                    item.lessonTopic.contains(term, ignoreCase = true)
            }
            statusOk && queryOk
        }
    }
    val groupedByDue = remember(filteredDueItems, today, weekEnd) {
        WebtopHomeworkGrouping.groupByDue(filteredDueItems, today, weekEnd)
    }

    val filteredSubjectItems = remember(subjectItems, statusFilter, effectiveQuery) {
        val terms = effectiveQuery.split(Regex("\\s+")).filter { it.isNotBlank() }
        subjectItems.filter { item ->
            val statusOk = when (statusFilter) {
                HomeworkStatusFilter.ALL -> true
                HomeworkStatusFilter.OPEN -> !item.isDone
                HomeworkStatusFilter.DONE -> item.isDone
            }
            val queryOk = terms.isEmpty() || terms.all { term ->
                item.text.contains(term, ignoreCase = true) ||
                    item.teacherName.contains(term, ignoreCase = true) ||
                    item.lessonTopic.contains(term, ignoreCase = true)
            }
            statusOk && queryOk
        }
    }

    ScholixPullToRefresh(
        refreshing = pullRefreshing,
        onRefresh = {
            if (!loading) {
                pullRefreshing = true
                refreshTrigger++
            }
        },
        modifier = Modifier.fillMaxSize(),
    ) {
        MotionScaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = {
                if (filesOnly && !com.feldman.scholix.LocalProviderHeaderVisible.current) {
                    SettingsTopBar("Files", onBack)
                }
            },
        ) {
            if (!filesOnly && onBack != null) {
                Item { com.feldman.motion.MotionBackButton(onClick = onBack) }
            }
            if (coursePicker != null && !com.feldman.scholix.LocalProviderHeaderVisible.current) {
                Item { coursePicker() }
            }

            if (!filesOnly) {
                Item {
                    MotionSegmentedPicker(
                        options = HomeworkTab.entries.map { it.label },
                        selectedIndex = activeTabIndex,
                        onSelected = {
                            if (activeTab == HomeworkTab.FILES && query.isNotEmpty()) searching = true
                            activeTabIndex = it
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            if (activeTab == HomeworkTab.BY_DUE && snapshot.weekTotal > 0 && !searching) {
                Item {
                    WeeklyProgressHero(snapshot.weekStart, snapshot.weekEnd, snapshot.weekDone, snapshot.weekTotal)
                }
            }

            Item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (searching || activeTab == HomeworkTab.FILES) {
                        if (searching) LaunchedEffect(Unit) { searchFocus.requestFocus() }
                        TextField(
                            value = query,
                            onValueChange = { query = it },
                            modifier = Modifier.weight(1f).focusRequester(searchFocus),
                            textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content),
                            singleLine = true,
                            placeholder = { Text(if (activeTab == HomeworkTab.FILES) "Search files" else "Search homework") },
                            leadingIcon = { Icon(Icons.Default.Search, null) },
                            shape = CircleShape,
                            colors = TextFieldDefaults.colors(
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                            ),
                            trailingIcon = if (searching || query.isNotEmpty()) {
                                { IconButton(onClick = ::closeSearch) { Icon(Icons.Default.Close, "Close search") } }
                            } else null,
                        )
                    } else {
                        StatusFilters(statusFilterIndex, { statusFilterIndex = it }, Modifier.weight(1f))
                        HomeworkTool(Icons.Default.Search, "Search homework") { searching = true }
                    }
                    if (loading) {
                        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        }
                    } else {
                        HomeworkTool(Icons.Default.Refresh, "Refresh") { refreshTrigger++ }
                    }
                }
            }
            if (searching && activeTab != HomeworkTab.FILES) {
                Item { StatusFilters(statusFilterIndex, { statusFilterIndex = it }, Modifier.fillMaxWidth()) }
            }

            // Tab-specific filters
            when (activeTab) {
                HomeworkTab.BY_DUE -> Unit
                HomeworkTab.BY_SUBJECT -> {
                    if (sortedSubjects.isNotEmpty()) {
                        Item {
                            LazyRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                items(sortedSubjects, key = { it.subjectId }) { sub ->
                                    val selected = selectedSubjectId == sub.subjectId
                                    val label = if (sub.openCount > 0) "${sub.name} (${sub.openCount})" else sub.name
                                    FilterChip(
                                        selected = selected,
                                        onClick = { selectedSubjectId = sub.subjectId },
                                        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    )
                                }
                            }
                        }
                    }
                }
                HomeworkTab.FILES -> {
                    if (sortedSubjects.isNotEmpty()) {
                        Item {
                            LazyRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                item(key = "all-subjects") {
                                    FilterChip(
                                        selected = filesSubjectId == null,
                                        onClick = { filesSubjectId = null },
                                        label = { Text("All subjects") },
                                    )
                                }
                                items(sortedSubjects, key = { it.subjectId }) { sub ->
                                    FilterChip(
                                        selected = filesSubjectId == sub.subjectId,
                                        onClick = { filesSubjectId = sub.subjectId },
                                        label = { Text(sub.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (error != null) {
                Item {
                    MotionCard(
                        position = MotionItemPosition.Alone,
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentPadding = 16.dp,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(error!!, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                MotionButton(text = "Retry", onClick = { refreshTrigger++ })
                                if (error!!.contains("session", ignoreCase = true) || error!!.contains("Sign in", ignoreCase = true)) {
                                    MotionButton(
                                        text = "Sign in",
                                        onClick = { onNavigate(AppDest.EditProvider(provider.id, AppDest.Homework)) },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (actionError != null) {
                Item {
                    Text(
                        text = actionError!!,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }

            // Tab body
            when (activeTab) {
                HomeworkTab.BY_DUE -> {
                    if (loading && snapshot.items.isEmpty()) {
                        Item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    } else if (groupedByDue.isEmpty() && error == null) {
                        Item {
                            EmptyHomeworkCard(
                                title = if (effectiveQuery.isNotBlank() || statusFilter == HomeworkStatusFilter.DONE) "No matching homework" else "All caught up",
                                subtitle = if (effectiveQuery.isNotBlank()) "Try a different search or filter."
                                else "No Webtop homework assignments in this view.",
                            )
                        }
                    } else {
                        groupedByDue.forEach { (bucket, list) ->
                            Title("${bucket.label} (${list.size})")
                            Item {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    list.forEachIndexed { idx, hw ->
                                        WebtopHomeworkRow(
                                            item = hw,
                                            today = today,
                                            position = itemPosition(idx, list.size),
                                            busy = hw.id in togglingIds,
                                            onToggleDone = { toggleDone(hw) },
                                            onClick = { onNavigate(AppDest.WebtopAssignment(provider.id, hw.id)) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                HomeworkTab.BY_SUBJECT -> {
                    if (subjectLoading && subjectItems.isEmpty()) {
                        Item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    } else if (subjectError != null) {
                        Item {
                            Text(subjectError!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                        }
                    } else if (filteredSubjectItems.isEmpty()) {
                        Item {
                            EmptyHomeworkCard(
                                title = "No matching homework",
                                subtitle = if (subjectCursor != null) "Try another filter or load older homework." else "Try another subject or filter.",
                            )
                        }
                    } else {
                        Item {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                filteredSubjectItems.forEachIndexed { idx, hw ->
                                    WebtopHomeworkRow(
                                        item = hw,
                                        today = today,
                                        position = itemPosition(idx, filteredSubjectItems.size),
                                        busy = hw.id in togglingIds,
                                        onToggleDone = { toggleDone(hw) },
                                        onClick = { onNavigate(AppDest.WebtopAssignment(provider.id, hw.id)) },
                                    )
                                }
                            }
                        }
                    }
                    if (subjectCursor != null && subjectError == null) {
                        Item {
                            MotionButton(
                                text = if (subjectLoading) "Loading…" else "Load older homework",
                                sizes = MotionButtonDefaults.sizes(height = 48.dp, fontSize = 16.sp),
                                enabled = !subjectLoading,
                                onClick = {
                                    val sid = selectedSubjectId ?: return@MotionButton
                                    val cursor = subjectCursor ?: return@MotionButton
                                    subjectLoading = true
                                    scope.launch {
                                        WebtopHomeworkStore.loadSubjectPage(context, provider, sid, cursor)
                                            .onSuccess { (more, next) ->
                                                val existingIds = subjectItems.mapTo(mutableSetOf()) { it.id }
                                                subjectItems = subjectItems + more.filterNot { it.id in existingIds }
                                                subjectCursor = next
                                            }
                                            .onFailure { subjectError = "Could not load older homework." }
                                        subjectLoading = false
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }

                HomeworkTab.FILES -> {
                    if (filesLoading && filesList.isEmpty()) {
                        Item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    } else if (filesError != null) {
                        Item {
                            Text(filesError!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                        }
                    } else if (filesList.isEmpty()) {
                        Item {
                            EmptyHomeworkCard(
                                title = "No files found",
                                subtitle = "Homework attachments and lesson files from Webtop will appear here.",
                            )
                        }
                    } else {
                        Item {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                filesList.forEachIndexed { idx, fileItem ->
                                    val key = "file:${fileItem.id}:${fileItem.attachment.fileUrl}"
                                    WebtopFileRow(
                                        fileItem = fileItem,
                                        position = itemPosition(idx, filesList.size),
                                        opening = openingFileKey == key,
                                        onClick = { openAttachment(fileItem.attachment, key) },
                                    )
                                }
                            }
                        }
                        if (filesCursor != null) {
                            Item {
                                MotionButton(
                                    text = if (filesLoading) "Loading…" else "Load more files",
                                    enabled = !filesLoading,
                                    onClick = {
                                        val cursor = filesCursor ?: return@MotionButton
                                        filesLoading = true
                                        scope.launch {
                                            WebtopHomeworkStore.loadFiles(context, provider, filesSubjectId, effectiveQuery.ifBlank { null }, cursor)
                                                .onSuccess { (more, next) ->
                                                    val existingIds = filesList.mapTo(mutableSetOf()) { it.id }
                                                    filesList = filesList + more.filterNot { it.id in existingIds }
                                                    filesCursor = next
                                                }
                                                .onFailure { filesError = "Could not load more files." }
                                            filesLoading = false
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }

            BottomBarSpacer(minMargin = 24.dp)
        }
    }
}

@Composable
private fun HomeworkTool(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, click: () -> Unit) {
    MotionButton(
        icon = androidx.compose.ui.graphics.vector.rememberVectorPainter(icon),
        onClick = click,
        modifier = Modifier.size(48.dp).semantics { contentDescription = label },
        sizes = MotionButtonDefaults.sizes(height = 48.dp, iconSize = 22.dp),
        states = MotionButtonDefaults.states(default = MotionButtonState(
            backgroundColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
        )),
    )
}

@Composable
private fun StatusFilters(selected: Int, select: (Int) -> Unit, modifier: Modifier) {
    LazyRow(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        items(HomeworkStatusFilter.entries) { filter ->
            FilterChip(
                selected = selected == filter.ordinal,
                onClick = { select(filter.ordinal) },
                label = { Text(filter.label) },
                shape = CircleShape,
                border = null,
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                ),
            )
        }
    }
}

@Composable
private fun WeeklyProgressHero(weekStart: String, weekEnd: String, weekDone: Int, weekTotal: Int) {
    val colors = MaterialTheme.colorScheme
    val specs = MotionSpecs.withLevel(rememberMotionLevel())
    val progress by animateFloatAsState(
        weekDone.toFloat() / weekTotal, specs.cornerSpring(), label = "weekly-completion",
    )
    val range = listOf(formatShortDate(weekStart), formatShortDate(weekEnd))
        .filter(String::isNotBlank).joinToString(" – ")
    MotionCard(MotionItemPosition.Alone, containerColor = colors.primaryContainer) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Box(contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier.size(64.dp),
                    color = colors.primary,
                    trackColor = colors.onPrimaryContainer.copy(alpha = 0.12f),
                    strokeWidth = 6.dp,
                )
                if (weekDone == weekTotal) {
                    Icon(Icons.Default.Check, null, Modifier.size(30.dp), tint = colors.onPrimaryContainer)
                } else {
                    Text("$weekDone/$weekTotal", style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold, color = colors.onPrimaryContainer)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(if (weekDone == weekTotal) "Week complete" else "This week",
                    style = MaterialTheme.typography.headlineSmall, fontFamily = MotionFonts.feldman(weight = 700),
                    color = colors.onPrimaryContainer)
                if (range.isNotBlank()) Text(range, style = MaterialTheme.typography.bodyMedium,
                    color = colors.onPrimaryContainer)
            }
        }
    }
}

@Composable
private fun EmptyHomeworkCard(title: String, subtitle: String) {
    MotionCard(
        position = MotionItemPosition.Alone,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentPadding = 20.dp,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun WebtopHomeworkRow(
    item: WebtopHomeworkItem,
    today: LocalDate,
    position: MotionItemPosition,
    busy: Boolean,
    onToggleDone: () -> Unit,
    onClick: () -> Unit,
) {
    val subjectPalette = scheduleColor(item.subjectName)
    val rtl = isRtlText(item.subjectName.ifBlank { item.text })
    val dueDate = item.dueDateOrNull()
    val overdue = !item.isDone && dueDate != null && dueDate.isBefore(today)
    val dueToday = !item.isDone && dueDate == today

    val dueLabel = when {
        dueDate == null -> ""
        dueToday -> "Today"
        overdue -> "Overdue · ${formatShortDate(item.due)}"
        else -> formatShortDate(item.due)
    }
    val colors = MaterialTheme.colorScheme
    val specs = MotionSpecs.withLevel(rememberMotionLevel())
    val background by animateColorAsState(
        if (item.isDone) colors.surfaceContainerLow else colors.surfaceContainer,
        specs.colorTween(), label = "homework-background",
    )

    MotionCard(
        position = position,
        containerColor = background,
        contentPadding = 0.dp,
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
            Row(
                modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 14.dp, end = 6.dp, top = 14.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SubjectIcon(
                    subject = item.subjectName, size = 44.dp, iconSize = 24.dp,
                    containerColor = if (item.isDone) colors.surfaceContainerHighest else subjectPalette.color,
                    iconColor = if (item.isDone) colors.onSurfaceVariant else subjectPalette.onColor,
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        item.subjectName.ifBlank { "Homework" },
                        style = MaterialTheme.typography.titleMedium.copy(textDirection = TextDirection.Content),
                        fontWeight = FontWeight.Bold, color = if (item.isDone) colors.onSurfaceVariant else colors.onSurface,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    val preview = item.text.ifBlank { item.lessonTopic }.replace(Regex("\\s+"), " ")
                    if (preview.isNotBlank()) {
                        Text(preview, style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
                            color = colors.onSurfaceVariant, maxLines = if (item.isDone) 1 else 3, overflow = TextOverflow.Ellipsis)
                    }
                    if (dueLabel.isNotBlank() || item.filesCount > 0) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (dueLabel.isNotBlank()) {
                                Text(dueLabel, style = MaterialTheme.typography.labelMedium.copy(textDirection = TextDirection.Ltr),
                                    color = when {
                                        overdue -> colors.error
                                        dueToday -> colors.primary
                                        else -> colors.onSurfaceVariant
                                    }, modifier = Modifier.weight(1f, fill = false))
                            }
                            if (item.filesCount > 0) {
                                Icon(Icons.Outlined.AttachFile, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant)
                                Text(item.filesCount.toString(), style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.semantics { contentDescription = "${item.filesCount} files" })
                            }
                        }
                    }
                }
                Box(
                    Modifier.size(48.dp).clip(CircleShape)
                        .semantics { contentDescription = "Completed, ${item.subjectName}" }
                        .toggleable(item.isDone, enabled = !busy, role = Role.Checkbox) { onToggleDone() },
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        busy -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        item.isDone -> Icon(Icons.Default.Check, null,
                            Modifier.size(28.dp).background(colors.primary, CircleShape).padding(4.dp), tint = colors.onPrimary)
                        else -> Icon(Icons.Outlined.RadioButtonUnchecked, null, Modifier.size(28.dp), tint = colors.outline)
                    }
                }
            }
        }
    }
}

@Composable
private fun WebtopFileRow(
    fileItem: WebtopHomeworkFileItem,
    position: MotionItemPosition,
    opening: Boolean,
    onClick: () -> Unit,
) {
    val palette = scheduleColor(fileItem.subjectName)
    val rtl = isRtlText(fileItem.subjectName.ifBlank { fileItem.attachment.label })
    MotionCard(
        position = position,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentPadding = 0.dp,
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
            Row(
                modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(palette.color),
                    contentAlignment = Alignment.Center,
                ) {
                    if (opening) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = palette.onColor)
                    } else {
                        Icon(
                            Icons.Outlined.Description,
                            contentDescription = null,
                            tint = palette.onColor,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = fileItem.attachment.label,
                        style = MaterialTheme.typography.titleMedium.copy(textDirection = TextDirection.Content),
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta = listOf(
                        fileItem.subjectName,
                        if (fileItem.isHomework) "Homework" else "Lesson material",
                        formatShortDate(fileItem.lessonDate),
                    ).filter { it.isNotBlank() }.joinToString(" · ")
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    if (fileItem.attachment.isPdf) Icons.Outlined.OpenInNew else Icons.Outlined.Download,
                    contentDescription = "Open file",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Full Webtop assignment detail page ([AppDest.WebtopAssignment]). */
@Composable
fun WebtopAssignmentDetailPage(
    providerId: String,
    historyId: Long,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = LocalAppState.current
    val provider = remember(state.platforms, providerId) {
        state.platforms.filterIsInstance<WebtopPlatform>().firstOrNull { it.id == providerId }
            ?: state.platforms.filterIsInstance<WebtopPlatform>().firstOrNull()
    }
    if (provider == null) {
        MotionScaffold(topBar = { SettingsTopBar("Homework", onBack) }) {
            Item { Text("Webtop account is not connected.", Modifier.padding(16.dp)) }
        }
        return
    }

    val snapshot by remember(provider.id) { WebtopHomeworkStore.flow(context, provider.id) }.collectAsStateWithLifecycle()
    val cachedItem = remember(snapshot.items, historyId) { snapshot.items.firstOrNull { it.id == historyId } }

    var detail by remember(provider.id, historyId) { mutableStateOf<WebtopHomeworkDetail?>(null) }
    var loading by remember(provider.id, historyId) { mutableStateOf(true) }
    var pullRefreshing by remember { mutableStateOf(false) }
    var error by remember(provider.id, historyId) { mutableStateOf<String?>(null) }
    var refreshTrigger by remember { mutableIntStateOf(0) }
    var toggling by remember { mutableStateOf(false) }
    var pdfViewerFile by remember { mutableStateOf<Pair<File, String>?>(null) }
    var openingFileUrl by remember { mutableStateOf<String?>(null) }

    DisposableEffect(pdfViewerFile) {
        val f = pdfViewerFile?.first
        onDispose { f?.delete() }
    }

    LaunchedEffect(loading) { if (!loading) pullRefreshing = false }

    LaunchedEffect(provider.id, historyId, refreshTrigger) {
        loading = true
        error = null
        WebtopHomeworkStore.loadDetail(context, provider, historyId)
            .onSuccess { detail = it }
            .onFailure { err ->
                error = when (err.message) {
                    "not_found" -> "This homework assignment is no longer on Webtop."
                    "login_failed" -> "Webtop session expired."
                    else -> "Could not load homework details."
                }
            }
        loading = false
    }

    pdfViewerFile?.let { (file, name) ->
        WebtopPdfOverlay(file = file, title = name, onBack = { pdfViewerFile = null })
        return
    }

    val item = detail?.item ?: cachedItem

    fun toggleDone() {
        val current = item ?: return
        if (toggling) return
        toggling = true
        val target = !current.isDone
        scope.launch {
            WebtopHomeworkStore.setDone(context, provider, current.id, target)
                .onSuccess {
                    detail = detail?.let { d ->
                        d.copy(item = d.item.copy(isDone = target))
                    }
                    // Reload detail to get server markedAt / markedByName
                    WebtopHomeworkStore.loadDetail(context, provider, current.id).onSuccess { detail = it }
                }
                .onFailure { error = "Could not update homework status on Webtop." }
            toggling = false
        }
    }

    fun openAttachment(att: WebtopHomeworkAttachment) {
        if (openingFileUrl != null) return
        openingFileUrl = att.fileUrl
        scope.launch {
            try {
                if (att.isPdf) {
                    val cached = provider.downloadHomeworkFileToCache(context, att.fileUrl, att.label)
                    if (cached != null) pdfViewerFile = cached to att.label
                    else error = "Could not open ${att.label}."
                } else {
                    val ok = withContext(Dispatchers.IO) {
                        provider.downloadAttachment(context, JSONObject().put("url", att.fileUrl).put("name", att.label))
                    }
                    if (!ok) error = "Could not download ${att.label}."
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                error = "Could not open ${att.label}."
            } finally {
                openingFileUrl = null
            }
        }
    }

    ScholixPullToRefresh(
        refreshing = pullRefreshing,
        onRefresh = {
            if (!loading) {
                pullRefreshing = true
                refreshTrigger++
            }
        },
        modifier = Modifier.fillMaxSize(),
    ) {
        MotionScaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = { SettingsTopBar("Assignment", onBack) },
        ) {
            if (loading && item == null) {
                Item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            }
            if (error != null) {
                Item {
                    MotionCard(
                        position = MotionItemPosition.Alone,
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentPadding = 14.dp,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(error!!, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.weight(1f))
                            TextButton(onClick = { refreshTrigger++ }) { Text("Retry") }
                        }
                    }
                }
            }

            if (item != null) {
                val palette = scheduleColor(item.subjectName)
                val rtl = isRtlText(item.subjectName.ifBlank { item.text })
                val today = LocalDate.now()
                val overdue = !item.isDone && item.dueDateOrNull()?.isBefore(today) == true

                val hasInstructions = item.text.isNotBlank()
                // Keep the assignment and its instructions on one connected surface.
                Item {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        MotionCard(
                            position = if (hasInstructions) MotionItemPosition.Start else MotionItemPosition.Alone,
                            containerColor = palette.color,
                            contentPadding = 16.dp,
                        ) {
                            CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    SubjectIcon(
                                        subject = item.subjectName,
                                        size = 54.dp,
                                        iconSize = 30.dp,
                                        containerColor = palette.onColor.copy(alpha = 0.10f),
                                        iconColor = palette.onColor,
                                    )
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            text = item.subjectName.ifBlank { "Homework" },
                                            style = MaterialTheme.typography.titleLarge.copy(textDirection = TextDirection.Content),
                                            fontFamily = MotionFonts.feldman(weight = 700),
                                            fontWeight = FontWeight.Bold,
                                            color = palette.onColor,
                                        )
                                        if (item.lessonTopic.isNotBlank()) {
                                            Text(
                                                text = item.lessonTopic,
                                                style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
                                                color = palette.onColor.copy(alpha = 0.85f),
                                            )
                                        }
                                        val dueBadge = when {
                                            item.isDone -> "Completed"
                                            item.due.isBlank() -> "No due date"
                                            overdue -> "Overdue · ${formatShortDate(item.due)}"
                                            else -> "Due ${formatShortDate(item.due)}"
                                        }
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = if (overdue) MaterialTheme.colorScheme.errorContainer else palette.onColor.copy(alpha = 0.10f),
                                            contentColor = if (overdue) MaterialTheme.colorScheme.onErrorContainer else palette.onColor,
                                        ) {
                                            Text(
                                                text = dueBadge,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (hasInstructions) {
                            MotionCard(MotionItemPosition.End, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                                LinkifiedParagraphs(item.text)
                            }
                        }
                    }
                }

                // Primary Done / Undo action
                Item {
                    MotionButton(
                        icon = if (item.isDone) "undo" else "check",
                        sizes = MotionButtonDefaults.sizes(height = 56.dp, fontSize = 17.sp, iconSize = 22.dp),
                        text = when {
                            toggling -> "Saving…"
                            item.isDone -> "Mark as open"
                            else -> "Mark as done"
                        },
                        enabled = !toggling,
                        onClick = ::toggleDone,
                        modifier = Modifier.fillMaxWidth().height(56.dp),
                    )
                }

                // Metadata details
                val details = buildList {
                    if (item.due.isNotBlank()) {
                        val hourPart = detail?.dueHourName?.takeIf { it.isNotBlank() }
                            ?: item.dueHour?.let { "Lesson $it" }
                            ?: item.dueTimeOrNull()
                        add("Due" to listOf(formatMediumDate(item.due), hourPart.orEmpty()).filter { it.isNotBlank() }.joinToString(" · "))
                    }
                    if (item.lessonDate.isNotBlank()) {
                        val hourPart = detail?.lessonHourName?.takeIf { it.isNotBlank() }
                            ?: item.lessonHour?.let { "Lesson $it" }
                        add("Given on" to listOf(formatMediumDate(item.lessonDate), hourPart.orEmpty()).filter { it.isNotBlank() }.joinToString(" · "))
                    }
                    if (item.teacherName.isNotBlank()) {
                        val suffix = if (item.isFillUpTeacher) " (substitute)" else ""
                        add("Teacher" to (item.teacherName + suffix))
                    }
                    val statusValue = if (item.isDone) {
                        val who = detail?.markedByName?.ifBlank { item.markedByRole }.orEmpty()
                        val at = formatMarkedAt(item.markedAt)
                        listOf("Done", who, at).filter { it.isNotBlank() }.joinToString(" · ")
                    } else "Open"
                    add("Status" to statusValue)
                }
                if (details.isNotEmpty()) {
                    Title("Details")
                    Item {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            details.forEachIndexed { idx, (label, value) ->
                                MotionCard(
                                    position = itemPosition(idx, details.size),
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                    contentPadding = 14.dp,
                                ) {
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text(
                                            text = value,
                                            style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content),
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Homework attachments
                val hwFiles = detail?.files.orEmpty()
                if (hwFiles.isNotEmpty()) {
                    Title("Homework files")
                    Item {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            hwFiles.forEachIndexed { idx, att ->
                                AttachmentRow(
                                    att = att,
                                    position = itemPosition(idx, hwFiles.size),
                                    opening = openingFileUrl == att.fileUrl,
                                    onClick = { openAttachment(att) },
                                )
                            }
                        }
                    }
                }

                // Lesson materials
                val lessonFiles = detail?.lessonFiles.orEmpty()
                if (lessonFiles.isNotEmpty()) {
                    Title("Lesson materials")
                    Item {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            lessonFiles.forEachIndexed { idx, att ->
                                AttachmentRow(
                                    att = att,
                                    position = itemPosition(idx, lessonFiles.size),
                                    opening = openingFileUrl == att.fileUrl,
                                    onClick = { openAttachment(att) },
                                )
                            }
                        }
                    }
                }
            }

            BottomBarSpacer(minMargin = 24.dp)
        }
    }
}

@Composable
private fun AttachmentRow(
    att: WebtopHomeworkAttachment,
    position: MotionItemPosition,
    opening: Boolean,
    onClick: () -> Unit,
) {
    MotionCard(
        position = position,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentPadding = 0.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                if (opening) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Icon(
                        Icons.Outlined.Description,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = att.label,
                    style = MaterialTheme.typography.titleSmall.copy(textDirection = TextDirection.Content),
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (att.extension.isNotBlank()) {
                    Text(
                        text = att.extension.trimStart('.').uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Icon(
                if (att.isPdf) Icons.Outlined.OpenInNew else Icons.Outlined.Download,
                contentDescription = "Open file",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Suppress("DEPRECATION")
@Composable
private fun LinkifiedParagraphs(text: String) {
    val uriHandler = LocalUriHandler.current
    val linkColor = MaterialTheme.colorScheme.primary
    val textColor = MaterialTheme.colorScheme.onSurface
    val urlRegex = remember { Regex("""https?://[^\s<>()]+""") }
    val paragraphs = remember(text) { text.split('\n') }

    SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            paragraphs.forEach { line ->
                if (line.isBlank()) {
                    Spacer(Modifier.height(2.dp))
                } else {
                    val annotated = remember(line, linkColor) {
                        buildAnnotatedString {
                            var cursor = 0
                            urlRegex.findAll(line).forEach { match ->
                                if (match.range.first > cursor) append(line.substring(cursor, match.range.first))
                                val url = match.value.trimEnd('.', ',', ';', ')', ']')
                                pushStringAnnotation(tag = "URL", annotation = url)
                                withStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)) {
                                    append(url)
                                }
                                pop()
                                val tail = match.value.removePrefix(url)
                                if (tail.isNotEmpty()) append(tail)
                                cursor = match.range.last + 1
                            }
                            if (cursor < line.length) append(line.substring(cursor))
                        }
                    }
                    val rtl = isRtlText(line)
                    CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                        ClickableText(
                            text = annotated,
                            modifier = Modifier.fillMaxWidth(),
                            style = MaterialTheme.typography.bodyLarge.copy(
                                color = textColor,
                                lineHeight = 24.sp,
                                textDirection = TextDirection.Content,
                            ),
                            onClick = { offset ->
                                annotated.getStringAnnotations(tag = "URL", start = offset, end = offset)
                                    .firstOrNull()?.let { runCatching { uriHandler.openUri(it.item) } }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WebtopPdfOverlay(file: File, title: String, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var saving by remember { mutableStateOf(false) }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            SettingsTopBar(
                title = title,
                onBack = onBack,
                actions = {
                    TextButton(
                        enabled = !saving,
                        onClick = {
                            if (saving) return@TextButton
                            scope.launch {
                                saving = true
                                val msg = try {
                                    LemidaPdfDownloads.save(context, file, title)
                                    "Saved to Downloads/Scholix"
                                } catch (c: CancellationException) {
                                    throw c
                                } catch (e: Exception) {
                                    e.message ?: "Could not save PDF."
                                } finally {
                                    saving = false
                                }
                                snackbar.showSnackbar(msg)
                            }
                        },
                    ) { Text(if (saving) "Saving…" else "Download") }
                },
            )
        },
    ) { padding ->
        DrivePdfReader(
            file = file,
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 12.dp).padding(bottom = 80.dp),
            errorMessage = "This PDF could not be displayed. Try downloading it instead.",
        )
    }
}
