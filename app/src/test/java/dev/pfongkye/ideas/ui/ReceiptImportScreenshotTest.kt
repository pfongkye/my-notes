package dev.pfongkye.ideas.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.pfongkye.ideas.expenses.imports.ImportSummary
import dev.pfongkye.ideas.expenses.imports.ReceiptFolderState
import dev.pfongkye.ideas.expenses.imports.ReceiptFolderStatus
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Renders the receipt import screens into docs/pr-screenshots/receipt-import-linking, in English and French: the
 * confirmation after a share import, the folder settings, a proposal with its reasons (lunch card case) and the details
 * of a linked expense. Skipped unless Gradle is run with -Pscreenshots. All data is made up.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class ReceiptImportScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private fun shoot(name: String, lang: String, height: Int, click: String? = null, content: @Composable () -> Unit) {
        assumeTrue(System.getProperty("screenshots") == "true")
        val out = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        RuntimeEnvironment.setQualifiers("+$lang-w360dp-h${height}dp")
        compose.setContent {
            IdeasTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.size(360.dp, height.dp).padding(16.dp)) { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { content() } }
                }
            }
        }
        click?.let { compose.onNode(hasText(it) and hasClickAction()).performClick() }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(File(out, "$name-$lang.png").path)
    }

    private fun share(lang: String) = shoot("share-import-feedback", lang, 110) {
        // The share target shows this sentence as a toast, the card shows the same sentence.
        ImportFeedback(importFeedbackText(LocalContext.current, ImportSummary(imported = 2, duplicates = 1)))
    }

    private fun folder(lang: String) = shoot("folder-settings", lang, 820) {
        val checked = LocalDateTime.of(2025, 3, 12, 18, 30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        ReceiptFolderSection(
            state = ReceiptFolderState(
                treeUri = "content://com.android.externalstorage.documents/tree/primary%3ADownload%2FReceipts",
                status = ReceiptFolderStatus.OK, autoCheck = true, lastCheckAt = checked, lastResult = ImportSummary(imported = 2, duplicates = 1),
            ),
            onPick = {}, onRemove = {}, onCheckNow = {}, onAuto = {},
        )
        ReceiptFolderSection(
            state = ReceiptFolderState(treeUri = "content://com.android.externalstorage.documents/tree/primary%3ADownload%2FReceipts", status = ReceiptFolderStatus.NEEDS_REPICK),
            onPick = {}, onRemove = {}, onCheckNow = {}, onAuto = {},
        )
    }

    private fun proposal(lang: String) = shoot("receipt-proposal", lang, 450, click = null) {
        ReceiptLinksEntry(1, {})
        ReceiptLinkCard(ReceiptImportFixtures.suggestion, "EUR", onLink = {}, onReject = {})
    }

    private fun proposalOthers(lang: String) = shoot("receipt-proposal-others", lang, 760, click = "Other candidates (2)".takeIf { lang == "en" } ?: "Autres candidats (2)") {
        ReceiptLinkCard(ReceiptImportFixtures.suggestion, "EUR", onLink = {}, onReject = {})
    }

    private fun linked(lang: String) = shoot("linked-expense-details", lang, 300) {
        ReceiptInfoBlock(ReceiptImportFixtures.info, "EUR", onUnlink = {})
    }

    @Test fun shareEn() = share("en")
    @Test fun shareFr() = share("fr")
    @Test fun folderEn() = folder("en")
    @Test fun folderFr() = folder("fr")
    @Test fun proposalEn() = proposal("en")
    @Test fun proposalFr() = proposal("fr")
    @Test fun proposalOthersEn() = proposalOthers("en")
    @Test fun proposalOthersFr() = proposalOthers("fr")
    @Test fun linkedEn() = linked("en")
    @Test fun linkedFr() = linked("fr")
}
