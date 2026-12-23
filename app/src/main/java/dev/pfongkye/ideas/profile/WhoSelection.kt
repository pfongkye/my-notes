package dev.pfongkye.ideas.profile

/** One person offered by "Pour qui ?": a name and a role, never a value. */
data class PersonLine(val id: String, val name: String, val type: PersonType)

/**
 * The ordered choice of "Pour qui ?". The order of the taps is kept: the child can be anywhere in it, the adults fill the
 * left column and the first block in the order they were tapped. Only one child can be chosen: tapping a second one replaces
 * the first. Pure, so the JVM tests cover it.
 */
data class WhoSelection(val people: List<PersonLine>, val order: List<String> = emptyList()) {
    fun toggle(id: String): WhoSelection {
        val line = people.firstOrNull { it.id == id } ?: return this
        if (id in order) return copy(order = order - id)
        val kept = if (line.type == PersonType.CHILD) order.filterNot { other -> people.firstOrNull { it.id == other }?.type == PersonType.CHILD } else order
        return copy(order = kept + id)
    }

    /** 1 based place of [id] in the order, null when not chosen. */
    fun place(id: String): Int? = order.indexOf(id).takeIf { it >= 0 }?.plus(1)

    val canConfirm: Boolean get() = order.isNotEmpty()

    fun choice(): ProfileChoice {
        val chosen = order.mapNotNull { id -> people.firstOrNull { it.id == id } }
        return ProfileChoice(
            childId = chosen.firstOrNull { it.type == PersonType.CHILD }?.id,
            parentIds = chosen.filter { it.type != PersonType.CHILD }.map { it.id },
        )
    }

    companion object {
        fun linesOf(profile: Profile, fallbackName: (PersonType) -> String): List<PersonLine> =
            profile.people.map { PersonLine(it.id, it.displayName.ifBlank { fallbackName(it.type) }, it.type) }

        /** Starts from [ProfileChoice.default]: the child, then the adults. */
        fun default(profile: Profile, fallbackName: (PersonType) -> String): WhoSelection {
            val choice = ProfileChoice.default(profile)
            return WhoSelection(linesOf(profile, fallbackName), listOfNotNull(choice.childId) + choice.parentIds)
        }
    }
}
