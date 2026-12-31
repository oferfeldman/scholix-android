@file:Suppress("PROPERTY_WONT_BE_SERIALIZED")

package com.feldman.scholix

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import com.feldman.motion.MotionIcons
import com.feldman.motion.MotionDest
import com.feldman.motion.MotionNavigator
import com.feldman.motion.MotionBottomSheetBackdropScope
import com.feldman.motion.MotionBottomSheetEffects
import com.feldman.motion.MotionPaneType
import com.feldman.motion.MotionScaffold
import com.feldman.scholix.pages.AppearanceSettingsPage
import com.feldman.scholix.pages.CrashLogsPage
import com.feldman.scholix.pages.NavigationSettingsPage
import com.feldman.scholix.pages.PortionsSettingsPage
import com.feldman.scholix.pages.AddPlatformSheet
import com.feldman.scholix.pages.AttendancePage
import com.feldman.scholix.pages.EditProviderSheet
import com.feldman.scholix.pages.GradesScreen
import com.feldman.scholix.pages.LockerApp
import com.feldman.scholix.pages.LoginPage
import com.feldman.scholix.pages.MessagesScreen
import com.feldman.scholix.pages.MessageDetailPage
import com.feldman.scholix.pages.MessageComposePage
import com.feldman.scholix.pages.MessagePeoplePage
import com.feldman.scholix.pages.MessageOptionsPage
import com.feldman.scholix.pages.MessageToolsPage
import com.feldman.scholix.pages.MessageFoldersPage
import com.feldman.scholix.pages.MessageSignaturePage
import com.feldman.scholix.pages.NotificationsPage
import com.feldman.scholix.pages.PlatformsPage
import com.feldman.scholix.pages.SchedulePage
import com.feldman.scholix.pages.SettingsPage
import com.feldman.scholix.pages.TiktekBookPage
import com.feldman.scholix.pages.TiktekBooksPage
import com.feldman.scholix.pages.TiktekSolutionPage
import kotlinx.parcelize.IgnoredOnParcel
import kotlinx.parcelize.Parcelize
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

@Serializable
@Parcelize
sealed class AppDest : MotionDest {

    @Serializable
    @Parcelize
    data object Home : AppDest() {
        @IgnoredOnParcel @Transient override val label = "Home"
        @IgnoredOnParcel @Transient override val icon = MotionIcons.Outlined.Home
        @IgnoredOnParcel @Transient override val showNavigation = true
        @IgnoredOnParcel @Transient override val filledIcon = R.drawable.ic_home
        @IgnoredOnParcel @Transient override val outlineIcon = R.drawable.ic_home
        @Composable
        override fun Content(onNavigate: MotionNavigator, onBack: () -> Unit, searchQuery: String,
                             onFabAction: ((() -> Unit) -> Unit) -> Unit) {
            // Saved Home routes open the original main page.
            val destination = if (LocalAppState.current.scopedPlatforms.any { it.suportsGrades }) Grades else Homework
            destination.Content(onNavigate, onBack, searchQuery, onFabAction)
        }
    }

    @Serializable
    @Parcelize
    data object Studies : AppDest() {
        @IgnoredOnParcel @Transient override val label = "Studies"
        @IgnoredOnParcel @Transient override val icon = MotionIcons.Outlined.LibraryBooks
        @IgnoredOnParcel @Transient override val filledIcon = R.drawable.ic_docs
        @IgnoredOnParcel @Transient override val outlineIcon = R.drawable.ic_docs_outline
        @Composable
        override fun Content(onNavigate: MotionNavigator, onBack: () -> Unit, searchQuery: String,
                             onFabAction: ((() -> Unit) -> Unit) -> Unit) {
            com.feldman.scholix.studies.StudiesPage(onBack)
        }
    }

    @Serializable
    @Parcelize
    data object Lockerim : AppDest() {
        @IgnoredOnParcel @Transient override val parent: MotionDest = Locker
        @IgnoredOnParcel @Transient override val pane = MotionPaneType.DETAIL
        @IgnoredOnParcel @Transient override val label = "לוקרים"
        @IgnoredOnParcel @Transient override val icon = MotionIcons.Outlined.Inventory2
        @IgnoredOnParcel @Transient override val filledIcon = R.drawable.ic_lock
        @IgnoredOnParcel @Transient override val outlineIcon = R.drawable.ic_lock_outline
        @Composable
        override fun Content(onNavigate: MotionNavigator, onBack: () -> Unit, searchQuery: String,
                             onFabAction: ((() -> Unit) -> Unit) -> Unit) {
            com.feldman.scholix.lockerim.LockerimPage(searchQuery, onBack = onBack, onConnect = { onNavigate(AddPlatform) })
        }
    }

