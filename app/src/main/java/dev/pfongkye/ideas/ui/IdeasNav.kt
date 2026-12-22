package dev.pfongkye.ideas.ui

import androidx.compose.runtime.saveable.Saver

/** The screens of the app. A small sealed type is enough, so no navigation library is used. */
sealed interface Route {
    data object Library : Route

    data object Settings : Route

    /** Download, benchmark and remove on-device AI models. */
    data object Models : Route

    /** Switches for the optional modules. Reached from Settings. */
    data object Modules : Route

    /** Experimental SAF backup test. Reached from Settings. Remove with the backupspike package. */
    data object BackupSpike : Route

    /** Mixed capture composer: images or PDFs plus an optional voice note. */
    data object Composer : Route

    data class CardDetail(val cardId: String) : Route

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
            Route.Models -> "models"
            Route.Modules -> "modules"
            Route.BackupSpike -> "backup-spike"
            Route.Composer -> "composer"
            is Route.CardDetail -> "card:${route.cardId}"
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
            saved == "models" -> Route.Models
            saved == "modules" -> Route.Modules
            saved == "backup-spike" -> Route.BackupSpike
            saved == "composer" -> Route.Composer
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
