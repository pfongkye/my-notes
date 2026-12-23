package dev.pfongkye.ideas.profile

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The state machine behind "Mes informations", with a fake lock and a fake cipher. Names are invented. */
class ProfileEditorTest {
    @get:Rule val tmp = TemporaryFolder()

    private class Setting(override var enabled: Boolean = false) : ProfileLockSetting
    private class Auth(var result: AuthResult = AuthResult.OK) : ProfileAuthenticator {
        override fun available() = result != AuthResult.UNAVAILABLE
        override suspend fun authenticate() = result
    }

    private val fields = StandardFields(
        listOf(
            StandardField("first_name", "Prénom", "First name", "Identité", FieldKind.NAME),
            StandardField("birth_date", "Date de naissance", "Date of birth", "Identité", FieldKind.DATE),
            StandardField("address", "Adresse", "Address", "Contact", FieldKind.TEXT),
            StandardField("postal_code", "Code postal", "Postal code", "Contact", FieldKind.POSTAL_CODE),
            StandardField("city", "Ville", "City", "Contact", FieldKind.TEXT),
            StandardField("phone", "Téléphone portable", "Mobile phone", "Contact", FieldKind.PHONE),
            StandardField("social_security", "Sécu", "SSN", "Santé", FieldKind.SOCIAL_SECURITY),
        ),
    )
    private val store by lazy { ProfileStore(File(tmp.root, "profile"), FakeProfileCrypto()) }
    private val setting = Setting()
    private var ids = 0
    private fun editor(clock: () -> Long = { 0L }) = ProfileEditor(store, ProfileLockGate(setting, clock), fields) { "id${++ids}" }

    private suspend fun ready(): ProfileEditor = editor().also { it.open(Auth()) }
    private fun ProfileEditor.ui() = state.value

    @Test
    fun opensEmptyThenAddsAPersonAndWritesIt() = runTest {
        val e = ready()
        assertEquals(ProfilePhase.READY, e.ui().phase)
        val id = e.addPerson(PersonType.ME, "  Camille  ")
        assertEquals(id, e.ui().openPersonId)
        assertEquals("Camille", e.ui().openPerson?.displayName)
        assertEquals("Camille", (store.load() as ProfileLoad.Loaded).profile.people.single().displayName)
        assertFalse(e.ui().dirty)
    }

    @Test
    fun valuesAreStoredInTheirFormAndFlushedOnLeaving() = runTest {
        val e = ready()
        val id = e.addPerson(PersonType.ME, "Camille")
        e.setField(id, "phone", "06 12 34 56 78")
        e.setField(id, "birth_date", "17/05/1985")
        e.setField(id, "social_security", "285057800608436")
        assertTrue(e.ui().dirty)
        // Not written yet.
        assertTrue((store.load() as ProfileLoad.Loaded).profile.people.single().fields.isEmpty())
        e.closePerson()
        val saved = (store.load() as ProfileLoad.Loaded).profile.people.single().fields
        assertEquals("0612345678", saved["phone"])
        assertEquals("1985-05-17", saved["birth_date"])
        assertEquals("2 85 05 78 006 084 36", saved["social_security"])
        assertNull(e.ui().openPersonId)
    }

    @Test
    fun aBlankValueRemovesTheField() = runTest {
        val e = ready()
        val id = e.addPerson(PersonType.ME, "Camille")
        e.setField(id, "city", "Lyon")
        e.setField(id, "city", "  ")
        assertFalse(e.ui().openPerson!!.fields.containsKey("city"))
    }

    @Test
    fun anInvalidValueIsKeptAsTypedAndNeverBlocksSaving() = runTest {
        val e = ready()
        val id = e.addPerson(PersonType.ME, "Camille")
        e.setField(id, "postal_code", "69")
        e.setField(id, "social_security", "123")
        e.flush()
        assertEquals("69", e.ui().openPerson!!.fields["postal_code"])
        assertEquals(false, e.check("postal_code", "69")!!.valid)
        assertTrue(e.check("social_security", "123")!!.warning)
        assertTrue(e.check("phone", "0612345678")!!.valid)
    }

    @Test
    fun unknownKeysAreIgnoredAndRemoveFieldDeletesTheValue() = runTest {
        val e = ready()
        val id = e.addPerson(PersonType.ME, "Camille")
        e.setField(id, "nope", "x")
        assertTrue(e.ui().openPerson!!.fields.isEmpty())
        e.setField(id, "city", "Lyon")
        e.removeField(id, "city")
        assertTrue(e.ui().openPerson!!.fields.isEmpty())
    }