    @Serializable
    @Parcelize
    data object Materials : AppDest() {
        @IgnoredOnParcel @Transient override val label = "Materials"
        @IgnoredOnParcel @Transient override val icon = MotionIcons.Outlined.FolderOpen
        @IgnoredOnParcel @Transient override val filledIcon = R.drawable.ic_docs
        @IgnoredOnParcel @Transient override val outlineIcon = R.drawable.ic_docs_outline
        @Composable
        override fun Content(onNavigate: MotionNavigator, onBack: () -> Unit, searchQuery: String,
                             onFabAction: ((() -> Unit) -> Unit) -> Unit) {
            PageWithProviderHeader(Materials) { com.feldman.scholix.lemida.LemidaPage(searchQuery, onNavigate, filesOnly = true) }
        }
    }

    @Serializable
    @Parcelize
    data object Homework : AppDest() {
        @IgnoredOnParcel @Transient override val pane = MotionPaneType.LIST
        @IgnoredOnParcel @Transient override val label = "Assignments"
        @IgnoredOnParcel @Transient override val icon = MotionIcons.Outlined.Assignment
        @IgnoredOnParcel @Transient override val filledIcon = R.drawable.ic_docs
        @IgnoredOnParcel @Transient override val outlineIcon = R.drawable.ic_docs_outline
        @Composable
        override fun Content(onNavigate: MotionNavigator, onBack: () -> Unit, searchQuery: String,
                             onFabAction: ((() -> Unit) -> Unit) -> Unit) {
            // Each notification opens the full list rather than retaining a prior detail/filter.
            PageWithProviderHeader(Homework) {
                key(LocalAppState.current.homeworkOpenRequest) {
                    com.feldman.scholix.lemida.LemidaPage(searchQuery, onNavigate)
                }
            }
        }
    }

    @Serializable
    @Parcelize
    data class OpenUAssignment(val providerId: String = "", val assignmentKey: String = "",
                               val courseKey: String = "", val term: String = "") : AppDest() {
        @IgnoredOnParcel @Transient override val label = "Assignment"
        @IgnoredOnParcel @Transient override val parent: MotionDest = if (courseKey.isNotBlank())
            CourseSection(providerId, courseKey, term, com.feldman.scholix.courses.CourseSectionKind.GRADES) else Grades
        @IgnoredOnParcel @Transient override val pane = MotionPaneType.DETAIL
        @IgnoredOnParcel @Transient override val showNavigation = false
        @Composable
        override fun Content(onNavigate: MotionNavigator, onBack: () -> Unit, searchQuery: String,
                             onFabAction: ((() -> Unit) -> Unit) -> Unit) {
            val scopedNavigator = object : MotionNavigator {
                override fun invoke(dest: MotionDest, resetStack: Boolean) {
                    onNavigate(if (dest is OpenUAttachment && courseKey.isNotBlank())
                        dest.copy(courseKey = courseKey, term = term, assignmentKey = assignmentKey) else dest, resetStack)
                }
            }
            com.feldman.scholix.openu.OpenUAssignmentPage(providerId, assignmentKey, scopedNavigator, onBack)
        }
    }

    /** One Webtop homework assignment's full details, attachments, and done toggle. */
    @Serializable
    @Parcelize
    data class WebtopAssignment(val providerId: String = "", val historyId: Long = 0L) : AppDest() {
        @IgnoredOnParcel @Transient override val label = "Homework"
        @IgnoredOnParcel @Transient override val parent: MotionDest = Homework
        @IgnoredOnParcel @Transient override val pane = MotionPaneType.DETAIL
        @IgnoredOnParcel @Transient override val showNavigation = false
        @Composable
        override fun Content(onNavigate: MotionNavigator, onBack: () -> Unit, searchQuery: String,
                             onFabAction: ((() -> Unit) -> Unit) -> Unit) {
            com.feldman.scholix.webtop.WebtopAssignmentDetailPage(providerId, historyId, onBack)
        }
    }

    /** One Lemida activity's details, opened as its own page so Motion animates it in and back. */
    @Serializable
    @Parcelize
    data class LemidaAssignment(val itemId: String = "", val providerId: String = "", val courseKey: String = "") : AppDest() {
        @IgnoredOnParcel @Transient override val label = "Assignment"
        @IgnoredOnParcel @Transient override val parent: MotionDest = if (courseKey.isNotBlank())
            CourseSection(providerId, courseKey, section = com.feldman.scholix.courses.CourseSectionKind.ASSIGNMENTS) else Homework
        @IgnoredOnParcel @Transient override val pane = MotionPaneType.DETAIL
        @IgnoredOnParcel @Transient override val showNavigation = false
        @Composable
        override fun Content(onNavigate: MotionNavigator, onBack: () -> Unit, searchQuery: String,
                             onFabAction: ((() -> Unit) -> Unit) -> Unit) {
            com.feldman.scholix.lemida.LemidaAssignmentPage(itemId, onBack)
        }
    }

