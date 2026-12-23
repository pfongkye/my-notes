package dev.pfongkye.ideas.ui

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onAllNodesWithText
import dev.pfongkye.ideas.profile.CustomField
import dev.pfongkye.ideas.profile.PersonLine
import dev.pfongkye.ideas.profile.FieldKind
import dev.pfongkye.ideas.profile.Person
import dev.pfongkye.ideas.profile.PersonType
import dev.pfongkye.ideas.profile.Profile
import dev.pfongkye.ideas.profile.ProfileChoice
import dev.pfongkye.ideas.profile.ProfilePhase
import dev.pfongkye.ideas.profile.ProfileUi
import dev.pfongkye.ideas.profile.StandardField
import dev.pfongkye.ideas.profile.StandardFields
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The screens of "Mes informations" and "Pour qui ?". Names are invented. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h900dp-xxhdpi")
class ProfileScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val fields = StandardFields(
        listOf(
            StandardField("last_name", "Nom", "Last name", "Identité", FieldKind.NAME),
            StandardField("first_name", "Prénom", "First name", "Identité", FieldKind.NAME),
            StandardField("birth_date", "Date de naissance", "Date of birth", "Identité", FieldKind.DATE),
            StandardField("phone", "Téléphone portable", "Mobile phone", "Contact", FieldKind.PHONE, formatHint = "06 12 34 56 78"),
            StandardField("postal_code", "Code postal", "Postal code", "Contact", FieldKind.POSTAL_CODE),
            StandardField("social_security", "Numéro de sécurité sociale", "Social security number", "Santé", FieldKind.SOCIAL_SECURITY),
            StandardField("iban", "IBAN", "IBAN", "Administratif", FieldKind.TEXT),
        ),
    )
    private val camille = Person("a", PersonType.ME, "Camille", mapOf("last_name" to "Durand", "phone" to "0612345678"))
    private val lea = Person("b", PersonType.CHILD, "Léa", mapOf("first_name" to "Léa"), listOf(CustomField("Cantine", "Oui")))
    private val ready = ProfileUi(ProfilePhase.READY, Profile(listOf(camille, lea)))

    private fun secure() = compose.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    @Test
    fun theScreenSetsFlagSecureAndClearsItWhenLeft() {
        var shown by mutableStateOf(true)
        compose.setContent { IdeasTheme { if (shown) ProfileScreen(ready, fields, ProfileActions()) } }
        compose.waitForIdle()
        assertTrue(secure())
        shown = false
        compose.waitForIdle()
        assertFalse(secure())
    }

    @Test
    fun theListShowsThePeopleAndSaysNothingIsRestoredOnANewPhone() {
        compose.setContent { IdeasTheme { ProfileScreen(ready, fields, ProfileActions()) } }
        compose.onNodeWithText("Camille").assertIsDisplayed()
        compose.onNodeWithText("Léa").assertIsDisplayed()
        compose.onNodeWithText("Me · 2 details").assertIsDisplayed()
        compose.onNodeWithText("Child · 2 details").assertIsDisplayed()
        compose.onNodeWithText("Saved on this phone only", substring = true).assertIsDisplayed()
        compose.onNodeWithText("not restored", substring = true).assertIsDisplayed()
    }

    @Test
    fun openingAPersonAndAddingOneAreReported() {
        val opened = mutableListOf<String>()
        val added = mutableListOf<Pair<PersonType, String>>()
        compose.setContent { IdeasTheme { ProfileScreen(ready, fields, ProfileActions(onOpenPerson = { opened += it }, onAddPerson = { t, n -> added += t to n })) } }
        compose.onNodeWithText("Camille").performClick()
        assertEquals(listOf("a"), opened)
        // The add dialog holds a text field: under Robolectric a text field in a dialog window never gets idle, so the
        // dialog is not opened here. Adding a person is covered by ProfileEditorTest.
        compose.onNodeWithText("Add a person").assertIsEnabled()
        assertTrue(added.isEmpty())
    }

    @Test
    fun deletingEverythingAsksFirstAndSaysItCannotBeUndone() {
        var deleted = 0
        compose.setContent { IdeasTheme { ProfileScreen(ready, fields, ProfileActions(onDeleteAll = { deleted++ })) } }
        compose.onNodeWithText("Delete all my details").performClick()
        compose.onNodeWithText("This cannot be undone", substring = true).assertIsDisplayed()
        assertEquals(0, deleted)
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(0, deleted)
        compose.onNodeWithText("Delete all my details").performClick()
        compose.onNodeWithText("Delete").performClick()
        assertEquals(1, deleted)
    }

    @Test
    fun deleteAllIsDisabledWhenThereIsNothingToDelete() {
        compose.setContent { IdeasTheme { ProfileScreen(ProfileUi(ProfilePhase.READY), fields, ProfileActions()) } }
        compose.onNodeWithText("Delete all my details").assertIsNotEnabled()
        compose.onNodeWithText("Nobody yet", substring = true).assertIsDisplayed()
    }

    @Test
    fun theLockToggleReportsTheNewValue() {
        val calls = mutableListOf<Boolean>()
        compose.setContent { IdeasTheme { ProfileScreen(ready, fields, ProfileActions(onToggleLock = { calls += it })) } }
        compose.onNodeWithText("Lock with the device code or fingerprint").assertIsDisplayed()
        compose.onNode(androidx.compose.ui.test.isToggleable()).performClick()
        assertEquals(listOf(true), calls)
    }

    @Test
    fun aLockedScreenShowsNoValueAndOffersToUnlock() {
        var unlocked = 0
        compose.setContent { IdeasTheme { ProfileScreen(ProfileUi(ProfilePhase.LOCKED, lockEnabled = true), fields, ProfileActions(onUnlock = { unlocked++ })) } }
        compose.onNodeWithText("Your details are locked").assertIsDisplayed()
        compose.onNodeWithText("Unlock").performClick()
        assertEquals(1, unlocked)
    }

    @Test
    fun anUnreadableFileOffersOnlyToDeleteEverything() {
        compose.setContent { IdeasTheme { ProfileScreen(ProfileUi(ProfilePhase.UNREADABLE), fields, ProfileActions()) } }
        compose.onNodeWithText("cannot be read", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Delete all my details").assertIsEnabled()
    }

    @Test
    fun theEditorShowsSectionsWarningsAndAddsFields() {
        val sets = mutableListOf<Triple<String, String, String>>()
        val customs = mutableListOf<String>()
        compose.setContent {
            IdeasTheme {
                ProfileScreen(
                    ready.copy(openPersonId = "a"), fields,
                    ProfileActions(onSetField = { id, k, t -> sets += Triple(id, k, t) }, onAddCustom = { _, l -> customs += l }),
                )
            }
        }
        compose.onNodeWithText("Identity").assertIsDisplayed()
        compose.onNodeWithText("Last name").assertIsDisplayed()
        compose.onNodeWithText("06 12 34 56 78").assertIsDisplayed()
        // Every standard field of Identity is already shown: the dialog offers only a field of one's own.
        compose.onAllNodesWithText("Add a field").onFirst().performClick()
        compose.onNodeWithText("Add a field: Identity").assertIsDisplayed()
        compose.onNodeWithText("A field of my own").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Postal code").performTextInput("69")
        compose.onNodeWithText("To check: 5 digits").assertIsDisplayed()
        assertEquals(Triple("a", "postal_code", "69"), sets.last())
        compose.onNode(androidx.compose.ui.test.hasScrollAction()).performScrollToNode(hasText("Social security number"))
        compose.onNodeWithText("Social security number").performTextInput("123")
        compose.onNodeWithText("Unusual number", substring = true).assertIsDisplayed()
    }

    @Test
    fun copyFromAnotherPersonReportsTheKeys() {
        val copies = mutableListOf<Triple<String, String, Set<String>>>()
        compose.setContent { IdeasTheme { ProfileScreen(ready.copy(openPersonId = "b"), fields, ProfileActions(onCopyFrom = { t, f, k -> copies += Triple(t, f, k) })) } }
        compose.onNodeWithText("Copy from another person").performClick()
        compose.onNodeWithText("Copy").performClick()
        assertEquals("b", copies.single().first)
        assertEquals("a", copies.single().second)
        assertTrue("address" in copies.single().third)
    }

    @Test
    fun whoCanBeChosenInOrderAndNeedsAtLeastOnePerson() {
        val people = listOf(PersonLine("a", "Camille", PersonType.ME), PersonLine("b", "Alex", PersonType.PARTNER), PersonLine("c", "Léa", PersonType.CHILD))
        val chosen = mutableListOf<ProfileChoice>()
        compose.setContent { IdeasTheme { ProfileWhoDialog(people, emptyList(), { chosen += it }, {}, {}) } }
        compose.onNodeWithText("Who is the form for?").assertIsDisplayed()
        compose.onNodeWithText("Fill the form").assertIsNotEnabled()
        compose.onNodeWithText("Léa").performClick()
        compose.onNodeWithText("Alex").performClick()
        compose.onNodeWithText("Camille").performClick()
        compose.onNodeWithText("Fill the form").performClick()
        assertEquals(listOf(ProfileChoice("c", listOf("b", "a"))), chosen)
    }

    @Test
    fun whoWithNoPeopleOnlyOffersToEdit() {
        var edited = 0
        compose.setContent { IdeasTheme { ProfileWhoDialog(emptyList(), emptyList(), {}, { edited++ }, {}) } }
        compose.onNodeWithText("No details saved yet", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Fill the form").assertDoesNotExist()
        compose.onNodeWithText("Edit my details").performClick()
        assertEquals(1, edited)
    }
}
