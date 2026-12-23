package dev.pfongkye.ideas.profile

import dev.pfongkye.ideas.pdf.PageRect
import dev.pfongkye.ideas.pdf.voice.FillTarget
import dev.pfongkye.ideas.pdf.voice.SectionHeading
import dev.pfongkye.ideas.pdf.voice.TargetKind
import dev.pfongkye.ideas.pdf.voice.TargetOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The deterministic matcher: labels of a form to the saved details. Invented people only. */
class ProfileMatcherTest {
    private val catalogue = StandardFields.parse(File("src/main/assets/${StandardFields.ASSET}").readText())
    private val matcher = ProfileMatcher(catalogue)

    private val alice = Person(
        "alice", PersonType.ME, "Alice",
        mapOf(
            "last_name" to "Lambert", "first_name" to "Alice", "phone" to "0612345678", "home_phone" to "0556000001",
            "email" to "alice@example.test", "address" to "3 rue des Tests", "employer" to "Atelier Test",
            "employer_address" to "9 quai du Travail", "social_security" to "285057800608436", "social_security_regime" to "Général",
            "work_phone" to "0556000009", "caf_number" to "1234567",
        ),
    )
    private val bruno = Person(
        "bruno", PersonType.PARTNER, "Bruno",
        mapOf("last_name" to "Lambert", "first_name" to "Bruno", "phone" to "0698765432", "home_phone" to "0556000002", "email" to "bruno@example.test"),
    )
    private val paul = Person(
        "paul", PersonType.CHILD, "Paul",
        mapOf(
            "last_name" to "Lambert", "first_name" to "Paul", "birth_date" to "2015-03-03", "gender" to "Garçon", "address" to "12 rue des Tests",
            "school" to "École Test", "allergies" to "Arachides",
        ),
    )
    private val profile = Profile(listOf(alice, bruno, paul))
    private val choice = ProfileChoice.default(profile)

    private var n = 0

    private fun text(label: String, left: Float = 40f, top: Float = 120f, current: String = "") = FillTarget(
        "t${++n}", 0, TargetKind.TEXT, label, current = current,
        rect = PageRect(left + 80f, top, left + 200f, top + 12f), labelRect = PageRect(left, top, left + 78f, top + 12f),
    )

    private fun group(label: String, vararg options: String, top: Float = 200f) = FillTarget(
        "g${++n}", 0, TargetKind.CHECK_GROUP, label,
        options = options.mapIndexed { i, o -> TargetOption(o, PageRect(40f + i * 80f, top, 50f + i * 80f, top + 10f)) },
        labelRect = PageRect(40f, top, 400f, top + 10f),
    )

    private fun one(label: String, p: Profile = profile, c: ProfileChoice = choice): ProfileProposal? =
        matcher.match(listOf(text(label)), emptyList(), p, c).proposals.firstOrNull()

    private fun key(label: String) = one(label)?.fieldKey

    // ---- labels ----

    @Test
    fun frenchAndEnglishLabelsFindTheirField() {
        val expected = mapOf(
            "NOM :" to "last_name", "Nom de famille ......" to "last_name", "Last name:" to "last_name", "Surname :" to "last_name",
            "PRÉNOM :" to "first_name", "Prénom(s) :" to "first_name", "First name:" to "first_name", "Given name" to "first_name",
            "DATE DE NAISSANCE :" to "birth_date", "Date de naissance ....." to "birth_date", "Né(e) le :" to "birth_date", "Date of birth:" to "birth_date",
            "ADRESSE :" to "address", "Adresse postale :" to "address", "Address:" to "address",
            "Code postal :" to "postal_code", "Postal code:" to "postal_code", "VILLE :" to "city", "City:" to "city",
            "Courriel :" to "email", "E-mail :" to "email", "Email address:" to "email", "Adresse électronique :" to "email", "Adresse mail" to "email",
            "ÉCOLE :" to "school", "Établissement scolaire :" to "school", "School:" to "school", "CLASSE :" to "class", "Enseignant :" to "teacher",
            "Tél.Portable :" to "phone", "Téléphone portable :" to "phone", "Mobile:" to "phone", "Tél. mobile" to "phone", "Tél :" to "phone",
            "Tél.domicile :" to "home_phone", "Téléphone fixe :" to "home_phone", "Home phone:" to "home_phone",
            "Tél. travail :" to "work_phone", "Work phone:" to "work_phone",
            "N° sécurité sociale :" to "social_security", "Numéro de sécurité sociale ..." to "social_security", "No de sécu" to "social_security",
            "N° d'allocataire CAF :" to "caf_number", "Employeur :" to "employer", "Adresse employeur :" to "employer_address",
            "Profession :" to "profession", "Allergies :" to "allergies", "Médecin traitant :" to "doctor", "Nationalité :" to "nationality",
        )
        val all = Person("all", PersonType.ME, "All", catalogue.fields.associate { it.key to "x" })
        val p = Profile(listOf(all))
        val c = ProfileChoice(null, listOf("all"))
        val wrong = expected.filter { (label, k) -> one(label, p, c)?.fieldKey != k }
        assertTrue("wrong or missing: $wrong", wrong.isEmpty())
    }