    @Serializable
    @Parcelize
    data class OpenUAttachment(val providerId: String = "", val name: String = "", val url: String = "",
                               val courseKey: String = "", val term: String = "", val assignmentKey: String = "") : AppDest() {
        @IgnoredOnParcel @Transient override val label = "Attachment"
        @IgnoredOnParcel @Transient override val parent: MotionDest = if (courseKey.isNotBlank())
            OpenUAssignment(providerId, assignmentKey, courseKey, term) else Grades
        @IgnoredOnParcel @Transient override val showNavigation = false
        @Composable
        override fun Content(onNavigate: MotionNavigator, onBack: () -> Unit, searchQuery: String,
                             onFabAction: ((() -> Unit) -> Unit) -> Unit) {
            com.feldman.scholix.openu.OpenUAttachmentPage(providerId, name, url, onBack)
        }
    }

    @Serializable
    @Parcelize
    data object OpenUDraftHelp : AppDest() {
        @IgnoredOnParcel @Transient override val label = "Connect a website draft"
        @IgnoredOnParcel @Transient override val parent: MotionDest = Homework
        @IgnoredOnParcel @Transient override val showNavigation = false
        @Composable
        override fun Content(onNavigate: MotionNavigator, onBack: () -> Unit, searchQuery: String,
                             onFabAction: ((() -> Unit) -> Unit) -> Unit) {
            com.feldman.scholix.openu.OpenUDraftHelpPage(onBack)
        }
    }

    @Serializable
    @Parcelize
    data class OpenUWebsiteDraft(val reference: String) : AppDest() {
        @IgnoredOnParcel @Transient override val label = "Website draft"
        @IgnoredOnParcel @Transient override val showNavigation = false
        @Composable
        override fun Content(onNavigate: MotionNavigator, onBack: () -> Unit, searchQuery: String,
                             onFabAction: ((() -> Unit) -> Unit) -> Unit) {
            com.feldman.scholix.openu.OpenUWebsiteDraftPage(reference, onNavigate, onBack)
        }
    }

    @Serializable
    @Parcelize
    data object More : AppDest() {
        @IgnoredOnParcel
        @Transient
        override val label = "More"
        @IgnoredOnParcel
        @Transient
        override val pane = MotionPaneType.BOTTOM_SHEET
        @IgnoredOnParcel
        @Transient
        override val showNavigation = false

        @Composable
        override fun Content(onNavigate: MotionNavigator, onBack: () -> Unit, searchQuery: String, onFabAction: ((() -> Unit) -> Unit) -> Unit) {
            val overflowPages = LocalAppState.current.overflowPages
            MotionScaffold(
                fitContentHeight = true
            ) {
                Title("More")
                Section {
                    PageItem(title = "Studies", icon = painterResource(R.drawable.ic_docs),
                        onClick = { onBack(); onNavigate(Studies) })
                    overflowPages.forEach { destination ->
                        PageItem(
                            key = destination.label,
                            title = destination.label,
                            icon = painterResource(destination.filledIcon),
                            onClick = { onBack(); onNavigate(destination) }
                        )
                    }
                    PageItem(
                        title = "Customize navigation",
                        icon = painterResource(R.drawable.ic_menu),
                        onClick = { onBack(); onNavigate(NavigationSettings) }
                    )
                }
            }
        }
    }

    @Serializable
    @Parcelize
    data object Grades : AppDest() {
        @IgnoredOnParcel
        @Transient
        override val label = "Grades"
        @IgnoredOnParcel @Transient override val icon = MotionIcons.Outlined.WorkspacePremium
        @IgnoredOnParcel
        @Transient
        override val filledIcon = R.drawable.ic_docs
        @IgnoredOnParcel
        @Transient
        override val outlineIcon = R.drawable.ic_docs_outline

        @Composable
        override fun Content(
            onNavigate: MotionNavigator,
            onBack: () -> Unit,
            searchQuery: String,
            onFabAction: ((() -> Unit) -> Unit) -> Unit
        ) {
            val state = LocalAppState.current
            PageWithProviderHeader(Grades) {
            key(state.selectedProviderId) {
            GradesScreen(
                focusedProviderId = state.selectedProviderId.takeIf { it.isNotBlank() },
                preloadedCourses = state.preloadedCourses,
                modifier = Modifier.fillMaxSize(),
                inbarAccessRequested = Grades in state.userOpenedPages,
                isActive = state.activePage == Grades,
                onOpenCourse = { state.onScopeSelected(it) },
                onOpenAssignment = { onNavigate(it) }
            )
            }
            }
        }
    }