    @Test
    fun customFieldsAreAddedEditedAndRemoved() = runTest {
        val e = ready()
        val id = e.addPerson(PersonType.ME, "Camille")
        e.addCustom(id, " Numéro adhérent ", "")
        e.addCustom(id, "   ")
        assertEquals(listOf(CustomField("Numéro adhérent", "")), e.ui().openPerson!!.custom)
        e.setCustom(id, 0, "Numéro adhérent", "A-12")
        assertEquals("A-12", e.ui().openPerson!!.custom[0].value)
        e.removeCustom(id, 0)
        assertTrue(e.ui().openPerson!!.custom.isEmpty())
    }

    @Test
    fun aChildStartsWithTheAddressOfAParent() = runTest {
        val e = ready()
        val parent = e.addPerson(PersonType.ME, "Camille")
        e.setField(parent, "address", "12 rue Imaginaire")
        e.setField(parent, "city", "Villeneuve")
        e.setField(parent, "phone", "0611223344")
        val child = e.addPerson(PersonType.CHILD, "Léa")
        val fields = e.ui().profile.person(child)!!.fields
        assertEquals("12 rue Imaginaire", fields["address"])
        assertEquals("Villeneuve", fields["city"])
        assertFalse(fields.containsKey("phone"))
    }

    @Test
    fun copyFromKeepsWhatIsAlreadyFilledAndCountsWhatWasCopied() = runTest {
        val e = ready()
        val a = e.addPerson(PersonType.ME, "Camille")
        val b = e.addPerson(PersonType.PARTNER, "Alex")
        e.setField(a, "address", "12 rue Imaginaire")
        e.setField(a, "city", "Villeneuve")
        e.setField(b, "city", "Autreville")
        assertEquals(1, e.copyFrom(b, a))
        val got = e.ui().profile.person(b)!!.fields
        assertEquals("12 rue Imaginaire", got["address"])
        assertEquals("Autreville", got["city"])
        assertEquals(0, e.copyFrom(b, a))
        assertEquals(1, e.copyFrom(b, a, setOf("city"), overwrite = true))
    }

    @Test
    fun deletingAPersonClosesTheEditorAndIsWritten() = runTest {
        val e = ready()
        val a = e.addPerson(PersonType.ME, "Camille")
        e.addPerson(PersonType.CHILD, "Léa")
        e.deletePerson(e.ui().openPersonId!!)
        assertNull(e.ui().openPersonId)
        assertEquals(listOf(a), (store.load() as ProfileLoad.Loaded).profile.people.map { it.id })
    }

    @Test
    fun deleteAllErasesTheFileAndItsCopy() = runTest {
        val e = ready()
        e.addPerson(PersonType.ME, "Camille")
        e.addPerson(PersonType.CHILD, "Léa")
        assertTrue(File(tmp.root, "profile/profile.enc.bak").exists())
        e.deleteAll()
        assertEquals(ProfileLoad.Empty, store.load())
        assertFalse(File(tmp.root, "profile/profile.enc.bak").exists())
        assertTrue(e.ui().profile.people.isEmpty())
    }

    @Test
    fun aPromptThatThrowsKeepsTheDetailsClosedInsteadOfCrashing() = runTest {
        setting.enabled = true
        val failing = object : ProfileAuthenticator {
            override fun available() = true
            override suspend fun authenticate(): AuthResult = throw IllegalStateException("not on the main thread")
        }
        val e = editor()
        e.open(failing)
        assertEquals(ProfilePhase.LOCK_UNAVAILABLE, e.ui().phase)
    }

    @Test
    fun withTheLockOnACancelledPromptShowsNothingOfTheProfile() = runTest {
        store.save(Profile(listOf(Person("p", PersonType.ME, "Camille", mapOf("city" to "Lyon")))))
        setting.enabled = true
        val e = editor()
        e.open(Auth(AuthResult.CANCELLED))
        assertEquals(ProfilePhase.LOCKED, e.ui().phase)
        assertTrue(e.ui().profile.people.isEmpty())
        e.open(Auth(AuthResult.OK))
        assertEquals(ProfilePhase.READY, e.ui().phase)
        assertEquals(1, e.ui().profile.people.size)
    }

    @Test
    fun withTheLockOnAndNoScreenLockTheDetailsStayClosed() = runTest {
        store.save(Profile(listOf(Person("p", PersonType.ME, "Camille"))))
        setting.enabled = true
        val e = editor()
        e.open(Auth(AuthResult.UNAVAILABLE))
        assertEquals(ProfilePhase.LOCK_UNAVAILABLE, e.ui().phase)
    }