    @Test
    fun normalisationFoldsCaseAccentsPunctuationAndNumero() {
        assertEquals("numero securite sociale", ProfileMatcher.normalize("N° SÉCURITÉ  SOCIALE ....:"))
        assertEquals("numero securite sociale", ProfileMatcher.normalize("Nº sécurité-sociale"))
        assertEquals("nee le", ProfileMatcher.normalize("Né(e) le :"))
        assertEquals("tel domicile", ProfileMatcher.normalize("Tél.domicile :"))
        assertEquals("d assure", ProfileMatcher.normalize("D'ASSURÉ"))
    }

    @Test
    fun unknownLabelsStayEmptyAndThresholdsAreExplicit() {
        assertNull(one("Observations :"))
        assertNull(one("Signature du responsable :"))
        assertTrue(ProfileMatcher.WEAK < ProfileMatcher.STRONG)
        assertEquals(ProfileMatcher.STRONG, 0.85, 0.0)
    }

    @Test
    fun aWeakMatchIsFlaggedAndStartsUnticked() {
        // "Code postal et ville" holds two fields: the postal code is proposed, to check.
        val p = Profile(listOf(Person("a", PersonType.ME, "Alice", mapOf("postal_code" to "33600", "city" to "Pessac"))))
        val proposal = one("Code postal et ville :", p, ProfileChoice(null, listOf("a")))!!
        assertTrue(proposal.weak)
        val item = proposal.toReviewItem()
        assertTrue(item.flagged)
        assertFalse(item.accepted)
        assertFalse(one("NOM :")!!.weak)
        assertTrue(one("NOM :")!!.toReviewItem().accepted)
    }

    @Test
    fun twoFieldsWithTheSameScoreLeaveTheLabelEmpty() {
        // "Nom et prénom" is as close to the last name as to the first name.
        assertNull(one("Nom et prénom :"))
    }

    // ---- false positives ----

    @Test
    fun employerAddressNeverTakesTheHomeAddress() {
        val noEmployerAddress = Profile(listOf(alice.copy(fields = alice.fields - "employer_address"), bruno, paul))
        assertNull(one("Adresse employeur :", noEmployerAddress))
        assertEquals("9 quai du Travail", one("Adresse employeur :")!!.value)
        assertEquals("3 rue des Tests", one("ADRESSE :")!!.value)
    }

    @Test
    fun homePhoneAndMobilePhoneAreNotMixedUp() {
        assertEquals("05 56 00 00 01", one("Tél.domicile :")!!.value)
        assertEquals("06 12 34 56 78", one("Tél.Portable :")!!.value)
        assertEquals("05 56 00 00 09", one("Tél. travail :")!!.value)
        // No home phone saved: the mobile number is not put there.
        val noHome = Profile(listOf(alice.copy(fields = alice.fields - "home_phone"), bruno, paul))
        assertNull(one("Tél. domicile :", noHome))
    }

    @Test
    fun aMoreSpecificLabelBeatsTheShortOne() {
        assertEquals("employer", key("Nom de l'employeur :"))
        val maiden = Profile(listOf(alice.copy(fields = alice.fields + ("maiden_name" to "Durand"))))
        assertEquals("Durand", one("Nom de naissance :", maiden)!!.value)
        assertEquals("last_name", key("Nom :"))
    }

    @Test
    fun aTargetThatAlreadyHasAValueIsLeftAlone() {
        val t = text("NOM :", current = "Existant")
        val m = matcher.match(listOf(t), emptyList(), profile, choice)
        assertTrue(m.proposals.isEmpty())
        assertEquals(listOf(t), m.unmatched)
    }

    @Test
    fun valuesAreFormatted() {
        val child = ProfileChoice("paul", emptyList())
        assertEquals("03/03/2015", matcher.match(listOf(text("DATE DE NAISSANCE :")), emptyList(), profile, child).proposals.single().value)
        assertEquals("2 85 05 78 006 084 36", one("N° sécurité sociale :")!!.value)
        assertEquals("Paul", matcher.match(listOf(text("PRÉNOM :")), emptyList(), profile, child).proposals.single().value)
    }

    // ---- the form of Pessac ----

    private val headings = listOf(SectionHeading(0, 100f, "1 - ENFANT"), SectionHeading(0, 400f, "RESPONSABLES"))

