package dev.pfongkye.ideas.ui

import androidx.compose.runtime.saveable.Saver

/** The screens of the app. A small sealed type is enough, so no navigation library is used. */
sealed interface Route {
    data object Library : Route

    data object Settings : Route

    data class CardDetail(val cardId: String) : Route
}

/** Keeps the current screen across rotation and process death. */
val RouteSaver: Saver<Route, String> = Saver(
    save = { route ->
        when (route) {
            Route.Library -> "library"
            Route.Settings -> "settings"
            is Route.CardDetail -> "card:${route.cardId}"
        }
    },
    restore = { saved ->
        when {
            saved == "settings" -> Route.Settings
            saved.startsWith("card:") -> Route.CardDetail(saved.removePrefix("card:"))
            else -> Route.Library
        }
    },
)