    @Serializable
    @Parcelize
    data object Schedule : AppDest() {
        @IgnoredOnParcel
        @Transient
        override val label = "Schedule"
        @IgnoredOnParcel @Transient override val icon = MotionIcons.Outlined.CalendarMonth
        @IgnoredOnParcel
        @Transient
        override val filledIcon = R.drawable.ic_schedule
        @IgnoredOnParcel
        @Transient
        override val outlineIcon = R.drawable.ic_schedule_outline

        @Composable
        override fun Content(
            onNavigate: MotionNavigator,
            onBack: () -> Unit,
            searchQuery: String,
            onFabAction: ((() -> Unit) -> Unit) -> Unit
        ) {
            SchedulePage(
                platforms = LocalAppState.current.scopedPlatforms,
                modifier = Modifier.fillMaxSize(),
                inbarAccessRequested = Schedule in LocalAppState.current.userOpenedPages,
                isActive = LocalAppState.current.activePage == Schedule
            )
        }
    }

    @Serializable
    @Parcelize
    data object Attendance : AppDest() {
        @IgnoredOnParcel
        @Transient
        override val label = "Attendance"
        @IgnoredOnParcel @Transient override val icon = MotionIcons.Outlined.EventAvailable
        @IgnoredOnParcel
        @Transient
        override val filledIcon = R.drawable.ic_alarm
        @IgnoredOnParcel
        @Transient
        override val outlineIcon = R.drawable.ic_alarm_outline

        @Composable
        override fun Content(
            onNavigate: MotionNavigator,
            onBack: () -> Unit,
            searchQuery: String,
            onFabAction: ((() -> Unit) -> Unit) -> Unit
        ) {
            PageWithProviderHeader(Attendance) { AttendancePage(modifier = Modifier.fillMaxSize(), onNavigate = onNavigate) }
        }
    }

    @Serializable
    @Parcelize
    data object Messages : AppDest() {
        @IgnoredOnParcel @Transient override val pane = MotionPaneType.LIST
        @IgnoredOnParcel
        @Transient
        override val label = "Messages"
        @IgnoredOnParcel @Transient override val icon = MotionIcons.Outlined.Mail
        @IgnoredOnParcel
        @Transient
        override val filledIcon = R.drawable.ic_message
        @IgnoredOnParcel
        @Transient
        override val outlineIcon = R.drawable.ic_message_outline
        @IgnoredOnParcel
        @Transient
        override val showNavigation = true

        @Composable
        override fun Content(
            onNavigate: MotionNavigator,
            onBack: () -> Unit,
            searchQuery: String,
            onFabAction: ((() -> Unit) -> Unit) -> Unit
        ) {
            val providerHeader = LocalMessagesProviderHeader.current
            Column(Modifier.fillMaxSize()) {
                providerHeader?.invoke()
                CompositionLocalProvider(LocalProviderHeaderVisible provides (providerHeader != null)) {
                    MessagesScreen(onNavigate, onBack)
                }
            }
        }
    }

    @Serializable
    @Parcelize
    data class MessageDetail(val providerId: String, val messageId: String, val folder: String = "INBOX", val fromInbox: Int = 1) : AppDest() {
        @IgnoredOnParcel @Transient override val label = "Message"
        @IgnoredOnParcel @Transient override val parent: MotionDest = Messages
        @IgnoredOnParcel @Transient override val pane = MotionPaneType.DETAIL
        @IgnoredOnParcel @Transient override val showNavigation = false
        @Composable
        override fun Content(onNavigate: MotionNavigator, onBack: () -> Unit, searchQuery: String, onFabAction: ((() -> Unit) -> Unit) -> Unit) {
            MessageDetailPage(this, onNavigate, onBack)
        }
    }

    @Serializable
    @Parcelize
    data class ComposeMessage(val providerId: String, val draftKey: String, val source: MessageDetail? = null) : AppDest() {
        @IgnoredOnParcel @Transient override val label = "Compose message"
        @IgnoredOnParcel @Transient override val parent: MotionDest = source ?: Messages
        @IgnoredOnParcel @Transient override val pane = if (source == null) MotionPaneType.DETAIL else MotionPaneType.EXTRA
        @IgnoredOnParcel @Transient override val showNavigation = false
        @Composable
        override fun Content(onNavigate: MotionNavigator, onBack: () -> Unit, searchQuery: String, onFabAction: ((() -> Unit) -> Unit) -> Unit) {
            MessageComposePage(this, onNavigate, onBack)
        }
    }

