package dev.pfongkye.ideas.profile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProfileStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val crypto = FakeProfileCrypto()
    private fun store() = ProfileStore(File(tmp.root, "profile"), crypto)

    private val sample = Profile(
        listOf(
            Person(
                "p1", PersonType.ME, "Camille Durand",
                mapOf("last_name" to "Durand", "birth_date" to "1985-05-17", "phone" to "06 12 34 56 78"),
                listOf(CustomField("Numéro adhérent", "A-123")),
            ),
            Person("p2", PersonType.CHILD, "Léa", mapOf("first_name" to "Léa")),
        ),
    )

    @Test
    fun emptyWhenNothingSaved() {
        assertEquals(ProfileLoad.Empty, store().load())
    }

    @Test
    fun roundTrip() {
        val s = store()
        s.save(sample)
        assertEquals(ProfileLoad.Loaded(sample), s.load())
    }

    @Test
    fun fileOnDiskIsNotPlainText() {
        store().save(sample)
        val bytes = File(tmp.root, "profile/profile.enc").readBytes()
        assertFalse(String(bytes).contains("Durand"))
    }

    @Test
    fun secondSaveKeepsPreviousAsBackup() {
        val s = store()
        s.save(sample)
        val changed = sample.remove("p2")
        s.save(changed)
        assertEquals(ProfileLoad.Loaded(changed), s.load())
        assertEquals(ProfileLoad.Loaded(sample), s.loadBackup())
    }

    @Test
    fun corruptionIsReportedAndFileIsKept() {
        val s = store()
        s.save(sample)
        val f = File(tmp.root, "profile/profile.enc")
        f.writeBytes(byteArrayOf(1, 2, 3))
        assertEquals(ProfileLoad.Unreadable(ProfileLoad.Reason.DECRYPT_FAILED), s.load())
        assertEquals(listOf<Byte>(1, 2, 3), f.readBytes().toList())
    }

    @Test
    fun malformedJsonIsReported() {
        val f = File(tmp.root, "profile/profile.enc").apply { parentFile!!.mkdirs() }
        f.writeBytes(crypto.encrypt("not json".toByteArray()))
        assertEquals(ProfileLoad.Unreadable(ProfileLoad.Reason.MALFORMED), store().load())
    }

    @Test
    fun corruptedFileCanBeRecoveredFromBackup() {
        val s = store()
        s.save(sample)
        s.save(sample.remove("p2"))
        File(tmp.root, "profile/profile.enc").writeBytes(byteArrayOf(9))
        assertTrue(s.load() is ProfileLoad.Unreadable)
        assertEquals(ProfileLoad.Loaded(sample), s.loadBackup())
    }

    @Test
    fun olderVersionWithMissingFieldsIsRead() {
        val f = File(tmp.root, "profile/profile.enc").apply { parentFile!!.mkdirs() }
        f.writeBytes(crypto.encrypt("""{"version":0,"profile":{"people":[{"id":"x"}]}}""".toByteArray()))
        val loaded = store().load() as ProfileLoad.Loaded
        assertEquals(Person("x"), loaded.profile.people.single())
    }

    @Test
    fun unknownFieldsAreIgnored() {
        val f = File(tmp.root, "profile/profile.enc").apply { parentFile!!.mkdirs() }
        f.writeBytes(crypto.encrypt("""{"version":1,"future":true,"profile":{"people":[{"id":"x","extra":1}]}}""".toByteArray()))
        assertTrue(store().load() is ProfileLoad.Loaded)
    }

    @Test
    fun newerVersionIsReportedNotErased() {
        val f = File(tmp.root, "profile/profile.enc").apply { parentFile!!.mkdirs() }
        f.writeBytes(crypto.encrypt("""{"version":99,"profile":{}}""".toByteArray()))
        assertEquals(ProfileLoad.Unreadable(ProfileLoad.Reason.NEWER_VERSION), store().load())
        assertTrue(f.exists())
    }

    @Test
    fun deleteAllRemovesFiles() {
        val s = store()
        s.save(sample)
        s.save(sample)
        s.deleteAll()
        assertEquals(ProfileLoad.Empty, s.load())
        assertFalse(File(tmp.root, "profile/profile.enc.bak").exists())
    }

    @Test
    fun toStringHidesValues() {
        assertFalse(sample.toString().contains("Durand"))
        assertFalse(sample.people[0].toString().contains("Durand"))
    }

    @Test
    fun catalogueAssetParses() {
        val text = File("src/main/assets/${StandardFields.ASSET}").readText()
        val fields = StandardFields.parse(text)
        assertEquals(FieldKind.DATE, fields["birth_date"]?.kind)
        assertTrue(FieldSection.entries.all { fields.inSection(it).isNotEmpty() })
        assertEquals(fields.fields.size, fields.fields.map { it.key }.toSet().size)
    }

    @Test
    fun anUnreadableCurrentFileNeverReplacesTheGoodSafetyCopy() {
        val s = store()
        s.save(sample)
        s.save(sample.copy(people = sample.people.take(1)))
        File(tmp.root, "profile/profile.enc").writeText("garbage")
        s.save(sample.copy(people = emptyList()))
        assertEquals(ProfileLoad.Loaded(sample), s.loadBackup())
    }

    @Test
    fun restoreBackupPutsTheCopyInPlaceAndKeepsTheUnreadableFile() {
        val s = store()
        s.save(sample)
        s.save(sample.copy(people = sample.people.take(1)))
        File(tmp.root, "profile/profile.enc").writeText("garbage")
        assertTrue(s.hasReadableBackup())
        assertTrue(s.restoreBackup())
        assertEquals(ProfileLoad.Loaded(sample), s.load())
        assertEquals("garbage", File(tmp.root, "profile/profile.enc.unreadable").readText())
        s.deleteAll()
        assertFalse(File(tmp.root, "profile/profile.enc.unreadable").exists())
    }
}
