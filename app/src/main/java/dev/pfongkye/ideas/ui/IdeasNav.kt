package dev.pfongkye.ideas.ui

import androidx.compose.runtime.saveable.Saver

/** The screens of the app. A small sealed type is enough, so no navigation library is used. */
sealed interface Route {
    data object Library : Route

    data object Settings : Route

    /** Keys, provider and model of each cloud step, and the OpenRouter model browser. Reached from Settings. */
    data object Providers : Route

    /** Download, benchmark and remove on-device AI models. */
    data object Models : Route

    /** Switches for the optional modules. Reached from Settings. */
    data object Modules : Route

    /** Settings of the Learn module (providers, privacy, defaults). Reached from Settings > Modules. Back returns to [Modules]. */
    data object LearnSettings : Route

    /** Backup to a chosen folder and restore. Reached from Settings. */
    data object Backup : Route

    /** Bank sync, the same screen as in Expenses. Reached from Settings. */
    data object BankSync : Route

    /** Household sync: key, QR pairing and "Sync now". Reached from Settings. */
    data object Household : Route

    /** The received expenses that look like local ones. Back returns to [Household]. */
    data object HouseholdDuplicates : Route

    /** Mixed capture composer: images or PDFs plus an optional voice note. */
    data object Composer : Route

    /** Ask my ideas: one question, one answer from a few cards. */
    data object Ask : Route

    /** A card opened from the sources of an answer. Back returns to [Ask]. */
    data class CardDetail(val cardId: String, val fromAsk: Boolean = false) : Route

    /** The drawing canvas. [target] says where the finished drawing goes. */
    data class Draw(val target: DrawTarget) : Route
}

/** What a drawing is for: a new capture, an attachment of the composer, or an edit of a stored drawing. */
sealed interface DrawTarget {
    /** A new capture made of the drawing alone (library Import card). */
    data object NewCapture : DrawTarget

    /** An attachment of the mixed composer. [attachmentId] is set when an attached drawing is edited. */
    data class Composer(val attachmentId: String? = null) : DrawTarget

    /** Editing the stored drawing [mediaId] of a card. Saving processes the capture again. */
    data class Card(val cardId: String, val mediaId: String) : DrawTarget
}

/** Keeps the current screen across rotation and process death. */
val RouteSaver: Saver<Route, String> = Saver(
    save = { route ->
        when (route) {
            Route.Library -> "library"
            Route.Settings -> "settings"
            Route.Providers -> "providers"
            Route.Models -> "models"
            Route.Modules -> "modules"
            Route.LearnSettings -> "learn_settings"
            Route.Backup -> "backup"
            Route.BankSync -> "banksync"
            Route.Household -> "household"
            Route.HouseholdDuplicates -> "household_duplicates"
            Route.Composer -> "composer"
            Route.Ask -> "ask"
            is Route.CardDetail -> (if (route.fromAsk) "askcard:" else "card:") + route.cardId
            is Route.Draw -> when (val target = route.target) {
                DrawTarget.NewCapture -> "draw:new"
                is DrawTarget.Composer -> "draw:composer:${target.attachmentId.orEmpty()}"
                is DrawTarget.Card -> "draw:card:${target.cardId}:${target.mediaId}"
            }
        }
    },
    restore = { saved ->
        when {
            saved == "settings" -> Route.Settings
            saved == "providers" -> Route.Providers
            saved == "models" -> Route.Models
            saved == "modules" -> Route.Modules
            saved == "learn_settings" -> Route.LearnSettings
            saved == "backup" -> Route.Backup
            saved == "banksync" -> Route.BankSync
            saved == "household" -> Route.Household
            saved == "household_duplicates" -> Route.HouseholdDuplicates
            saved == "composer" -> Route.Composer
            saved == "ask" -> Route.Ask
            saved.startsWith("askcard:") -> Route.CardDetail(saved.removePrefix("askcard:"), fromAsk = true)
            saved == "draw:new" -> Route.Draw(DrawTarget.NewCapture)
            saved.startsWith("draw:composer:") ->
                Route.Draw(DrawTarget.Composer(saved.removePrefix("draw:composer:").takeIf { it.isNotEmpty() }))
            saved.startsWith("draw:card:") -> {
                val ids = saved.removePrefix("draw:card:").split(':', limit = 2)
                if (ids.size == 2) Route.Draw(DrawTarget.Card(ids[0], ids[1])) else Route.Library
            }
            saved.startsWith("card:") -> Route.CardDetail(saved.removePrefix("card:"))
            else -> Route.Library
        }
    },
)