    private fun pessac(): List<FillTarget> = listOf(
        text("NOM :", top = 120f),
        text("PRÉNOM :", top = 140f),
        text("DATE DE NAISSANCE :", top = 160f),
        group("GARÇON / FILLE", "GARÇON", "FILLE", top = 180f),
        group("RÉGIME SÉCURITÉ SOCIALE", "GÉNÉRAL", "MARITIME", "MSA", "AUTRES", top = 200f),
        text("N° SÉCURITÉ SOCIALE DE LA PERSONNE QUI COUVRE L'ENFANT :", top = 220f),
        text("ADRESSE :", top = 240f),
        text("ÉCOLE :", top = 260f),
        text("Observations :", top = 280f),
        // Two columns: the first adult on the left, the second on the right.
        text("NOM :", left = 40f, top = 420f), text("NOM :", left = 320f, top = 420f),
        text("PRÉNOM :", left = 40f, top = 440f), text("PRÉNOM :", left = 320f, top = 440f),
        text("Tél.domicile :", left = 40f, top = 460f), text("Tél.domicile :", left = 320f, top = 460f),
        text("Tél.Portable :", left = 40f, top = 480f), text("Tél.Portable :", left = 320f, top = 480f),
        text("Courriel :", left = 40f, top = 500f), text("Courriel :", left = 320f, top = 500f),
        text("Adresse employeur :", left = 40f, top = 520f),
    )

    private fun values(m: ProfileMatch, form: List<FillTarget>) = m.proposals.associate { it.target.id to it }.let { by -> form.map { by[it.id]?.value } }

    @Test
    fun theChildSectionTakesTheChildAndTheResponsablesTakeTheAdultsLeftToRight() {
        val form = pessac()
        val m = matcher.match(form, headings, profile, choice)
        val v = values(m, form)
        assertEquals("Lambert", v[0])
        assertEquals("Paul", v[1])
        assertEquals("03/03/2015", v[2])
        assertEquals("GARÇON", v[3])
        // The child has no scheme of its own: the one of the first adult, to check.
        assertEquals("GÉNÉRAL", v[4])
        assertTrue(m.proposals.first { it.target.id == form[4].id }.weak)
        assertEquals("2 85 05 78 006 084 36", v[5])
        assertEquals("12 rue des Tests", v[6])
        assertEquals("École Test", v[7])
        assertNull(v[8])
        assertEquals(listOf("Lambert", "Lambert", "Alice", "Bruno"), listOf(v[9], v[10], v[11], v[12]))
        assertEquals(listOf("05 56 00 00 01", "05 56 00 00 02"), listOf(v[13], v[14]))
        assertEquals(listOf("06 12 34 56 78", "06 98 76 54 32"), listOf(v[15], v[16]))
        assertEquals(listOf("alice@example.test", "bruno@example.test"), listOf(v[17], v[18]))
        // Bruno has no employer address, and the home address of nobody goes there.
        assertEquals("9 quai du Travail", v[19])
        assertEquals(listOf(form[8].id), m.unmatched.map { it.id })
    }

    @Test
    fun theCoveringPersonFollowsTheChosenOrder() {
        val form = pessac()
        val swapped = matcher.match(form, headings, profile, choice.swapped())
        val v = values(swapped, form)
        // Bruno comes first now: he covers the child, but he has no number saved, so nothing is invented.
        assertNull(v[5])
        assertEquals(listOf("Bruno", "Alice"), listOf(v[11], v[12]))
        assertEquals(listOf("06 98 76 54 32", "06 12 34 56 78"), listOf(v[15], v[16]))
        val back = values(matcher.match(form, headings, profile, choice), form)
        assertEquals("2 85 05 78 006 084 36", back[5])
    }

    @Test
    fun theSourceNamesThePersonAndTheFieldNotTheValue() {
        val form = pessac()
        val m = matcher.match(form, headings, profile, choice)
        val birth = m.proposals.first { it.target.id == form[2].id }
        assertEquals("Paul", birth.source.person)
        assertEquals("Date de naissance", birth.source.field)
        val item = birth.toReviewItem()
        assertEquals("", item.quote)
        assertEquals(birth.source, item.source)
        assertFalse(birth.toString().contains("2015"))
    }

    @Test
    fun theSecondColumnHasNothingWithOnlyOneAdult() {
        val form = pessac()
        val onlyAlice = Profile(listOf(alice, paul))
        val m = matcher.match(form, headings, onlyAlice, ProfileChoice.default(onlyAlice))
        val v = values(m, form)
        assertEquals("Alice", v[11])
        assertNull(v[12])
        assertNull(v[18])
    }