    @Serializable
    @Parcelize
    data class MessagePeople(val composer: ComposeMessage) : AppDest() {
        @IgnoredOnParcel @Transient override val label = "Choose recipients"
        @IgnoredOnParcel @Transient override val parent: MotionDest = composer
        @IgnoredOnParcel @Transient override val pane = MotionPaneType.BOTTOM_SHEET
        @IgnoredOnParcel @Transient override val showNavigation = false
        @Composable
        override fun Content(onNavigate: MotionNavigator, onBack: () -> Unit, searchQuery: String, onFabAction: ((() -> Unit) -> Unit) -> Unit) {
            MessagePeoplePage(composer, onBack)
        }
    }

    @Serializable
    @Parcelize
    data class MessageOptions(val composer: ComposeMessage) : AppDest() {
        @IgnoredOnParcel @Transient override val label = "Message options"
        @IgnoredOnParcel @Transient override val parent: MotionDest = composer
        @IgnoredOnParcel @Transient override val pane = MotionPaneType.BOTTOM_SHEET
        @IgnoredOnParcel @Transient override val showNavigation = false
        @Composable
        override fun Content(onNavigate: MotionNavigator, onBack: () -> Unit, searchQuery: String, onFabAction: ((() -> Unit) -> Unit) -> Unit) {
            MessageOptionsPage(composer, onNavigate, onBack)
        }
    }

    @Serializable
    @Parcelize
    data class MessageTools(val providerId: String) : AppDest() {
        @IgnoredOnParcel @Transient override val label = "Mailbox options"
        @IgnoredOnParcel @Transient override val parent: MotionDest = Messages
        @IgnoredOnParcel @Transient override val pane = MotionPaneType.BOTTOM_SHEET
        @IgnoredOnParcel @Transient override val showNavigation = false
        @Composable
        override fun Content(onNavigate: MotionNavigator, onBack: () -> Unit, searchQuery: String, onFabAction: ((() -> Unit) -> Unit) -> Unit) {
            MessageToolsPage(providerId, onNavigate, onBack)
        }
    }

    @Serializable
    @Parcelize
    data class MessageFolders(val providerId: String, val folder: String, val moveIds: List<String> = emptyList()) : AppDest() {
        @IgnoredOnParcel @Transient override val label = "Message folders"
        @IgnoredOnParcel @Transient override val parent: MotionDest = Messages
        @IgnoredOnParcel @Transient override val pane = MotionPaneType.DETAIL
        @IgnoredOnParcel @Transient override val showNavigation = false
        @Composable
        override fun Content(onNavigate: MotionNavigator, onBack: () -> Unit, searchQuery: String, onFabAction: ((() -> Unit) -> Unit) -> Unit) {
            MessageFoldersPage(this, onBack)
        }
    }

    @Serializable
    @Parcelize
    data class MessageSignature(val providerId: String) : AppDest() {
        @IgnoredOnParcel @Transient override val label = "Personal signature"
        @IgnoredOnParcel @Transient override val parent: MotionDest = Messages
        @IgnoredOnParcel @Transient override val pane = MotionPaneType.DETAIL
        @IgnoredOnParcel @Transient override val showNavigation = false
        @Composable
        override fun Content(onNavigate: MotionNavigator, onBack: () -> Unit, searchQuery: String, onFabAction: ((() -> Unit) -> Unit) -> Unit) {
            MessageSignaturePage(providerId, onBack)
        }
    }

    @Serializable
    @Parcelize
    data class Notifications(val providerId: String) : AppDest() {
        @IgnoredOnParcel @Transient override val label = "Notifications"
        @IgnoredOnParcel @Transient override val parent: MotionDest = Messages
        @IgnoredOnParcel @Transient override val pane = MotionPaneType.DETAIL
        @IgnoredOnParcel @Transient override val showNavigation = false
        @Composable
        override fun Content(onNavigate: MotionNavigator, onBack: () -> Unit, searchQuery: String, onFabAction: ((() -> Unit) -> Unit) -> Unit) {
            NotificationsPage(providerId, onNavigate, onBack)
        }
    }

    @Serializable
    @Parcelize
    data object Locker : AppDest() {
        @IgnoredOnParcel @Transient override val pane = MotionPaneType.LIST
        @IgnoredOnParcel
        @Transient
        override val label = "Locker"
        @IgnoredOnParcel @Transient override val icon = MotionIcons.Outlined.Lock
        @IgnoredOnParcel
        @Transient
        override val filledIcon = R.drawable.ic_lock
        @IgnoredOnParcel
        @Transient
        override val outlineIcon = R.drawable.ic_lock_outline
        @IgnoredOnParcel
        @Transient
        override val showNavigation = true

        @Composable
        override fun Content(
            onNavigate: MotionNavigator,
            onBack: () -> Unit,
            searchQuery: String,
            onFabAction: ((() -> Unit) -> Unit) -> Unit
        ) {
            com.feldman.scholix.lockerim.LockerCodesPage(onNavigate)
        }
    }

