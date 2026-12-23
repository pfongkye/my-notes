package dev.pfongkye.ideas.expenses

import android.content.res.Resources
import androidx.annotation.StringRes
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.data.ExpenseCategoryEntity

/** Translated names of the default categories. A custom or renamed category shows the name the user typed. */
@StringRes
fun categoryLabelRes(category: ExpenseCategoryEntity): Int? =
    if (!category.builtin) null else when (category.key ?: category.name) {
        "Food" -> R.string.expense_cat_food
        "Groceries" -> R.string.expense_cat_groceries
        "Water" -> R.string.expense_cat_water
        "Transport" -> R.string.expense_cat_transport
        "Housing" -> R.string.expense_cat_housing
        "Health" -> R.string.expense_cat_health
        "Leisure" -> R.string.expense_cat_leisure
        "Other" -> R.string.expense_cat_other
        else -> null
    }

fun categoryLabel(resources: Resources, category: ExpenseCategoryEntity): String =
    categoryLabelRes(category)?.let(resources::getString) ?: category.name
