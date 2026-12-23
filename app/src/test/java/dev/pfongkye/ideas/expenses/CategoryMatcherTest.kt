package dev.pfongkye.ideas.expenses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CategoryMatcherTest {
    private val pets = ParserCategory(1, null, "Pets")

    @Test
    fun matchesALongEnoughLabelAsWholeWords() {
        assertEquals(pets, CategoryMatcher.byLabel("croquettes for pets 12", listOf(pets)))
    }

    @Test
    fun ignoresNumericAndSingleLetterLabels() {
        val list = listOf(ParserCategory(2, null, "5"), ParserCategory(3, null, "a"), ParserCategory(4, null, "2024"))
        assertNull(CategoryMatcher.byLabel("lunch a 5 eur 2024", list))
    }

    @Test
    fun aStoredCategoryIdThatIsNoLongerActiveIsDropped() {
        assertEquals(1L, CategoryMatcher.activeId(1, listOf(pets)))
        assertNull(CategoryMatcher.activeId(9, listOf(pets)))
        assertNull(CategoryMatcher.activeId(null, listOf(pets)))
    }
}
