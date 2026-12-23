package dev.pfongkye.ideas.pdf.voice

import dev.pfongkye.ideas.ai.RawFill
import dev.pfongkye.ideas.pdf.voice.FillValidator.Reason
import dev.pfongkye.ideas.pdf.voice.FillValidator.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FillValidatorTest {
    private fun text(id: String, label: String) = FillTarget(id, 0, TargetKind.TEXT, label)

    private fun group(id: String, label: String, vararg options: String) =
        FillTarget(id, 0, TargetKind.CHECK_GROUP, label, options.map { TargetOption(it) })

    private val targets = listOf(
        text("p1t1", "NOM"),
        text("p1t2", "PRÉNOM"),
        text("p1t3", "DATE DE NAISSANCE"),
        group("p1t4", "GARÇON / FILLE", "GARÇON", "FILLE"),
        group("p1t5", "RÉGIME SÉCURITÉ SOCIALE", "GÉNÉRAL", "MARITIME", "MSA", "AUTRES"),
        text("p1t6", "Tél.domicile"),
        text("p1t7", "Courriel"),
        text("p1t8", "ADRESSE"),
    )

    private val transcript = "Alors le nom c'est Dupont, le prénom Marie-Claire, née le trois mars deux mille quinze, " +
        "c'est une fille, régime général. Téléphone 06 12 34 56 78. Courriel marie point dupont arobase exemple point fr"

    private fun validate(vararg raw: RawFill, said: String = transcript) = FillValidator.validate(said, targets, raw.toList(), "fr")

    private fun fill(id: String, value: String, quote: String = "") = RawFill(id, value, quote)

    @Test
    fun valueSaidWordForWordIsOkIgnoringCaseAccentsAndPunctuation() {
        val r = validate(fill("p1t1", "DUPONT", "Dupont"), fill("p1t2", "Marie Claire", "Marie-Claire"))
        assertEquals(listOf("DUPONT", "Marie Claire"), r.fills.map { it.value })
        assertEquals(listOf(Status.OK, Status.OK), r.fills.map { it.status })
        assertEquals("Dupont", r.fills[0].quote)
        assertEquals(emptyList<FillValidator.Rejection>(), r.rejected)
    }

    @Test
    fun spokenDateWrittenAsDigitsIsANormalisation() {
        val r = validate(fill("p1t3", "03/03/2015", "trois mars deux mille quinze"))
        assertEquals(Status.OK, r.fills.single().status)
        assertEquals("03/03/2015", r.fills.single().value)
    }

    @Test
    fun aWrongDateIsNotAcceptedAsANormalisation() {
        // The quote is there, but the digits are not what was said: a changed date is not plausible, it is wrong.
        val r = validate(fill("p1t3", "04/03/2015", "trois mars deux mille quinze"))
        assertEquals(emptyList<FillValidator.Fill>(), r.fills)
        assertEquals(Reason.NOT_IN_TRANSCRIPT, r.rejected.single().reason)
    }

    @Test
    fun phoneDigitsInGroupsMatchDigitsSaid() {
        assertEquals(Status.OK, validate(fill("p1t6", "06 12 34 56 78")).fills.single().status)
        // Written without spaces or with dots, still the same digits.
        assertEquals(Status.OK, validate(fill("p1t6", "0612345678")).fills.single().status)
        assertEquals(Status.OK, validate(fill("p1t6", "06.12.34.56.78")).fills.single().status)
        assertEquals(emptyList<FillValidator.Fill>(), validate(fill("p1t6", "06 12 34 56 79")).fills)
    }

    @Test
    fun spokenDigitsBecomePhoneGroups() {
        val said = "mon numéro c'est zéro six un deux trois quatre cinq six sept huit"
        val r = validate(fill("p1t6", "06 12 34 56 78"), said = said)
        assertEquals(Status.OK, r.fills.single().status)
    }

    @Test
    fun spokenEmailAddressBecomesAnAddress() {
        val r = validate(fill("p1t7", "marie.dupont@exemple.fr", "marie point dupont arobase exemple point fr"))
        assertEquals(Status.OK, r.fills.single().status)
        val wrong = validate(fill("p1t7", "marie.dupont@autre.fr"))
        assertEquals(emptyList<FillValidator.Fill>(), wrong.fills)
    }

    @Test
    fun unknownIdsAreRejected() {
        val r = validate(fill("p9t9", "Dupont", "Dupont"), fill("", "Dupont"), fill("p1t1", "Dupont"))
        assertEquals(listOf("p1t1"), r.fills.map { it.target.id })
        assertEquals(listOf(Reason.UNKNOWN_ID, Reason.UNKNOWN_ID), r.rejected.map { it.reason })
    }

    @Test
    fun anIdGivenTwiceWithDifferentValuesIsRejectedBothTimes() {
        val r = validate(fill("p1t1", "Dupont"), fill("p1t1", "Marie"), fill("p1t2", "Marie-Claire"))
        assertEquals(listOf("p1t2"), r.fills.map { it.target.id })
        assertEquals(Reason.DUPLICATE_ID, r.rejected.single().reason)
        assertEquals("p1t1", r.rejected.single().targetId)
    }

    @Test
    fun anIdGivenTwiceWithTheSameValueCountsOnce() {
        val r = validate(fill("p1t1", "Dupont"), fill("p1t1", "DUPONT"))
        assertEquals(1, r.fills.size)
        assertEquals(emptyList<FillValidator.Rejection>(), r.rejected)
    }

    @Test
    fun inventedValuesAreDroppedEvenWithAQuote() {
        val r = validate(fill("p1t1", "Martin", "Martin"), fill("p1t8", "12 rue des Lilas", "12 rue des Lilas"), fill("p1t2", "Jean"))
        assertEquals(emptyList<FillValidator.Fill>(), r.fills)
        assertEquals(List(3) { Reason.NOT_IN_TRANSCRIPT }, r.rejected.map { it.reason })
    }

    @Test
    fun aQuoteThatIsNotInTheTranscriptIsDroppedFromAnOkFill() {
        val r = validate(fill("p1t1", "Dupont", "Monsieur Dupont a dit"))
        assertEquals(Status.OK, r.fills.single().status)
        assertEquals("", r.fills.single().quote)
    }

    @Test
    fun sameWordsInAnotherOrderNeedACheck() {
        val r = validate(fill("p1t2", "Claire Marie"))
        assertEquals(Status.NEEDS_CHECK, r.fills.single().status)
    }

    @Test
    fun plausibleButUnverifiableValueNeedsACheck() {
        val said = "l'adresse c'est soixante quinze zéro zéro huit Paris"
        val r = validate(fill("p1t8", "75008 Paris", "soixante quinze zéro zéro huit Paris"), said = said)
        assertEquals(Status.NEEDS_CHECK, r.fills.single().status)
        // A quote in the transcript does not save a value that has nothing to do with it.
        val unrelated = validate(fill("p1t8", "Lyon", "soixante quinze zéro zéro huit Paris"), said = said)
        assertEquals(emptyList<FillValidator.Fill>(), unrelated.fills)
    }

    @Test
    fun emptyOrBlankValuesAreDropped() {
        val r = validate(fill("p1t1", "  "), fill("p1t2", "-"))
        assertEquals(listOf(Reason.EMPTY_VALUE, Reason.EMPTY_VALUE), r.rejected.map { it.reason })
    }

    @Test
    fun checkGroupsMapToTheRightOption() {
        val r = validate(fill("p1t4", "fille", "une fille"), fill("p1t5", "GÉNÉRAL", "régime général"))
        assertEquals(listOf("FILLE", "GÉNÉRAL"), r.fills.map { it.value })
        assertEquals(listOf(1, 0), r.fills.map { it.option })
        assertEquals(listOf(Status.OK, Status.OK), r.fills.map { it.status })
    }

    @Test
    fun anOptionThatIsNotOneOfTheTargetIsRejected() {
        val r = validate(fill("p1t4", "NON BINAIRE", "fille"))
        assertEquals(Reason.NOT_AN_OPTION, r.rejected.single().reason)
    }

    @Test
    fun anOptionNotSaidIsDroppedUnlessTheQuoteIsThere() {
        val said = "c'est un petit gars"
        assertEquals(emptyList<FillValidator.Fill>(), validate(fill("p1t4", "GARÇON"), said = said).fills)
        val checked = validate(fill("p1t5", "MARITIME", "marin"), said = "il est marin")
        assertEquals(Status.NEEDS_CHECK, checked.fills.single().status)
        assertEquals(1, checked.fills.single().option)
    }

    @Test
    fun aQuoteUnrelatedToTheOptionDoesNotKeepAChoice() {
        val r = validate(fill("p1t4", "GARÇON", "un petit gars"), said = "c'est un petit gars")
        assertEquals(emptyList<FillValidator.Fill>(), r.fills)
        assertEquals(Reason.NOT_IN_TRANSCRIPT, r.rejected.single().reason)
    }

    @Test
    fun anOptionIsRecognisedWithAnotherEnding() {
        val r = validate(fill("p1t5", "GÉNÉRAL", "générale"), said = "elle est au régime générale")
        assertEquals(Status.OK, r.fills.single().status)
    }

    @Test
    fun resultKeepsTheOrderOfTheTargets() {
        val r = validate(fill("p1t2", "Marie-Claire"), fill("p1t1", "Dupont"))
        assertEquals(listOf("p1t1", "p1t2"), r.fills.map { it.target.id })
    }

    @Test
    fun aRejectionNeverCarriesTheValue() {
        val r = validate(fill("p1t1", "InventedName"))
        assertNull(r.rejected.single().toString().takeIf { it.contains("InventedName") })
    }
}
