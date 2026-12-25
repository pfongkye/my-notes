package dev.pfongkye.ideas.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.data.CardEntity
import dev.pfongkye.ideas.data.CardKind
import dev.pfongkye.ideas.data.CardStatus
import dev.pfongkye.ideas.data.CardTaskEntity
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Renders the to-do and note screens into docs/pr-screenshots/todo-notes, in English and French. Skipped unless
 * Gradle is run with -Pscreenshots.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class TodoScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val zone = ZoneId.of("Europe/Paris")
    private val today = LocalDate.of(2026, 6, 3)
    private val now = DueDates.withTime(today, LocalTime.of(10, 0), zone)

    private fun task(id: String, text: String, position: Int, done: Boolean = false, dueAt: Long? = null, hasTime: Boolean = false) =
        CardTaskEntity(id, "1", text, done, dueAt, hasTime, position, now)

    private val tasks = listOf(
        task("t1", "Book the train tickets", 0, dueAt = DueDates.dateOnly(today.minusDays(1), zone)),
        task("t2", "Call the plumber", 1, dueAt = DueDates.withTime(today.plusDays(1), LocalTime.of(15, 30), zone), hasTime = true),
        task("t3", "Buy milk and bread", 2, done = true),
        task("t4", "Print the boarding passes", 3),
    )

    private fun card(kind: CardKind, tasks: List<CardTaskEntity>) = CardDetail(
        card = CardEntity(
            "1", "Weekend trip to Lyon", "Things to sort out before leaving on Friday.",
            "Train at 8:12 on Friday. Hotel is already booked.", CardStatus.INBOX, now, now, "", "structure.v2",
            kind = kind, eventStartAt = DueDates.withTime(today.plusDays(3), LocalTime.of(8, 12), zone), eventAllDay = false,
        ),
        tags = listOf("trip", "errands"),
        questions = emptyList(),
        edited = emptySet(),
        tasks = tasks,
    )

    private fun shoot(name: String, height: Int, width: Int = 360, fontScale: Float = 1.0f, before: () -> Unit = {}, content: @Composable () -> Unit) {
        assumeTrue(System.getProperty("screenshots") == "true")
        val dir = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        for (lang in listOf("en", "fr")) {
            RuntimeEnvironment.setQualifiers("+$lang-w${width}dp-h${height}dp")
            compose.setContent {
                IdeasTheme {
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                        Box(Modifier.size(width.dp, height.dp)) { content() }
                    }
                }
            }
            before()
            compose.onRoot().captureRoboImage(File(dir, "$name-$lang.png").path)
        }
    }

    private val attach = AttachActions({}, {}, {})

    @Test
    fun composerWithKindSelector() = shoot("composer-kind", 640) {
        ComposerScreen(ComposerState(kind = CardKind.TODO), attach, {}, {}, {}, {}, {})
    }

    @Test
    fun todoCardWithChecklist() = shoot("todo-card-checklist", 1400) {
        CardDetailScreen(
            card(CardKind.TODO, tasks), null, null, null, {}, {}, { _, _ -> }, {}, {},
            nowMillis = now, zone = zone,
        )
    }

    @Test
    fun ideaCardWithCollapsedChecklist() = shoot("idea-card-checklist-collapsed", 1300) {
        CardDetailScreen(
            card(CardKind.IDEA, emptyList()).let { it.copy(card = it.card.copy(eventStartAt = null)) },
            null, null, null, {}, {}, { _, _ -> }, {}, {},
            nowMillis = now, zone = zone,
        )
    }

    private val libraryCards = listOf(
        CardListItem("1", "Weekend trip to Lyon", "Things to sort out before leaving on Friday.", listOf("trip"), now, CardStatus.KEPT, CardKind.TODO, 1, 4),
        CardListItem("2", "Meeting notes, product review", "Decisions and open points.", listOf("work"), now - 86_400_000, CardStatus.KEPT, CardKind.NOTE),
        CardListItem("3", "Offline-first sync for the notes app", "Use a local queue and replay it.", listOf("sync"), now - 2 * 86_400_000, CardStatus.INBOX),
        CardListItem("4", "Renew the passport", "Appointment to book at the town hall.", listOf("admin"), now - 3 * 86_400_000, CardStatus.KEPT, CardKind.TODO, 0, 2),
    )

    private fun library(dueSoonIds: Set<String>) = @Composable {
        LibraryScreen(
            false, 0, null, libraryCards, emptyList(), null, { QueuedReason.WAITING }, attach, {}, {}, {}, {}, {}, {}, {},
            dueSoonIds = dueSoonIds,
        )
    }

    private fun tap(label: Int) {
        // The saved state of the English pass can come back in the French pass, so only tap a chip that is not selected.
        val node = compose.onNodeWithText(RuntimeEnvironment.getApplication().getString(label))
        if (node.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected) != true) node.performClick()
        compose.waitForIdle()
    }

    @Test
    fun libraryWithKindBadges() = shoot("library-badges", 700, content = library(setOf("1")))

    @Test
    fun libraryFilterTodos() = shoot("library-filter-todos", 760, before = { tap(R.string.library_filter_todos) }, content = library(setOf("1")))

    @Test
    fun libraryFilterTodosDueSoon() = shoot(
        "library-filter-due-soon", 760,
        before = { tap(R.string.library_filter_todos); tap(R.string.library_filter_due_soon) },
        content = library(setOf("1")),
    )

    @Test
    fun libraryFilterEmpty() = shoot(
        "library-filter-empty", 760,
        before = { tap(R.string.library_filter_notes); tap(R.string.library_filter_due_soon) },
        content = library(setOf("1")),
    )

    private fun notifications(granted: Boolean) {
        val app = RuntimeEnvironment.getApplication()
        val permission = android.Manifest.permission.POST_NOTIFICATIONS
        if (granted) org.robolectric.Shadows.shadowOf(app).grantPermissions(permission)
        else org.robolectric.Shadows.shadowOf(app).denyPermissions(permission)
    }

    private fun keptCard(status: CardStatus) = card(CardKind.TODO, tasks).let { it.copy(card = it.card.copy(status = status)) }

    /** A Kept card with a due date while the notification permission is missing. */
    @Test
    fun remindersOffWithoutNotificationPermission() {
        notifications(granted = false)
        shoot("reminders-permission-off", 1500) {
            CardDetailScreen(keptCard(CardStatus.KEPT), null, null, null, {}, {}, { _, _ -> }, {}, {}, nowMillis = now, zone = zone)
        }
    }

    /** An inbox card with a due date and the permission granted: reminders start when the status is Kept. */
    @Test
    fun remindersStartWhenTheCardIsKept() {
        notifications(granted = true)
        shoot("reminders-inbox-hint", 1500) {
            CardDetailScreen(keptCard(CardStatus.INBOX), null, null, null, {}, {}, { _, _ -> }, {}, {}, nowMillis = now, zone = zone)
        }
    }
}