    @Serializable
    @Parcelize
    data object LockerContents : AppDest() {
        @IgnoredOnParcel @Transient override val label = "Contents"
        @IgnoredOnParcel @Transient override val parent: MotionDest = Locker
        @IgnoredOnParcel @Transient override val pane = MotionPaneType.DETAIL
        @Composable
        override fun Content(onNavigate: MotionNavigator, onBack: () -> Unit, searchQuery: String,
                             onFabAction: ((() -> Unit) -> Unit) -> Unit) {
            val state = LocalAppState.current
            val vm = state.lockerViewModel ?: androidx.lifecycle.viewmodel.compose.viewModel(
                factory = com.feldman.scholix.pages.LockerViewModelFactory(state.repository))
            androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
                com.feldman.scholix.ui.components.SettingsTopBar("Contents", onBack)
                LockerApp(Modifier.weight(1f), vm, state.platforms, includeTopInset = false)
            }
        }
    }

    @Serializable
    @Parcelize
    data class LockerCodeEditor(val id: String = "") : AppDest() {
        @IgnoredOnParcel @Transient override val label = "Locker code"
        @IgnoredOnParcel @Transient override val parent: MotionDest = Locker
        @IgnoredOnParcel @Transient override val pane = MotionPaneType.DETAIL
        @Composable
        override fun Content(onNavigate: MotionNavigator, onBack: () -> Unit, searchQuery: String,
                             onFabAction: ((() -> Unit) -> Unit) -> Unit) {
            com.feldman.scholix.lockerim.LockerCodeEditorPage(id, onBack)
        }
    }

    @Serializable
    @Parcelize
    data object Tiktek : AppDest() {
        @IgnoredOnParcel
        @Transient
        override val label = "Tiktek"
        @IgnoredOnParcel @Transient override val icon = MotionIcons.Outlined.MenuBook
        @IgnoredOnParcel
        @Transient
        override val filledIcon = R.drawable.ic_live_help
        @IgnoredOnParcel
        @Transient
        override val outlineIcon = R.drawable.ic_live_help_outline

        @Composable
        override fun Content(onNavigate: MotionNavigator, onBack: () -> Unit, searchQuery: String, onFabAction: ((() -> Unit) -> Unit) -> Unit) {
            TiktekBooksPage(onOpenBook = { id, title, subjectId ->
                onNavigate(TiktekBook(id, title, subjectId))
            })
        }
    }

    @Serializable
    @Parcelize
    data class TiktekBook(val bookId: String, val bookName: String, val subjectId: String) : AppDest() {
        @IgnoredOnParcel
        @Transient
        override val label = "Book"
        @IgnoredOnParcel
        @Transient
        override val filledIcon = R.drawable.ic_docs
        @IgnoredOnParcel
        @Transient
        override val outlineIcon = R.drawable.ic_docs_outline
        @IgnoredOnParcel
        @Transient
        override val parent: MotionDest = Tiktek
        @IgnoredOnParcel
        @Transient
        override val showNavigation = false

        @Composable
        override fun Content(onNavigate: MotionNavigator, onBack: () -> Unit, searchQuery: String, onFabAction: ((() -> Unit) -> Unit) -> Unit) {
            TiktekBookPage(bookId, bookName, subjectId, onBack) { imageUrl ->
                onNavigate(TiktekSolution(imageUrl))
            }
        }
    }

    @Serializable
    @Parcelize
    data class TiktekSolution(val imageUrl: String) : AppDest() {
        @IgnoredOnParcel
        @Transient
        override val label = "Solution"
        @IgnoredOnParcel
        @Transient
        override val filledIcon = R.drawable.ic_docs
        @IgnoredOnParcel
        @Transient
        override val outlineIcon = R.drawable.ic_docs_outline
        @IgnoredOnParcel
        @Transient
        override val parent: MotionDest = Tiktek
        @IgnoredOnParcel
        @Transient
        override val showNavigation = false

        @Composable
        override fun Content(onNavigate: MotionNavigator, onBack: () -> Unit, searchQuery: String, onFabAction: ((() -> Unit) -> Unit) -> Unit) {
            TiktekSolutionPage(imageUrl, onBack)
        }
    }

    @Serializable
    @Parcelize
    data object Settings : AppDest() {
        @IgnoredOnParcel @Transient override val showNavigation = false
        @IgnoredOnParcel
        @Transient
        override val label = "Settings"
        @IgnoredOnParcel @Transient override val icon = MotionIcons.Outlined.Settings
        @IgnoredOnParcel
        @Transient
        override val filledIcon = R.drawable.ic_settings
        @IgnoredOnParcel
        @Transient
        override val outlineIcon = R.drawable.ic_settings_outline

        @Composable
        override fun Content(
            onNavigate: MotionNavigator,
            onBack: () -> Unit,
            searchQuery: String,
            onFabAction: ((() -> Unit) -> Unit) -> Unit
        ) {
            SettingsPage(
                onOpenPlatforms = { onNavigate(Platforms) },
                onOpenAppearance = { onNavigate(Appearance) },
                onOpenNavigation = { onNavigate(NavigationSettings) },
                onOpenCrashLogs = { onNavigate(CrashLogs) },
                onBack = onBack,
                modifier = Modifier.fillMaxSize()
            )
        }
    }

    @Serializable
    @Parcelize
    data object NavigationSettings : AppDest() {
        @IgnoredOnParcel @Transient override val label = "Navigation"
        @IgnoredOnParcel @Transient override val parent: MotionDest = Settings
        @IgnoredOnParcel @Transient override val showNavigation = false

        @Composable
        override fun Content(onNavigate: MotionNavigator, onBack: () -> Unit, searchQuery: String, onFabAction: ((() -> Unit) -> Unit) -> Unit) {
            NavigationSettingsPage(onBack)
        }
    }

    @Serializable
    @Parcelize
    data object CrashLogs : AppDest() {
        @IgnoredOnParcel @Transient override val label = "Crash logs"
        @IgnoredOnParcel @Transient override val parent: MotionDest = Settings
        @IgnoredOnParcel @Transient override val showNavigation = false

        @Composable
        override fun Content(onNavigate: MotionNavigator, onBack: () -> Unit, searchQuery: String, onFabAction: ((() -> Unit) -> Unit) -> Unit) {
            CrashLogsPage(onBack)
        }
    }

    @Serializable
    @Parcelize
    data object PortionsSettings : AppDest() {
        @IgnoredOnParcel @Transient override val label = "Portions"
        @IgnoredOnParcel @Transient override val parent: MotionDest = Settings
        @IgnoredOnParcel @Transient override val showNavigation = false

        @Composable
        override fun Content(onNavigate: MotionNavigator, onBack: () -> Unit, searchQuery: String, onFabAction: ((() -> Unit) -> Unit) -> Unit) {
            LaunchedEffect(Unit) { onBack() }
        }
    }

    @Serializable
    @Parcelize
    data class SubjectPortionsSettings(val providerId: String = "", val subject: String = "", val weeklyHours: Int? = null) : AppDest() {
        @IgnoredOnParcel @Transient override val label = "Portions"
        @IgnoredOnParcel @Transient override val parent: MotionDest = Attendance
        @IgnoredOnParcel @Transient override val showNavigation = false

        @Composable
        override fun Content(onNavigate: MotionNavigator, onBack: () -> Unit, searchQuery: String, onFabAction: ((() -> Unit) -> Unit) -> Unit) {
            val provider = LocalAppState.current.platforms.firstOrNull { it.id == providerId }
            if (provider?.supportsAttendance == true && subject.isNotBlank()) {
                PortionsSettingsPage(providerId, subject, onNavigate, onBack, weeklyHours)
            }
        }
    }

    @Serializable
    @Parcelize
    data object Appearance : AppDest() {
        @IgnoredOnParcel
        @Transient
        override val label = "Appearance"
        @IgnoredOnParcel
        @Transient
        override val filledIcon = R.drawable.ic_settings
        @IgnoredOnParcel
        @Transient
        override val outlineIcon = R.drawable.ic_settings_outline
        @IgnoredOnParcel
        @Transient
        override val parent: MotionDest = Settings
        @IgnoredOnParcel
        @Transient
        override val showNavigation = false

        @Composable
        override fun Content(
            onNavigate: MotionNavigator,
            onBack: () -> Unit,
            searchQuery: String,
            onFabAction: ((() -> Unit) -> Unit) -> Unit
        ) {
            AppearanceSettingsPage(onBack = onBack)
        }
    }

    @Serializable
    @Parcelize
    data object Platforms : AppDest() {
        @IgnoredOnParcel
        @Transient
        override val label = "Providers"
        @IgnoredOnParcel
        @Transient
        override val filledIcon = R.drawable.ic_account
        @IgnoredOnParcel
        @Transient
        override val outlineIcon = R.drawable.ic_account_outline
        @IgnoredOnParcel
        @Transient
        override val parent: MotionDest = Settings
        @IgnoredOnParcel
        @Transient
        override val showNavigation = false

        @Composable
        override fun Content(
            onNavigate: MotionNavigator,
            onBack: () -> Unit,
            searchQuery: String,
            onFabAction: ((() -> Unit) -> Unit) -> Unit
        ) {
            val state = LocalAppState.current
            PlatformsPage(
                modifier = Modifier.fillMaxSize(),
                onPlatformsChanged = state.onPlatformsChanged,
                onLogout = state.onLogout,
                onAddPlatform = { onNavigate(AddPlatform) },
                onEditProvider = { providerId -> onNavigate(EditProvider(providerId)) },
                platforms = state.platforms,
                onBack = onBack
            )
        }
    }

    @Serializable
    @Parcelize
    data object AddPlatform : AppDest() {
        @IgnoredOnParcel
        @Transient
        override val label = "Add provider"
        @IgnoredOnParcel
        @Transient
        override val parent: MotionDest = Platforms
        @IgnoredOnParcel
        @Transient
        override val pane: MotionPaneType = MotionPaneType.BOTTOM_SHEET
        @IgnoredOnParcel
        @Transient
        override val bottomSheetEffects = MotionBottomSheetEffects(
            blurBackground = true,
            blurSheet = false,
            darkenBackground = true,
            backdropScope = MotionBottomSheetBackdropScope.PANE
        )
        @IgnoredOnParcel
        @Transient
        override val showNavigation = false

        @Composable
        override fun Content(
            onNavigate: MotionNavigator,
            onBack: () -> Unit,
            searchQuery: String,
            onFabAction: ((() -> Unit) -> Unit) -> Unit
        ) {
            AddPlatformSheet(
                onAdded = LocalAppState.current.onPlatformsChanged,
                onClose = onBack
            )
        }
    }

    @Serializable
    @Parcelize
    data class EditProvider(
        val providerId: String,
        /** The page that asked to sign in again, so closing the sheet returns there, not to Settings. */
        val origin: AppDest? = null,
    ) : AppDest() {
        @IgnoredOnParcel
        @Transient
        override val label = "Edit provider"
        @IgnoredOnParcel
        @Transient
        override val parent: MotionDest = origin ?: Platforms
        @IgnoredOnParcel
        @Transient
        override val pane: MotionPaneType = MotionPaneType.BOTTOM_SHEET
        @IgnoredOnParcel
        @Transient
        override val bottomSheetEffects = MotionBottomSheetEffects(
            blurBackground = true,
            blurSheet = false,
            darkenBackground = true,
            backdropScope = MotionBottomSheetBackdropScope.PANE
        )
        @IgnoredOnParcel
        @Transient
        override val showNavigation = false

        @Composable
        override fun Content(
            onNavigate: MotionNavigator,
            onBack: () -> Unit,
            searchQuery: String,
            onFabAction: ((() -> Unit) -> Unit) -> Unit
        ) {
            val state = LocalAppState.current
            val provider = state.platforms.firstOrNull { it.id == providerId }
            if (provider != null) {
                EditProviderSheet(
                    provider = provider,
                    onChanged = state.onPlatformsChanged,
                    onClose = onBack
                )
            } else {
                LaunchedEffect(providerId) { onBack() }
            }
        }
    }

    @Serializable
    @Parcelize
    data class SchoolPortionsTable(val initialWeeklyHours: Int? = null) : AppDest() {
        @IgnoredOnParcel
        @Transient
        override val label = "School portions table"
        @IgnoredOnParcel
        @Transient
        override val parent: MotionDest = Attendance
        @IgnoredOnParcel
        @Transient
        override val pane = MotionPaneType.BOTTOM_SHEET
        @IgnoredOnParcel
        @Transient
        override val bottomSheetEffects = MotionBottomSheetEffects(
            blurBackground = true,
            blurSheet = false,
            darkenBackground = true,
            backdropScope = MotionBottomSheetBackdropScope.FULL_SCREEN
        )
        @IgnoredOnParcel
        @Transient
        override val showNavigation = false

        @Composable
        override fun Content(
            onNavigate: MotionNavigator,
            onBack: () -> Unit,
            searchQuery: String,
            onFabAction: ((() -> Unit) -> Unit) -> Unit
        ) {
            com.feldman.scholix.attendance.SchoolPortionsTableSheet(
                onClose = onBack,
                currentWeeklyHours = initialWeeklyHours
            )
        }
    }

    @Serializable
    @Parcelize
    data object Login : AppDest() {
        @IgnoredOnParcel
        @Transient
        override val label = "Login"
        @IgnoredOnParcel
        @Transient
        override val filledIcon = R.drawable.ic_login
        @IgnoredOnParcel
        @Transient
        override val showNavigation = false

        @Composable
        override fun Content(
            onNavigate: MotionNavigator,
            onBack: () -> Unit,
            searchQuery: String,
            onFabAction: ((() -> Unit) -> Unit) -> Unit
        ) {
            val state = LocalAppState.current
            LoginPage(
                onLoginSuccess = {
                    state.onLoginSuccess()
                    onNavigate(Grades, resetStack = true)
                },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}
