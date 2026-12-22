package com.feldman.scholix.lemida

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.feldman.motion.MotionCard
import com.feldman.motion.MotionItemPosition
import com.feldman.motion.MotionLevel
import com.feldman.motion.MotionScaffold
import com.feldman.motion.MotionSymbols
import com.feldman.motion.MotionThemeDefaults
import com.feldman.motion.motionCardNavigation
import com.feldman.motion.rememberMotionLevel
import com.feldman.motion.rememberSymbolPainter
import com.feldman.scholix.openu.course.contentDirection
import com.feldman.scholix.openu.course.moduleSymbol
import com.feldman.scholix.ui.components.SettingsTopBar
import com.feldman.scholix.ui.components.SubjectIcon
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** What a course's card says about it. */
internal data class LemidaCourseCard(val course: LemidaCourse, val summary: String, val due: String?, val newest: String?)

internal fun countLabel(count: Int, one: String, many: String = "${one}s") = (if (count == 1) "1 $one" else "$count $many").replace(' ', '\u00a0')

internal fun courseColor(courseId: Int) =
    MotionThemeDefaults.VibrantIconBackgrounds[Math.floorMod(courseId, MotionThemeDefaults.VibrantIconBackgrounds.size)]

/** A heading that folds what is under it. */
@Composable
internal fun FoldHeading(title: String, open: Boolean, modifier: Modifier = Modifier, detail: String? = null,
                         prominent: Boolean = false, onToggle: () -> Unit) {
    val level = rememberMotionLevel()
    val turn by animateFloatAsState(if (open) 180f else 0f, if (level == MotionLevel.NONE) snap() else spring(0.8f, 500f), label = "fold")
    CompositionLocalProvider(LocalLayoutDirection provides contentDirection(title)) {
        Surface(shape = RoundedCornerShape(20.dp), color = if (prominent) colorScheme.surfaceContainerHigh else Color.Transparent,
            modifier = modifier.fillMaxWidth()) {
            Row(Modifier.clickable(onClick = onToggle).semantics { heading(); stateDescription = if (open) "Open" else "Folded" }
                .padding(horizontal = if (prominent) 16.dp else 12.dp, vertical = if (prominent) 14.dp else 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = typography.titleMedium, fontWeight = FontWeight.SemiBold,
                        color = if (prominent) colorScheme.onSurface else colorScheme.primary)
                    // Isolated left-to-right: an English count under a Hebrew heading keeps its number first.
                    if (detail != null) Text("\u2066$detail\u2069", style = typography.bodySmall, color = colorScheme.onSurfaceVariant)
                }
                Icon(rememberSymbolPainter(MotionSymbols.ic_keyboard_arrow_down), null, Modifier.size(24.dp).rotate(turn),
                    tint = colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Course cards, side by side where the page is wide enough. */
@Composable
internal fun CourseCards(cards: List<LemidaCourseCard>, favourites: LemidaFavourites, onOpen: (Int) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = (maxWidth / 320.dp).toInt().coerceIn(1, 3)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            cards.chunked(columns).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { card -> Box(Modifier.weight(1f)) { CourseCard(card, favourites) { onOpen(card.course.id) } } }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun CourseCard(card: LemidaCourseCard, favourites: LemidaFavourites, onOpen: () -> Unit) {
    val course = card.course
    val color = courseColor(course.id)
    CompositionLocalProvider(LocalLayoutDirection provides contentDirection(course.name)) {
        MotionCard(MotionItemPosition.Alone, Modifier.fillMaxWidth(), containerColor = colorScheme.surfaceContainerHigh, contentPadding = 0.dp) {
            // The course opens out of its card and settles back into it.
            Column(Modifier.fillMaxWidth().motionCardNavigation(onOpen).padding(start = 16.dp, top = 12.dp, bottom = 16.dp, end = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SubjectIcon(course.name, containerColor = color.color, iconColor = color.onColor, size = 48.dp, iconSize = 28.dp)
                    Column(Modifier.weight(1f)) {
                        Text(course.name, style = typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(card.summary, style = typography.bodySmall, color = colorScheme.onSurfaceVariant)
                    }
                    FavouriteButton(favourites.isCourse(course.id), course.name) { favourites.toggleCourse(course.id) }
                }
                card.due?.let { CardLine(MotionSymbols.ic_event, it, colorScheme.primary) }
                card.newest?.let { CardLine(MotionSymbols.ic_fiber_new, it, colorScheme.onSurfaceVariant) }
            }
        }
    }
}

@Composable
private fun CardLine(icon: String, text: String, color: Color) {
    Row(Modifier.padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(rememberSymbolPainter(icon), null, Modifier.size(18.dp), tint = color)
        Text(text, style = typography.bodyMedium, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The top of a course's own page: what it is, how much it holds, and the way to its website. */
@Composable
internal fun CourseHeader(card: LemidaCourseCard, starred: Boolean, onStar: () -> Unit, onWebsite: () -> Unit) {
    val course = card.course
    val color = courseColor(course.id)
    CompositionLocalProvider(LocalLayoutDirection provides contentDirection(course.name)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            SubjectIcon(course.name, containerColor = color.color, iconColor = color.onColor, size = 60.dp, iconSize = 36.dp)
            Column(Modifier.weight(1f)) {
                Text(course.name, style = typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(card.summary, style = typography.bodyMedium, color = colorScheme.onSurfaceVariant)
            }
            androidx.compose.material3.IconButton(onClick = onWebsite) {
                Icon(rememberSymbolPainter(MotionSymbols.ic_language), "Open the course on Lemida", tint = colorScheme.onSurfaceVariant)
            }
            FavouriteButton(starred, course.name, onStar)
        }
    }
}

/**
 * Something opened over a list: it grows in and settles back, at the Motion level chosen in
 * Appearance (none: it just appears).
 */
@Composable
internal fun <T : Any> OverList(target: T?, label: String, content: @Composable (T) -> Unit) {
    val level = rememberMotionLevel()
    AnimatedContent(targetState = target, label = label, transitionSpec = {
        if (level == MotionLevel.NONE) EnterTransition.None togetherWith ExitTransition.None
        else {
            val spring = spring<Float>(dampingRatio = 0.9f, stiffness = if (level == MotionLevel.LOW) 600f else 380f)
            (fadeIn(spring) + scaleIn(spring, initialScale = 0.94f)) togetherWith (fadeOut(spring) + scaleOut(spring, targetScale = 0.94f))
        }
    }) { shown -> if (shown != null) Surface(Modifier.fillMaxSize(), color = colorScheme.background) { content(shown) } }
}

/**
 * A Lemida folder as a page: every file in it, each PDF opening in Scholix, where it can be sent to
 * Feldman Documents to write on, and all of them downloadable at once.
 */
@Composable
internal fun LemidaFolderScreen(folder: LemidaMaterial, repo: LemidaRepository, account: String, favourites: LemidaFavourites,
                                opening: String?, onOpenFile: (LemidaMaterial) -> Unit, onWebsite: () -> Unit,
                                onReconnect: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val messages = remember(folder.id) { SnackbarHostState() }
    var files by remember(folder.id) { mutableStateOf(repo.cachedFolder(folder)) }
    var loading by remember(folder.id) { mutableStateOf(true) }
    var error by remember(folder.id) { mutableStateOf<String?>(null) }
    var needsLogin by remember(folder.id) { mutableStateOf(false) }
    var attempt by remember(folder.id) { mutableIntStateOf(0) }
    var downloading by remember(folder.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(folder.id, attempt) {
        loading = true; error = null; needsLogin = false
        try { files = repo.folder(folder) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: "This folder could not load. Try again."; needsLogin = e is LemidaSessionExpired }
        finally { loading = false }
    }
    val pdfs = files.orEmpty().filter(LemidaFolder::isPdf)
    fun downloadAll() {
        if (downloading == null) scope.launch {
            downloading = "Downloading…"
            val message = try {
                val failed = repo.downloadAll(pdfs, progress = { downloading = "Downloading ${it + 1} of ${pdfs.size}…" }) { material, file ->
                    LemidaPdfDownloads.save(context, file, material.title)
                }
                val saved = pdfs.size - failed.size
                if (failed.isEmpty()) "Saved ${countLabel(saved, "file")} to Downloads/Scholix"
                else "Saved $saved of ${pdfs.size}. These did not download: ${failed.joinToString(", ")}"
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { e.message ?: "The files could not download. Try again." }
            finally { downloading = null }
            messages.showSnackbar(message)
        }
    }
    Box(Modifier.fillMaxSize()) {
        MotionScaffold(modifier = Modifier.fillMaxSize(), topBar = { SettingsTopBar(folder.title, onBack) }) {
            Item {
                CompositionLocalProvider(LocalLayoutDirection provides contentDirection(folder.course)) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(folder.course, style = typography.titleMedium, color = colorScheme.primary)
                            files?.let { Text("\u2066${countLabel(it.size, "file")}\u2069", style = typography.bodySmall, color = colorScheme.onSurfaceVariant) }
                        }
                        if (loading) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    }
                }
            }
            if (pdfs.size > 1) Section {
                PageItem(title = downloading ?: "Download all ${pdfs.size} PDFs", description = "To Downloads/Scholix on this device",
                    icon = rememberSymbolPainter(MotionSymbols.ic_download), onClick = { downloadAll() })
            }
            error?.let { message -> Section {
                Item { Text(message, color = colorScheme.error) }
                if (needsLogin) PageItem(title = "Sign in to Lemida", description = "Reconnect to read this folder",
                    icon = rememberSymbolPainter(MotionSymbols.ic_login), onClick = onReconnect)
                PageItem(title = "Try again", icon = rememberSymbolPainter(MotionSymbols.ic_refresh), onClick = { attempt++ })
            } }
            if (files?.isEmpty() == true && !loading) Item { Text("This folder is empty.", Modifier.padding(12.dp)) }
            files.orEmpty().groupBy { it.section }.forEach { (section, items) ->
                if (section != folder.title) Title(section)
                Section { items.forEach { file ->
                    StarredRow(title = file.title, key = file.id, icon = rememberSymbolPainter(moduleSymbol(file.type)),
                        starred = favourites.isItem(file.id), onStar = { favourites.toggleItem(file.id) }, onClick = { onOpenFile(file) },
                        description = when {
                            opening == file.id -> "Opening…"
                            LemidaLectureNotes.written(context, LemidaLectureNotes.key(account, file)) -> "PDF · you have notes on it"
                            LemidaFolder.isPdf(file) -> "PDF"
                            else -> "Opens on Lemida"
                        })
                } }
            }
            Item { TextButton(onClick = onWebsite) { Text("Open the folder on Lemida") } }
            BottomBarSpacer(minMargin = 24.dp)
        }
        SnackbarHost(messages, Modifier.align(Alignment.BottomCenter).padding(bottom = 88.dp))
    }
}
