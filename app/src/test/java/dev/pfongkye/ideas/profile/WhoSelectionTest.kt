package dev.pfongkye.ideas.profile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class WhoSelectionTest {
    private val people = listOf(
        PersonLine("a", "Camille", PersonType.ME),
        PersonLine("b", "Alex", PersonType.PARTNER),
        PersonLine("c", "Léa", PersonType.CHILD),
        PersonLine("d", "Noé", PersonType.CHILD),
    )

    @Test
    fun theOrderOfTheTapsIsTheOrderOfTheAdults() {
        val s = WhoSelection(people).toggle("c").toggle("b").toggle("a")
        assertEquals(ProfileChoice("c", listOf("b", "a")), s.choice())
        assertEquals(2, s.place("b"))
    }

    @Test
    fun tappingAgainRemovesAPerson() {
        val s = WhoSelection(people).toggle("a").toggle("b").toggle("a")
        assertEquals(listOf("b"), s.order)
        assertNull(s.place("a"))
    }

    @Test
    fun aSecondChildReplacesTheFirst() {
        val s = WhoSelection(people).toggle("c").toggle("a").toggle("d")
        assertEquals(listOf("a", "d"), s.order)
        assertEquals("d", s.choice().childId)
    }

    @Test
    fun nothingChosenCannotBeConfirmed() {
        assertFalse(WhoSelection(people).canConfirm)
    }

    @Test
    fun defaultIsTheChildThenMeThenThePartner() {
        val profile = Profile(listOf(Person("b", PersonType.PARTNER, "Alex"), Person("c", PersonType.CHILD, "Léa"), Person("a", PersonType.ME, "")))
        val s = WhoSelection.default(profile) { "Moi" }
        assertEquals(listOf("c", "a", "b"), s.order)
        assertEquals("Moi", s.people.first { it.id == "a" }.name)
    }

    @Test
    fun unknownIdsAreIgnored() {
        assertEquals(emptyList<String>(), WhoSelection(people).toggle("zz").order)
    }
}
