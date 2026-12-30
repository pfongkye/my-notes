package dev.pfongkye.ideas.expenses

import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.expenses.bank.BankLabel

/**
 * Finds the expenses of the same merchant, so a category chosen once can be offered to the others. The label of an
 * expense is its category, there is no other tag. Pure JVM and offline: a title is cleaned like a bank label (payment
 * words, dates, card numbers go) and normalised like a product name, then compared.
 *
 * The match is conservative on purpose, since a wrong match only costs a prompt the user can refuse, but a loose one
 * would make the prompt noisy: the keys must be equal, or share at least [MIN_SHARED] words and at least [MIN_OVERLAP]
 * of the words of the longer one ("carrefour market" and "carrefour market lyon"; not "carrefour city").
 */
object SimilarExpenses {
    private const val MIN_SHARED = 2
    private const val MIN_OVERLAP = 0.66

    /** The key a merchant is remembered under. Empty when the title has nothing to compare. */
    fun merchantKey(title: String): String = keys.getOrPut(title) { BankLabel.key(title) }

    /** Keys computed so far by title, so scanning the whole expense table does not normalise every title again each time. */
    private val keys: MutableMap<String, String> = java.util.Collections.synchronizedMap(
        object : LinkedHashMap<String, String>(256, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>) = size > MAX_CACHED_KEYS
        },
    )
    private const val MAX_CACHED_KEYS = 20_000

    /** True when the two keys can be the same merchant. An empty key matches nothing. */
    fun similarKeys(a: String, b: String): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        if (a == b) return true
        val ta = a.split(' ').filter { it.isNotEmpty() }.toSet()
        val tb = b.split(' ').filter { it.isNotEmpty() }.toSet()
        val shared = ta.intersect(tb).size
        return shared >= MIN_SHARED && shared.toDouble() / maxOf(ta.size, tb.size) >= MIN_OVERLAP
    }

    /** The expenses of [all], other than [expense] itself, whose merchant looks like the one of [expense]. */
    fun findSimilar(expense: ExpenseEntity, all: List<ExpenseEntity>): List<ExpenseEntity> = findSimilar(expense.title, expense.id, all)

    /** Same as above for a [title] that is not saved yet ([excludeId] 0 excludes nothing). */
    fun findSimilar(title: String, excludeId: Long, all: List<ExpenseEntity>): List<ExpenseEntity> {
        val key = merchantKey(title)
        if (key.isEmpty()) return emptyList()
        return all.filter { it.id != excludeId && similarKeys(key, merchantKey(it.title)) }
            .sortedWith(compareByDescending<ExpenseEntity> { it.dateDay }.thenByDescending { it.id })
    }

    /** What to ask the user once [newCategoryId] was chosen for an expense whose [similar] ones are known. */
    sealed interface Analysis {
        /** Nothing to ask: no similar expense, or all of them already have the category. */
        data object NoSimilar : Analysis

        /** Similar expenses without a real category ([uncategorised]): offer the category to them. */
        data class Offer(val uncategorised: List<ExpenseEntity>) : Analysis

        /**
         * Similar expenses already have other categories. [counts] is how many have each (the chosen one included when
         * some already have it), [uncategorised] are those without a real category. Nothing may change before the user picks.
         */
        data class Conflict(val counts: Map<Long, Int>, val uncategorised: List<ExpenseEntity>) : Analysis
    }

    /**
     * "Uncategorised" is no category, or the default [defaultCategoryId] (the builtin "Other"), which is what a
     * category-less expense is shown as. An expense already in [newCategoryId] needs nothing.
     */
    fun analyse(newCategoryId: Long, defaultCategoryId: Long?, similar: List<ExpenseEntity>): Analysis {
        val (blank, categorised) = similar.partition { it.categoryId == null || it.categoryId == defaultCategoryId }
        val others = categorised.filter { it.categoryId != newCategoryId }
        return when {
            others.isNotEmpty() -> Analysis.Conflict(categorised.groupingBy { it.categoryId!! }.eachCount(), blank)
            blank.isNotEmpty() -> Analysis.Offer(blank)
            else -> Analysis.NoSimilar
        }
    }

    /**
     * The category to give to a new expense of a merchant with no remembered choice: the one every similar expense that
     * has a real category agrees on, or null when none has one or they differ.
     */
    fun agreedCategory(defaultCategoryId: Long?, similar: List<ExpenseEntity>): Long? =
        similar.mapNotNull { it.categoryId }.filter { it != defaultCategoryId }.distinct().singleOrNull()
}