    @Test
    fun twoColumnsWithoutAnyTitleStillGoLeftToRight() {
        val form = listOf(text("NOM :", left = 320f), text("NOM :", left = 40f))
        val v = values(matcher.match(form, emptyList(), profile, choice), form)
        assertEquals(listOf("Lambert", "Lambert"), v)
        val firsts = listOf(text("PRÉNOM :", left = 320f), text("PRÉNOM :", left = 40f))
        assertEquals(listOf("Bruno", "Alice"), values(matcher.match(firsts, emptyList(), profile, choice), firsts))
    }

    @Test
    fun labelsThatNameTheNumberedResponsableGoToThatAdult() {
        val form = listOf(text("Prénom du responsable 2 :"), text("Prénom du responsable 1 :"))
        assertEquals(listOf("Bruno", "Alice"), values(matcher.match(form, emptyList(), profile, choice), form))
        val child = listOf(text("Prénom de l'enfant :"))
        assertEquals(listOf("Paul"), values(matcher.match(child, emptyList(), profile, choice), child))
    }

    // ---- groups of boxes ----

    @Test
    fun sexGroupTicksTheOptionOfTheSavedValue() {
        val g = group("GARÇON / FILLE", "GARÇON", "FILLE")
        val girl = Profile(listOf(paul.copy(fields = paul.fields + ("gender" to "Fille"))))
        val p = matcher.match(listOf(g), emptyList(), girl, ProfileChoice("paul", emptyList())).proposals.single()
        assertEquals(1, p.option)
        assertEquals("FILLE", p.value)
        val letter = Profile(listOf(paul.copy(fields = paul.fields + ("gender" to "M"))))
        assertEquals(0, matcher.match(listOf(g), emptyList(), letter, ProfileChoice("paul", emptyList())).proposals.single().option)
        val none = Profile(listOf(paul.copy(fields = paul.fields - "gender")))
        assertTrue(matcher.match(listOf(g), emptyList(), none, ProfileChoice("paul", emptyList())).proposals.isEmpty())
    }

    @Test
    fun regimeGroupTicksTheSchemeAndOthersIsWeak() {
        val g = group("RÉGIME SÉCURITÉ SOCIALE", "GÉNÉRAL", "MARITIME", "MSA", "AUTRES")
        fun tick(value: String): ProfileProposal? {
            val p = Profile(listOf(alice.copy(fields = mapOf("social_security_regime" to value))))
            return matcher.match(listOf(g), emptyList(), p, ProfileChoice(null, listOf("alice"))).proposals.singleOrNull()
        }
        assertEquals(0, tick("Régime général")!!.option)
        assertEquals(1, tick("maritime")!!.option)
        assertEquals(2, tick("MSA")!!.option)
        val other = tick("Régime spécial")!!
        assertEquals(3, other.option)
        assertTrue(other.weak)
        assertNull(tick(""))
    }

    @Test
    fun yesNoFromAllergiesFilledOrEmpty() {
        val g = group("ALLERGIES", "OUI", "NON")
        val filled = matcher.match(listOf(g), emptyList(), profile, ProfileChoice("paul", emptyList())).proposals.single()
        assertEquals("OUI", filled.value)
        assertFalse(filled.weak)
        val none = Profile(listOf(paul.copy(fields = paul.fields - "allergies")))
        val empty = matcher.match(listOf(g), emptyList(), none, ProfileChoice("paul", emptyList())).proposals.single()
        assertEquals("NON", empty.value)
        // Nothing saved is not proof of "no": to check, unticked.
        assertTrue(empty.weak)
        assertFalse(empty.toReviewItem().accepted)
    }

    @Test
    fun aChoiceFieldTakesTheOptionWithTheSameText() {
        val choiceTarget = FillTarget("c1", 0, TargetKind.CHOICE, "Classe", options = listOf(TargetOption("CP"), TargetOption("CE1")), fieldIndex = 3)
        val p = Profile(listOf(paul.copy(fields = mapOf("class" to "ce1"))))
        val m = matcher.match(listOf(choiceTarget), emptyList(), p, ProfileChoice("paul", emptyList())).proposals.single()
        assertEquals(1, m.option)
        assertEquals("CE1", m.value)
    }

    @Test
    fun anEmptyProfileFillsNothing() {
        val form = pessac()
        val m = matcher.match(form, headings, Profile.EMPTY, ProfileChoice(null, emptyList()))
        assertTrue(m.proposals.isEmpty())
        assertEquals(form.size, m.unmatched.size)
    }

    @Test
    fun fatherAndMotherLabelsAreAssignedByOrderSoTheyAreFlagged() {
        val father = one("Nom du père :")!!
        assertEquals("alice", father.personId)
        assertTrue(father.weak)
        assertTrue(one("Nom de la mère :")!!.weak)
        assertFalse(one("NOM :")!!.weak)
    }
}
