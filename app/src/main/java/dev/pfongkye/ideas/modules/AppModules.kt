package dev.pfongkye.ideas.modules

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import dev.pfongkye.ideas.R

/**
 * A part of the app with its own top-level screen. Modules are compiled into the app. Optional ones are
 * switched on in Settings > Modules and then get a tab in the bottom bar. To add a module, add an entry here,
 * its strings and icon, and a screen in the module host (`ui/ModuleHost.kt`).
 */
enum class AppModule(
    /** Stable key stored in SharedPreferences and in saved state. Never rename a shipped id. */
    val id: String,
    @StringRes val tabLabel: Int,
    @StringRes val title: Int,
    @StringRes val description: Int,
    @DrawableRes val icon: Int,
    /** The module the app opens on. It is always enabled and cannot be switched off. */
    val primary: Boolean,
    /** True while the module has no features yet, so Settings says so. */
    val comingSoon: Boolean,
) {
    NOTES(
        id = "notes",
        tabLabel = R.string.module_notes_tab,
        title = R.string.module_notes_title,
        description = R.string.module_notes_description,
        icon = R.drawable.ic_tab_notes,
        primary = true,
        comingSoon = false,
    ),
    PDF_FORMS(
        id = "pdf_forms",
        tabLabel = R.string.module_pdf_tab,
        title = R.string.module_pdf_title,
        description = R.string.module_pdf_description,
        icon = R.drawable.ic_tab_pdf,
        primary = false,
        comingSoon = false,
    ),
    EXPENSES(
        id = "expenses",
        tabLabel = R.string.module_expenses_tab,
        title = R.string.module_expenses_title,
        description = R.string.module_expenses_description,
        icon = R.drawable.ic_tab_expenses,
        primary = false,
        comingSoon = false,
    ),
    LEARN(
        id = "learn",
        tabLabel = R.string.learn_tab,
        title = R.string.learn_module_title,
        description = R.string.learn_module_description,
        icon = R.drawable.ic_tab_learn,
        primary = false,
        comingSoon = false,
    );

    companion object {
        /** The modules the user can switch on or off. */
        val optional: List<AppModule> get() = entries.filter { !it.primary }

        val default: AppModule get() = entries.first { it.primary }

        fun fromId(id: String?): AppModule? = entries.firstOrNull { it.id == id }
    }
}

/** Pure rules for which tabs exist and which one is selected. Kept free of Android so they run on the JVM. */
object ModuleTabs {
    /**
     * The tabs of the bottom bar: the primary module first, then the enabled optional ones in registry order.
     * Empty when no optional module is enabled, which means there is no bar at all.
     */
    fun visible(enabledIds: Set<String>): List<AppModule> {
        val extras = AppModule.optional.filter { it.id in enabledIds }
        return if (extras.isEmpty()) emptyList() else listOf(AppModule.default) + extras
    }

    /** The selected module, or the primary one when the saved choice is unknown or its tab is gone. */
    fun resolveSelected(savedId: String?, visible: List<AppModule>): AppModule {
        val saved = AppModule.fromId(savedId)
        return if (saved != null && saved in visible) saved else AppModule.default
    }

    /**
     * The bar shows when there are tabs and the current screen is the top level of its module.
     * [notesAtTopLevel] says whether Notes shows its library rather than a deeper screen, and
     * [pdfAtHome] whether the PDF module shows its list rather than a document being filled in. Expenses always
     * shows the bar: its screens are sheets and a sub screen drawn over its home. [learnAtTopLevel] says whether Learn
     * shows its profile picker or home rather than the profile editor.
     */
    fun showBar(
        visible: List<AppModule>,
        selected: AppModule,
        notesAtTopLevel: Boolean,
        pdfAtHome: Boolean = true,
        learnAtTopLevel: Boolean = true,
    ): Boolean =
        visible.isNotEmpty() && when (selected) {
            AppModule.NOTES -> notesAtTopLevel
            AppModule.PDF_FORMS -> pdfAtHome
            AppModule.EXPENSES -> true
            AppModule.LEARN -> learnAtTopLevel
        }

    /** Where back goes from a top-level screen: Notes from any other module, otherwise out of the app (null). */
    fun backTarget(selected: AppModule): AppModule? = if (selected == AppModule.default) null else AppModule.default
}