    @Test
    fun leavingWritesEditsAndForgetsTheValues() = runTest {
        val e = ready()
        val id = e.addPerson(PersonType.ME, "Camille")
        e.setField(id, "city", "Lyon")
        e.close()
        assertEquals(ProfilePhase.LOCKED, e.ui().phase)
        assertTrue(e.ui().profile.people.isEmpty())
        assertEquals("Lyon", (store.load() as ProfileLoad.Loaded).profile.people.single().fields["city"])
    }

    @Test
    fun anUnreadableFileIsReportedAndNeverOverwritten() = runTest {
        File(tmp.root, "profile").mkdirs()
        File(tmp.root, "profile/profile.enc").writeText("garbage")
        val e = ready()
        assertEquals(ProfilePhase.UNREADABLE, e.ui().phase)
        assertEquals(ProfileLoad.Reason.DECRYPT_FAILED, e.ui().reason)
        e.addPerson(PersonType.ME, "x")
        assertEquals("garbage", File(tmp.root, "profile/profile.enc").readText())
    }

    @Test
    fun turningTheLockOnIsRefusedWithoutAScreenLock() = runTest {
        val e = ready()
        e.setLock(true, Auth(AuthResult.UNAVAILABLE))
        assertFalse(e.ui().lockEnabled)
        assertTrue(e.ui().lockUnavailable)
        e.setLock(true, Auth(AuthResult.OK))
        assertTrue(e.ui().lockEnabled)
        assertFalse(e.ui().lockUnavailable)
    }

    @Test
    fun missingListsTheStandardFieldsWithoutAValue() = runTest {
        val e = ready()
        val id = e.addPerson(PersonType.ME, "Camille")
        e.setField(id, "city", "Lyon")
        val missing = e.missing(e.ui().openPerson!!).map { it.key }
        assertFalse("city" in missing)
        assertTrue("phone" in missing)
    }

    @Test
    fun toStringNeverHoldsValues() = runTest {
        val e = ready()
        val id = e.addPerson(PersonType.ME, "Camille")
        e.setField(id, "city", "SecretVille")
        assertFalse(e.ui().toString().contains("SecretVille"))
        assertFalse(e.ui().toString().contains("Camille"))
    }

    @Test
    fun withNoScreenLockLeftTheLockCanBeTurnedOffAndTheDetailsOpen() = runTest {
        store.save(Profile(listOf(Person("p", PersonType.ME, "Camille"))))
        setting.enabled = true
        val e = editor()
        val gone = Auth(AuthResult.UNAVAILABLE)
        e.open(gone)
        assertEquals(ProfilePhase.LOCK_UNAVAILABLE, e.ui().phase)
        e.turnOffLockAndOpen(gone)
        assertFalse(setting.enabled)
        assertEquals(ProfilePhase.READY, e.ui().phase)
        assertEquals("Camille", e.ui().profile.people.single().displayName)
    }

    @Test
    fun withNoScreenLockLeftDeleteAllIsPossible() = runTest {
        store.save(Profile(listOf(Person("p", PersonType.ME, "Camille"))))
        setting.enabled = true
        val e = editor()
        e.open(Auth(AuthResult.UNAVAILABLE))
        e.deleteAll()
        assertEquals(ProfileLoad.Empty, store.load())
        assertEquals(ProfilePhase.LOCK_UNAVAILABLE, e.ui().phase)
    }

    @Test
    fun anUnreadableFileOffersTheSafetyCopyAndRestoringOpensIt() = runTest {
        store.save(Profile(listOf(Person("p", PersonType.ME, "Camille"))))
        store.save(Profile(listOf(Person("p", PersonType.ME, "Camille"), Person("q", PersonType.CHILD, "Léa"))))
        File(tmp.root, "profile/profile.enc").writeText("garbage")
        val e = ready()
        assertEquals(ProfilePhase.UNREADABLE, e.ui().phase)
        assertTrue(e.ui().backupAvailable)
        e.restoreBackup()
        assertEquals(ProfilePhase.READY, e.ui().phase)
        assertEquals(listOf("Camille"), e.ui().profile.people.map { it.displayName })
    }

    @Test
    fun noSafetyCopyMeansNothingToRestore() = runTest {
        File(tmp.root, "profile").mkdirs()
        File(tmp.root, "profile/profile.enc").writeText("garbage")
        val e = ready()
        assertFalse(e.ui().backupAvailable)
        e.restoreBackup()
        assertEquals(ProfilePhase.UNREADABLE, e.ui().phase)
    }
}
